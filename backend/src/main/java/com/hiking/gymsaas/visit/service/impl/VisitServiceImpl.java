package com.hiking.gymsaas.visit.service.impl;

import com.hiking.gymsaas.device.service.DeviceGateway;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hiking.gymsaas.booking.mapper.BookingMapper;
import com.hiking.gymsaas.booking.mapper.BookingOrderMapper;
import com.hiking.gymsaas.booking.model.entity.BookingOrder;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.util.Ids;
import com.hiking.gymsaas.device.mapper.AccessMapper;
import com.hiking.gymsaas.device.mapper.DeviceOperationMapper;
import com.hiking.gymsaas.device.mapper.DeviceEventMapper;
import com.hiking.gymsaas.device.model.entity.DeviceOperation;
import com.hiking.gymsaas.device.service.DeviceRules;
import com.hiking.gymsaas.visit.mapper.SettlementRevisionMapper;
import com.hiking.gymsaas.visit.mapper.VisitMapper;
import com.hiking.gymsaas.visit.mapper.VisitSettlementMapper;
import com.hiking.gymsaas.visit.model.dto.VisitRequests;
import com.hiking.gymsaas.visit.model.entity.SettlementRevision;
import com.hiking.gymsaas.visit.model.entity.VisitSession;
import com.hiking.gymsaas.visit.model.entity.VisitSettlement;
import com.hiking.gymsaas.visit.model.vo.VisitViews;
import com.hiking.gymsaas.visit.service.VisitRules;
import com.hiking.gymsaas.visit.service.VisitService;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * 到店实现（Q042/Q046/Q048–Q056）：
 * 本人确认入场必须"本人有效订单 + 近 5 分钟可靠成功开门 + 入场窗口 + 准入校验"（Q051），
 * 同一开门操作只创建一次到店；结束锻炼用服务端时间确认离场，一次计算超时（含向上取整与末单封顶）。
 */
@Service
@Profile("!bootstrap")
public class VisitServiceImpl implements VisitService {
    private static final long DEFAULT_OVERTIME_PRICE = 100L;
    private static final long DEFAULT_OVERTIME_CAP = 3000L;

    private final DeviceGateway gateway;
    private final VisitMapper visits;
    private final VisitSettlementMapper settlements;
    private final SettlementRevisionMapper revisions;
    private final AccessMapper access;
    private final DeviceOperationMapper operations;
    private final BookingOrderMapper orders;
    private final BookingMapper booking;
    private final com.hiking.gymsaas.booking.service.impl.PaidCancellation credentialTargets;
    private final com.hiking.gymsaas.payment.service.PaymentService payments;
    private final IdempotencyService idempotency;
    private final ObjectMapper json;

    public VisitServiceImpl(VisitMapper visits, VisitSettlementMapper settlements,
                            SettlementRevisionMapper revisions, AccessMapper access,
                            DeviceOperationMapper operations, BookingOrderMapper orders, BookingMapper booking,
                            IdempotencyService idempotency, ObjectMapper json, com.hiking.gymsaas.payment.service.PaymentService payments, com.hiking.gymsaas.booking.service.impl.PaidCancellation credentialTargets,
            DeviceGateway gateway) {
        this.gateway = gateway;
        this.payments = payments;
        this.credentialTargets = credentialTargets;
        this.visits = visits;
        this.settlements = settlements;
        this.revisions = revisions;
        this.access = access;
        this.operations = operations;
        this.orders = orders;
        this.booking = booking;
        this.idempotency = idempotency;
        this.json = json;
    }

    // ---------- 8.4 本人确认入场 ----------

    @Override
    public IdempotencyService.Outcome<VisitViews.Visit> confirmEntry(VisitRequests.ConfirmEntry input,
                                                                     String key) {
        long userId = CurrentIdentity.customer().id();
        long orderId = Ids.parse(input.orderId());
        long operationId = Ids.parse(input.operationId());
        return idempotency.execute("confirmEntry", "POST", "/api/v1/app/visits", key,
                Map.<String, Object>of("orderId", input.orderId(), "operationId", input.operationId()),
                VisitViews.Visit.class, () -> {
                    access.lockCustomer(userId);
                    var order = access.lockOrder(orderId, userId);
                    if (order == null) throw new BusinessException(ErrorCode.NOT_FOUND);
                    var operation = access.lockOperation(operationId);
                    if (operation == null || !"OPEN".equals(operation.getAction())
                            || !order.getUserId().equals(operation.getUserId())
                            || !order.getId().equals(operation.getOrderId())
                            || !order.getStoreId().equals(operation.getStoreId())) {
                        throw new BusinessException(ErrorCode.NOT_FOUND);
                    }
                    // 同一开门操作只创建一次到店
                    if (operation.getEntryVisitGuard() != null) {
                        var existing = visits.lockVisit(operation.getEntryVisitGuard());
                        if (existing != null) return new IdempotencyService.Outcome<>(201, view(existing));
                    }
                    if (operation.requestedAutoEntry()) throw new BusinessException(ErrorCode.OPERATION_UNCERTAIN);
                    LocalDateTime now = access.lockedNow();
                    var store = access.store(order.getStoreId());
                    var merchant = access.merchant(order.getMerchantId());
                    boolean admissionAllowed = admissionAllowed(order, store, merchant);
                    if (!"RESERVED".equals(order.getStatus()) || !admissionAllowed
                            || !DeviceRules.openWindow(now, order)) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    boolean canConfirm = DeviceRules.canConfirmEntry(operation.getStatus(), order, operation.getExecutedAt(), admissionAllowed, now);
                    if (!canConfirm || !access.validReceipt(operation,now)) throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    if (visits.lockActiveVisit(userId, order.getStoreId()) != null) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    var visit = createVisit(order, "SELF_CONFIRM", now);
                    if (operations.bindEntryVisit(operation.getId(), visit.getId()) != 1) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    return new IdempotencyService.Outcome<>(201, view(visits.visit(visit.getId())));
                });
    }

    // ---------- 8.5–8.7 本人到店查询 ----------

    @Override
    public PageResult<VisitViews.Visit> listMine(PageQuery query) {
        long userId = CurrentIdentity.customer().id();
        var filter = new LambdaQueryWrapper<VisitSession>().eq(VisitSession::getUserId, userId)
                .orderByDesc(VisitSession::getEntryAt, VisitSession::getId);
        var page = visits.selectPage(query.toPage(), filter);
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                page.getRecords().stream().map(this::view).toList());
    }

    @Override
    public VisitViews.CurrentVisit current(String storeId) {
        long userId = CurrentIdentity.customer().id();
        long store = Ids.parse(storeId);
        var active = visits.lockActiveVisit(userId, store);
        return new VisitViews.CurrentVisit(active == null ? null : view(active));
    }

    @Override
    public VisitViews.Visit detail(String visitId) {
        long userId = CurrentIdentity.customer().id();
        var visit = visits.visit(Ids.parse(visitId));
        if (visit == null || !visit.getUserId().equals(userId)) throw new BusinessException(ErrorCode.NOT_FOUND);
        return view(visit);
    }

    // ---------- 8.8 结束锻炼并结算 ----------

    @Override
    public IdempotencyService.Outcome<VisitViews.FinishResult> finish(String visitId, String key) {
        long userId = CurrentIdentity.customer().id();
        long id = Ids.parse(visitId);
        return idempotency.execute("finishVisit", "POST", "/api/v1/app/visits/" + id + "/finish", key,
                Map.of(), VisitViews.FinishResult.class, () -> {
                    booking.lockCustomerUser(userId);
                    var visit = visits.lockVisit(id);
                    if (visit == null || !visit.getUserId().equals(userId)) {
                        throw new BusinessException(ErrorCode.NOT_FOUND);
                    }
                    return new IdempotencyService.Outcome<>(200,
                            finishCore(visit, access.lockedNow(), "SELF_CONFIRM", false));
                });
    }

    // ---------- 8.9 / 8.12 后台到店 ----------

    @Override
    public PageResult<VisitViews.Visit> adminList(PageQuery query, String storeId, String status) {
        long merchantId = CurrentIdentity.merchantId();
        var filter = new LambdaQueryWrapper<VisitSession>()
                .eq(VisitSession::getMerchantId, merchantId)
                .eq(storeId != null && !storeId.isBlank(), VisitSession::getStoreId,
                        storeId == null || storeId.isBlank() ? null : Ids.parse(storeId))
                .eq(status != null && !status.isBlank(), VisitSession::getStatus, status)
                .orderByDesc(VisitSession::getEntryAt, VisitSession::getId);
        var page = visits.selectPage(query.toPage(), filter);
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                page.getRecords().stream().map(this::view).toList());
    }

    @Override
    public VisitViews.Visit adminDetail(String visitId) {
        long merchantId = CurrentIdentity.merchantId();
        var visit = visits.visit(Ids.parse(visitId));
        if (visit == null || !visit.getMerchantId().equals(merchantId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return view(visit);
    }

    // ---------- 16.3 设备事件复用 ----------

    @Override
    public boolean consumeOpenReceipt(long operationId, Long eventId) {
        var operation = access.lockOperation(operationId);
        if (!operation.requestedAutoEntry() || operation.getEntryVisitGuard() != null) return true;
        var executed = operation.getExecutedAt();
        long user = operation.getUserId();
        access.lockCustomer(user);
        var order = access.lockOrder(operation.getOrderId(), user);
        if (!"OPEN".equals(operation.getAction()) || !"SUCCEEDED".equals(operation.getStatus()) || executed == null ||
                order == null || !DeviceRules.openWindow(executed, order) ||
                !admissionAllowed(order,access.store(order.getStoreId()),access.merchant(order.getMerchantId()))) return false;
        if (!access.validReceipt(operation,executed)) return false;
        var visit = visits.lockActiveVisit(user, order.getStoreId());
        if (visit != null) {
            if (!"IN_USE".equals(order.getStatus()) || !visits.usedOrderIds(visit.getId()).contains(order.getId()) ||
                    Boolean.TRUE.equals(visit.getReviewRequired()) ||
                    Duration.between(executed,visit.getEntryAt()).abs().compareTo(Duration.ofMinutes(2))>0) return false;
        } else {
            if (!"RESERVED".equals(order.getStatus())) return false;
            if (!hasCapacity(order)) return false;
            visit = createVisit(order,"OPEN_CONFIRMED",executed);
        }
        if (operations.bindEntryVisit(operationId,visit.getId()) != 1 || operations.auditEntry(operationId,eventId) != 1)
            throw new IllegalStateException("Could not consume OPEN receipt");
        return true;
    }

    @Override
    public VisitViews.Visit confirmDeviceEntry(long userId, long orderId, long deviceId, long eventId,
                                               LocalDateTime occurredAt) {
        booking.lockCustomerUser(userId);
        var order = access.lockOrder(orderId,userId);
        if (order == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        var device = access.device(deviceId);
        if (device == null || !device.getStoreId().equals(order.getStoreId())
                || !"ACTIVE".equals(device.getStatus()) || !"ENTRY".equals(device.getDirection())
                || !List.of("ACCESS","LOCK").contains(device.getDeviceType())) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        var active = visits.lockActiveVisit(userId, order.getStoreId());
        if (active != null) {
            var used = visits.usedOrderIds(active.getId());
            if (used.isEmpty() || used.get(0) != orderId ||
                    !DeviceRules.openWindow(occurredAt, order)) {
                throw new BusinessException(ErrorCode.STATE_CONFLICT);
            }
            if ("DEVICE".equals(active.getEntrySource()) && active.getEntryAt().equals(occurredAt)) return view(active);
            var settlement = visits.lockSettlement(active.getId());
            if (!List.of("OPEN_CONFIRMED","SELF_CONFIRM").contains(active.getEntrySource()) || settlement == null ||
                    !"NOT_READY".equals(settlement.getStatus()) || Boolean.TRUE.equals(active.getReviewRequired()) ||
                    Duration.between(active.getEntryAt(), occurredAt).abs().compareTo(Duration.ofMinutes(2)) > 0) {
                throw new BusinessException(ErrorCode.STATE_CONFLICT);
            }
            visits.recordCorrection(active.getId(), eventId, occurredAt);
            if (visits.correctEntry(active.getId(), orderId, occurredAt) == 0) {
                throw new IllegalStateException("Missing entry coverage");
            }
            return view(visits.visit(active.getId()));
        }
        var store = access.store(order.getStoreId());
        var merchant = access.merchant(order.getMerchantId());
        boolean admissionAllowed = admissionAllowed(order, store, merchant);
        if (!"RESERVED".equals(order.getStatus()) || !admissionAllowed
                || !DeviceRules.openWindow(occurredAt, order)) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        }
        // 事件时间与服务器时间差在 2 分钟内才采用设备发生时间（Q057）
        var visit = createVisit(order, "DEVICE", occurredAt);
        return view(visits.visit(visit.getId()));
    }

    @Override
    public VisitViews.Visit findActive(long userId, long storeId) {
        var active = visits.lockActiveVisit(userId, storeId);
        return active == null ? null : view(active);
    }

    @Override
    public VisitViews.FinishResult finishDeviceVisit(long visitId,long orderId,LocalDateTime exitAt) {
        var visit = visits.lockVisit(visitId);
        if (visit == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        if (exitAt.isBefore(visit.getEntryAt())) throw new BusinessException(ErrorCode.STATE_CONFLICT);
        var used = visits.usedOrderIds(visitId);
        if (!used.contains(orderId)) {
            Long next = used.isEmpty() ? null : used.get(0);
            while (next != null && next != orderId) {
                var order = orders.lockOrderById(next);
                var end = order.getEndAt();
                next = end.isBefore(visit.getAuthorizedEndAt()) && !end.isAfter(exitAt)
                        ? visits.nextReserved(visit.getUserId(),visit.getStoreId(),end) : null;
            }
            if (next == null) throw new BusinessException(ErrorCode.STATE_CONFLICT);
        }
        return finishCore(visit, exitAt, "DEVICE", false);
    }

    // ---------- 内部 ----------

    private boolean hasCapacity(BookingOrder order) {
        Integer capacity = visits.lockCapacity(order.getStoreId());
        return capacity != null && access.otherActiveStore(order.getUserId(),order.getStoreId()) == null &&
                access.otherPendingEntry(order.getUserId(),order.getStoreId()) == null &&
                visits.occupants(order.getStoreId()).size()+access.pendingOpen(order.getStoreId(),order.getId()).size() < capacity;
    }

    private VisitSession createVisit(BookingOrder order, String entrySource, LocalDateTime entryAt) {
        if (!hasCapacity(order)) throw new BusinessException(ErrorCode.STATE_CONFLICT);
        BookingOrder last = order;
        for (var candidate : access.activePaidOrders(order.getUserId(), order.getStoreId())) {
            if (last.getEndAt().equals(candidate.getStartAt())) last = candidate;
        }
        var visit = new VisitSession();
        visit.setMerchantId(order.getMerchantId());
        visit.setStoreId(order.getStoreId());
        visit.setUserId(order.getUserId());
        visit.setVisitNo(VisitRules.visitNo(entryAt));
        visit.setEntryAt(entryAt);
        visit.setEntrySource(entrySource);
        visit.setAuthorizedEndAt(last.getEndAt());
        visit.setLastOrderId(last.getId());
        visit.setStatus("IN_STORE");
        visit.setReviewRequired(false);
        visits.insert(visit);
        if (visits.markOrderInUse(order.getId()) != 1 || visits.beginUse(visit.getId(),order.getId(),entryAt) != 1) {
            throw new IllegalStateException("Could not record use of the entry order");
        }

        updateLights(visit, "LIGHT_ON");
        var settlement = new VisitSettlement();
        settlement.setMerchantId(order.getMerchantId());
        settlement.setStoreId(order.getStoreId());
        settlement.setUserId(order.getUserId());
        settlement.setVisitId(visit.getId());
        settlement.setVersion(1L);
        settlement.setStatus("NOT_READY");
        settlement.setOvertimeMinutes(0);
        settlement.setOvertimeAmountCent(0L);
        settlement.setAdjustmentCent(0L);
        settlement.setPaidCent(0L);
        settlement.setCalculationSnapshot(json.valueToTree(notReadySnapshot(visit)));
        settlements.insert(settlement);
        return visit;
    }

    private void updateLights(VisitSession visit, String action) {
        long store = visit.getStoreId(), id = visit.getId();
        gateway.visitLight(store, id, action);
    }

    private VisitViews.FinishResult finishCore(VisitSession visit, LocalDateTime exitAt, String exitSource,
                                               boolean reviewRequired) {
        var settlement = visits.lockSettlement(visit.getId());
        boolean correcting = "MERCHANT_REVIEW".equals(exitSource) && pendingInference(visit);
        if (!"IN_STORE".equals(visit.getStatus()) && !correcting) {
            return new VisitViews.FinishResult(view(visit), settlementView(visit, settlement));
        }
        boolean missingCoverage = visits.usedOrderIds(visit.getId()).isEmpty();
        reviewRequired = reviewRequired || missingCoverage || (!correcting && Boolean.TRUE.equals(visit.getReviewRequired()));
        if (correcting) {
            if (settlement == null || !"REVIEW_REQUIRED".equals(settlement.getStatus())
                    || visits.correctInferredUse(visit.getId(),exitAt)!=1) throw new BusinessException(ErrorCode.STATE_CONFLICT);
            settlement.setVersion(settlement.getVersion()+1);
        } else if (!missingCoverage) finishUsedOrders(visit, exitAt);
        if (missingCoverage) visits.reviewCoverage(visit.getId());
        var lastOrder = visit.getLastOrderId() == null ? null : orders.selectById(visit.getLastOrderId());
        long price = DEFAULT_OVERTIME_PRICE;
        long cap = DEFAULT_OVERTIME_CAP;
        JsonNode rule = lastOrder == null ? null : lastOrder.getRuleSnapshot();
        if (rule != null) {
            if (rule.hasNonNull("overtimePriceCent")) price = rule.get("overtimePriceCent").asLong();
            if (rule.hasNonNull("overtimeCapCent")) cap = rule.get("overtimeCapCent").asLong();
        }
        long minutes = VisitRules.overtimeMinutes(VisitRules.billingEnd(visit.getAuthorizedEndAt(), rule), exitAt);
        long amount = VisitRules.overtime(minutes, price, cap).amountCent();
        long paid = visits.netPaidForVisit(visit.getId());
        long totalDue = amount;
        long remaining = VisitRules.remaining(totalDue, paid);
        var charges = new ArrayList<VisitViews.BaseCharge>();
        var modes = new java.util.HashSet<String>();
        var refunds = new LinkedHashMap<Long,Long>();
        var prepaid = new LinkedHashMap<Long,Long>();
        for (long id : visits.usedOrderIds(visit.getId())) {
            var order = orders.lockOrderById(id);
            if (!"TIME_FEE".equals(order.getBenefitType())) {
                modes.add("CARD_ONLY");
                continue;
            }
            var rules=order.getRuleSnapshot();
            String mode=rules==null ? "FIXED_SLOT" : rules.path("basePricingMode").asText("FIXED_SLOT");
            modes.add(mode);
            var charge=VisitRules.baseCharge(order,visit.getEntryAt(),exitAt,mode);
            if (!"FIXED_SLOT".equals(mode) && !"ACTUAL_MINUTE_V1".equals(mode)) reviewRequired=true;
            charges.add(charge);
            long refund=charge.refundCent();
            prepaid.put(id,order.getBaseAmountCent());
            refunds.put(id,refund);
        }
        if (!reviewRequired && !payments.planBaseRefunds(visit.getMerchantId(),visit.getUserId(),visit.getId(),refunds,prepaid)) {
            reviewRequired=true;
        }
        if (visits.leave(visit.getId(),exitAt,exitSource,reviewRequired)!=1)
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        updateLights(visit, "LIGHT_OFF");
        String status = VisitRules.settlementStatus(reviewRequired, remaining);
        if (settlement == null) {
            settlement = new VisitSettlement();
            settlement.setMerchantId(visit.getMerchantId());
            settlement.setStoreId(visit.getStoreId());
            settlement.setUserId(visit.getUserId());
            settlement.setVisitId(visit.getId());
            settlement.setVersion(1L);
        }
        settlement.setStatus(status);
        settlement.setOvertimeMinutes((int) minutes);
        settlement.setOvertimeAmountCent(amount);
        settlement.setAdjustmentCent(0L);
        settlement.setPaidCent(paid);
        var snapshot=finalSnapshot(visit,lastOrder,exitAt,price,cap,minutes,amount,paid,status,exitSource);
        snapshot.put("settlementVersion",settlement.getVersion());
        snapshot.put("basePricingMode",modes.size()>1 ? "MIXED" : modes.stream().findFirst().orElse("FIXED_SLOT"));
        snapshot.put("baseQuoteAt",at(exitAt).toString());
        snapshot.put("baseOrderCharges",charges);
        snapshot.put("baseUsageCent",charges.stream().mapToLong(VisitViews.BaseCharge::usageCent).sum());
        snapshot.put("baseBilledMinutes",charges.stream().mapToLong(VisitViews.BaseCharge::billedMinutes).sum());
        long refund=charges.stream().mapToLong(VisitViews.BaseCharge::refundCent).sum();
        snapshot.put("refundCent",refund);
        snapshot.put("baseRefundedCent",reviewRequired ? 0 : refund);
        snapshot.put("baseRefundStatus",reviewRequired ? "REVIEW_REQUIRED" : refund==0 ? "NOT_APPLICABLE" : "REFUNDED");
        settlement.setCalculationSnapshot(json.valueToTree(snapshot));
        if (settlement.getId() == null) settlements.insert(settlement);
        else settlements.updateById(settlement);

        var revision = new SettlementRevision();
        revision.setMerchantId(visit.getMerchantId());
        revision.setStoreId(visit.getStoreId());
        revision.setUserId(visit.getUserId());
        revision.setSettlementId(settlement.getId());
        revision.setVersion(settlement.getVersion());
        revision.setTotalDueCent(totalDue);
        revision.setCalculationSnapshot(settlement.getCalculationSnapshot());
        revision.setReason(correcting ? "商家复核推断离场" : "CAMERA_INFERRED".equals(exitSource)
                ? "推断离场，待复核" : "结束锻炼自动结算");
        revisions.insert(revision);

        var reloaded = visits.visit(visit.getId());
        return new VisitViews.FinishResult(view(reloaded), settlementView(reloaded, settlements.selectById(
                settlement.getId())));
    }

    private void finishUsedOrders(VisitSession visit, LocalDateTime exitAt) {
        var used = visits.usedOrderIds(visit.getId());
        if (used.isEmpty()) throw new IllegalStateException("Missing visit order coverage");
        Long id = used.get(0);
        while (id != null) {
            var order = orders.lockOrderById(id);
            var end = order.getEndAt();
            if (visits.endUse(visit.getId(), id, exitAt.isBefore(end) ? exitAt : end) != 1
                    || visits.finishOrder(id) != 1) {
                throw new IllegalStateException("Could not close the occupied visit order");
            }
            credentialTargets.refreshTargets(order,"VISIT_FINISH");
            if (!end.isBefore(exitAt) || !end.isBefore(visit.getAuthorizedEndAt())) break;
            id = visits.nextReserved(visit.getUserId(),visit.getStoreId(),end);
            if (id != null && visits.beginUse(visit.getId(),id,end) != 1) throw new IllegalStateException("Missing contiguous order");
        }
    }

    private boolean admissionAllowed(BookingOrder order, com.hiking.gymsaas.store.model.entity.Store store,
                                     com.hiking.gymsaas.account.model.entity.Merchant merchant) {
        return store != null && "OPEN".equals(store.getStatus())
                && !Boolean.TRUE.equals(store.getAdmissionPaused())
                && merchant != null && "ACTIVE".equals(merchant.getStatus())
                && !Boolean.TRUE.equals(access.blockedCustomer(order.getMerchantId(), order.getUserId()));
    }

    private Map<String, Object> notReadySnapshot(VisitSession visit) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("entryAt", visit.getEntryAt());
        snapshot.put("authorizedEndAt", visit.getAuthorizedEndAt());
        snapshot.put("lastOrderId", visit.getLastOrderId());
        snapshot.put("calculation", "NOT_READY");
        return snapshot;
    }

    private Map<String, Object> finalSnapshot(VisitSession visit, BookingOrder lastOrder, LocalDateTime exitAt,
                                              long price, long cap, long minutes, long amount, long paid,
                                              String status, String source) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("entryAt", visit.getEntryAt());
        snapshot.put("exitAt", exitAt);
        snapshot.put("authorizedEndAt", visit.getAuthorizedEndAt());
        snapshot.put("lastOrderId", visit.getLastOrderId());
        snapshot.put("overtimePriceCent", price);
        snapshot.put("overtimeCapCent", cap);
        snapshot.put("overtimeMinutes", minutes);
        snapshot.put("overtimeAmountCent", amount);
        snapshot.put("rounding", "CEIL_MINUTE");
        snapshot.put("source", source);
        snapshot.put("status", status);
        snapshot.put("exitGraceMinutes", lastOrder == null || lastOrder.getRuleSnapshot() == null ? 0
                : lastOrder.getRuleSnapshot().path("exitGraceMinutes").asInt(0));
        snapshot.put("lastOrderRule", lastOrder == null ? null : lastOrder.getRuleSnapshot());
        return snapshot;
    }

    // ---------- 14.4/14.5 人工复核复用 ----------

    @Override
    public long manualEntry(long userId, long orderId, LocalDateTime entryAt, LocalDateTime exitAtOrNull) {
        var order = orders.selectById(orderId);
        if (order == null || !order.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        LocalDateTime now = visits.lockedNow();
        if (entryAt == null || entryAt.isAfter(now)
                || !DeviceRules.openWindow(entryAt, order)) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        }
        if (visits.lockActiveVisit(userId, order.getStoreId()) != null) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        }
        var visit = createVisit(order, "MERCHANT_REVIEW", entryAt);
        visits.markOrderInUse(orderId);
        if (exitAtOrNull != null) {
            if (!exitAtOrNull.isAfter(entryAt) || exitAtOrNull.isAfter(now)) {
                throw new BusinessException(ErrorCode.STATE_CONFLICT);
            }
            finishCore(visit, exitAtOrNull, "MERCHANT_REVIEW", false);
        }
        return visit.getId();
    }

    private static boolean pendingInference(VisitSession visit) {
        return "LEFT".equals(visit.getStatus()) && "CAMERA_INFERRED".equals(visit.getExitSource())
                && Boolean.TRUE.equals(visit.getReviewRequired());
    }

    @Override
    @org.springframework.transaction.annotation.Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void inferDeparture(long visitId) {
        var visit = visits.lockVisit(visitId);
        if (visit==null || !"IN_STORE".equals(visit.getStatus())) return;
        var lastSeen = visits.inferredExit(visitId);
        if (lastSeen==null) return;
        if (visits.noteInferred(visitId,lastSeen)!=1) throw new BusinessException(ErrorCode.STATE_CONFLICT);
        finishCore(visit,lastSeen,"CAMERA_INFERRED",true);
    }

    @Override
    public long confirmDeparture(long visitId, long merchantId, LocalDateTime exitAt) {
        var visit = visits.lockVisit(visitId);
        if (visit == null || !visit.getMerchantId().equals(merchantId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        LocalDateTime now = visits.lockedNow();
        if (!"IN_STORE".equals(visit.getStatus()) && !pendingInference(visit)) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        }
        if (exitAt == null || !exitAt.isAfter(visit.getEntryAt()) || exitAt.isAfter(now)) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        }
        var result = finishCore(visit, exitAt, "MERCHANT_REVIEW", false);
        return result.settlement().version();
    }
    // ---------- 视图 ----------

    private VisitViews.Visit view(VisitSession visit) {
        List<Long> used = visits.usedOrderIds(visit.getId());
        return new VisitViews.Visit(visit.getId().toString(), visit.getVisitNo(),
                visit.getMerchantId().toString(), visit.getStoreId().toString(), visit.getUserId().toString(),
                visit.getStatus(), at(visit.getEntryAt()), at(visit.getExitAt()), visit.getEntrySource(),
                visit.getExitSource(), at(visit.getAuthorizedEndAt()), visit.getLastOrderId().toString(),
                used.stream().map(id -> id.toString()).toList(), Boolean.TRUE.equals(visit.getReviewRequired()),
                visits.exitGrace(visit.getLastOrderId()));
    }

    private VisitViews.Settlement settlementView(VisitSession visit, VisitSettlement settlement) {
        if (settlement == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        JsonNode snapshot = settlement.getCalculationSnapshot();
        long price = snapshot != null && snapshot.hasNonNull("overtimePriceCent")
                ? snapshot.get("overtimePriceCent").asLong() : DEFAULT_OVERTIME_PRICE;
        long cap = snapshot != null && snapshot.hasNonNull("overtimeCapCent")
                ? snapshot.get("overtimeCapCent").asLong() : DEFAULT_OVERTIME_CAP;
        long amount = settlement.getOvertimeAmountCent() == null ? 0 : settlement.getOvertimeAmountCent();
        long adjustment = settlement.getAdjustmentCent() == null ? 0 : settlement.getAdjustmentCent();
        long paid = settlement.getPaidCent() == null ? 0 : settlement.getPaidCent();
        long totalDue = amount + adjustment;
        long remaining = VisitRules.remaining(totalDue, paid);
        long basePaid = visits.usedOrderIds(visit.getId()).stream().mapToLong(visits::basePaidForOrder).sum();
        return new VisitViews.Settlement(settlement.getId().toString(), settlement.getVisitId().toString(),
                settlement.getVersion(), settlement.getStatus(), "NOT_READY".equals(settlement.getStatus()),
                at(visit.getEntryAt()), at(visit.getExitAt()), at(visit.getAuthorizedEndAt()),
                snapshot.path("exitGraceMinutes").asInt(0), settlement.getOvertimeMinutes() == null ? 0 : settlement.getOvertimeMinutes(), price, cap,
                amount, adjustment, totalDue, paid, remaining, 0, basePaid,
                Boolean.TRUE.equals(visit.getReviewRequired()),snapshot.path("basePricingMode").asText("FIXED_SLOT"),
                snapshot.hasNonNull("baseQuoteAt") ? OffsetDateTime.parse(snapshot.get("baseQuoteAt").asText()) : at(visit.getExitAt()),
                snapshot.path("baseBilledMinutes").asLong(),snapshot.path("baseUsageCent").asLong(basePaid),
                snapshot.path("refundCent").asLong(),snapshot.path("baseRefundedCent").asLong(),
                snapshot.path("baseRefundStatus").asText("NOT_APPLICABLE"),snapshot.has("baseOrderCharges")
                ? json.convertValue(snapshot.get("baseOrderCharges"),new com.fasterxml.jackson.core.type.TypeReference<List<VisitViews.BaseCharge>>() {}) : List.of());
    }

    private OffsetDateTime at(LocalDateTime utc) { return utc == null ? null : utc.atOffset(ZoneOffset.UTC); }
}
