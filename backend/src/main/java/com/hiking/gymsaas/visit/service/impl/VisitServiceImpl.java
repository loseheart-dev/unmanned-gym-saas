package com.hiking.gymsaas.visit.service.impl;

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

    private final VisitMapper visits;
    private final VisitSettlementMapper settlements;
    private final SettlementRevisionMapper revisions;
    private final AccessMapper access;
    private final DeviceOperationMapper operations;
    private final BookingOrderMapper orders;
    private final BookingMapper booking;
    private final IdempotencyService idempotency;
    private final ObjectMapper json;

    public VisitServiceImpl(VisitMapper visits, VisitSettlementMapper settlements,
                            SettlementRevisionMapper revisions, AccessMapper access,
                            DeviceOperationMapper operations, BookingOrderMapper orders, BookingMapper booking,
                            IdempotencyService idempotency, ObjectMapper json) {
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
                    var order = access.lockOrder(orderId, userId);
                    if (order == null) throw new BusinessException(ErrorCode.NOT_FOUND);
                    var operation = access.operation(operationId);
                    if (operation == null || !"OPEN".equals(operation.getAction())
                            || operation.getUserId() == null || operation.getUserId() != userId) {
                        throw new BusinessException(ErrorCode.NOT_FOUND);
                    }
                    // 同一开门操作只创建一次到店
                    var bound = visits.lockVisit(operation.getEntryVisitGuard() == null
                            ? -1 : operation.getEntryVisitGuard());
                    if (bound != null) return new IdempotencyService.Outcome<>(201, view(bound));
                    if (operation.getEntryVisitGuard() != null) {
                        var existing = visits.visit(operation.getEntryVisitGuard());
                        if (existing != null) return new IdempotencyService.Outcome<>(201, view(existing));
                    }
                    LocalDateTime now = access.lockedNow();
                    var store = access.store(order.getStoreId());
                    var merchant = access.merchant(order.getMerchantId());
                    boolean admissionAllowed = admissionAllowed(order, store, merchant);
                    if (!"RESERVED".equals(order.getStatus()) || !admissionAllowed
                            || !DeviceRules.openWindow(now, order.getStartAt(), order.getEndAt())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    boolean canConfirm = DeviceRules.canConfirmEntry(operation.getStatus(), order.getStatus(),
                            operation.getExecutedAt(), order.getStartAt(), order.getEndAt(), admissionAllowed, now);
                    if (!canConfirm) throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    if (visits.lockActiveVisit(userId, order.getStoreId()) != null) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    var visit = createVisit(order, "SELF_CONFIRM", now);
                    if (operations.bindEntryVisit(operation.getId(), visit.getId()) != 1) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    visits.markOrderInUse(order.getId());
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
    public VisitViews.Visit confirmDeviceEntry(long userId, long orderId, long deviceId,
                                               LocalDateTime occurredAt) {
        var order = access.orderForRead(orderId);
        if (order == null || !order.getUserId().equals(userId)) throw new BusinessException(ErrorCode.NOT_FOUND);
        var device = access.device(deviceId);
        if (device == null || !device.getStoreId().equals(order.getStoreId())) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        var locked = access.lockOrder(orderId, userId);
        if (locked == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        LocalDateTime now = access.lockedNow();
        var store = access.store(order.getStoreId());
        var merchant = access.merchant(order.getMerchantId());
        boolean admissionAllowed = admissionAllowed(order, store, merchant);
        if (!"RESERVED".equals(order.getStatus()) || !admissionAllowed
                || !DeviceRules.openWindow(now, order.getStartAt(), order.getEndAt())) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        }
        // 同店同用户只允许一条在场记录；重复 ENTRY 不重复增加人数（Q059）
        var active = visits.lockActiveVisit(userId, order.getStoreId());
        if (active != null) return view(active);
        // 事件时间与服务器时间差在 2 分钟内才采用设备发生时间（Q057）
        LocalDateTime entryAt = occurredAt != null && Math.abs(Duration.between(occurredAt, now).toSeconds()) <= 120
                ? occurredAt : now;
        var visit = createVisit(order, "DEVICE", entryAt);
        return view(visits.visit(visit.getId()));
    }

    @Override
    public VisitViews.Visit findActive(long userId, long storeId) {
        var active = visits.lockActiveVisit(userId, storeId);
        return active == null ? null : view(active);
    }

    @Override
    public VisitViews.FinishResult finishDeviceVisit(long visitId, LocalDateTime exitAt) {
        var visit = visits.lockVisit(visitId);
        if (visit == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        LocalDateTime now = access.lockedNow();
        LocalDateTime effectiveExit = exitAt != null
                && Math.abs(Duration.between(exitAt, now).toSeconds()) <= 120 ? exitAt : now;
        return finishCore(visit, effectiveExit, "DEVICE", false);
    }

    // ---------- 内部 ----------

    private VisitSession createVisit(BookingOrder order, String entrySource, LocalDateTime entryAt) {
        LocalDateTime authorizedEnd = contiguousEnd(order.getUserId(), order.getStoreId(), order.getEndAt());
        var visit = new VisitSession();
        visit.setMerchantId(order.getMerchantId());
        visit.setStoreId(order.getStoreId());
        visit.setUserId(order.getUserId());
        visit.setVisitNo(VisitRules.visitNo(entryAt));
        visit.setEntryAt(entryAt);
        visit.setEntrySource(entrySource);
        visit.setAuthorizedEndAt(authorizedEnd);
        visit.setLastOrderId(order.getId());
        visit.setStatus("IN_STORE");
        visit.setReviewRequired(false);
        visits.insert(visit);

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

    private VisitViews.FinishResult finishCore(VisitSession visit, LocalDateTime exitAt, String exitSource,
                                               boolean reviewRequired) {
        var settlement = visits.lockSettlement(visit.getId());
        if (!"IN_STORE".equals(visit.getStatus())) {
            return new VisitViews.FinishResult(view(visit), settlementView(visit, settlement));
        }
        visits.leave(visit.getId(), exitAt, exitSource, reviewRequired);
        var lastOrder = visit.getLastOrderId() == null ? null : orders.selectById(visit.getLastOrderId());
        long price = DEFAULT_OVERTIME_PRICE;
        long cap = DEFAULT_OVERTIME_CAP;
        JsonNode rule = lastOrder == null ? null : lastOrder.getRuleSnapshot();
        if (rule != null) {
            if (rule.hasNonNull("overtimePriceCent")) price = rule.get("overtimePriceCent").asLong();
            if (rule.hasNonNull("overtimeCapCent")) cap = rule.get("overtimeCapCent").asLong();
        }
        long minutes = VisitRules.overtimeMinutes(visit.getAuthorizedEndAt(), exitAt);
        long amount = VisitRules.overtime(minutes, price, cap).amountCent();
        long paid = visits.netPaidForVisit(visit.getId());
        long totalDue = amount;
        long remaining = VisitRules.remaining(totalDue, paid);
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
        settlement.setCalculationSnapshot(json.valueToTree(finalSnapshot(visit, lastOrder, exitAt, price, cap,
                minutes, amount, paid, status, exitSource)));
        if (settlement.getId() == null) settlements.insert(settlement);
        else settlements.updateById(settlement);

        var revision = new SettlementRevision();
        revision.setMerchantId(visit.getMerchantId());
        revision.setStoreId(visit.getStoreId());
        revision.setUserId(visit.getUserId());
        revision.setSettlementId(settlement.getId());
        revision.setVersion(1L);
        revision.setTotalDueCent(totalDue);
        revision.setCalculationSnapshot(settlement.getCalculationSnapshot());
        revision.setReason("结束锻炼自动结算");
        revisions.insert(revision);

        finishUsedOrders(visit, exitAt);
        var reloaded = visits.visit(visit.getId());
        return new VisitViews.FinishResult(view(reloaded), settlementView(reloaded, settlements.selectById(
                settlement.getId())));
    }

    private void finishUsedOrders(VisitSession visit, LocalDateTime exitAt) {
        for (Long orderId : visits.ordersToFinish(visit.getUserId(), visit.getStoreId(), exitAt)) {
            var order = orders.selectById(orderId);
            if (order == null) continue;
            if (visits.finishOrder(orderId) == 1) {
                booking.releaseCapacity(order.getSlotId(), order.getMerchantId(), order.getStoreId());
            }
        }
    }

    private LocalDateTime contiguousEnd(long userId, long storeId, LocalDateTime fallbackEnd) {
        LocalDateTime end = fallbackEnd;
        List<BookingOrder> paid = access.activePaidOrders(userId, storeId);
        boolean extended = true;
        while (extended) {
            extended = false;
            for (var candidate : paid) {
                if (candidate.getStartAt() != null && end != null && candidate.getStartAt().equals(end)
                        && candidate.getEndAt().isAfter(end)) {
                    end = candidate.getEndAt();
                    extended = true;
                }
            }
        }
        return end;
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
                || !DeviceRules.openWindow(entryAt, order.getStartAt(), order.getEndAt())) {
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

    @Override
    public long confirmDeparture(long visitId, long merchantId, LocalDateTime exitAt) {
        var visit = visits.lockVisit(visitId);
        if (visit == null || !visit.getMerchantId().equals(merchantId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        LocalDateTime now = visits.lockedNow();
        if (!"IN_STORE".equals(visit.getStatus())) {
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
        LocalDateTime cutoff = visit.getExitAt() == null ? LocalDateTime.now(ZoneOffset.UTC) : visit.getExitAt();
        List<Long> used = new ArrayList<>(visits.usedOrderIds(visit.getUserId(), visit.getStoreId(), cutoff));
        if (visit.getLastOrderId() != null && !used.contains(visit.getLastOrderId())) {
            used.add(visit.getLastOrderId());
        }
        return new VisitViews.Visit(visit.getId().toString(), visit.getVisitNo(),
                visit.getMerchantId().toString(), visit.getStoreId().toString(), visit.getUserId().toString(),
                visit.getStatus(), at(visit.getEntryAt()), at(visit.getExitAt()), visit.getEntrySource(),
                visit.getExitSource(), at(visit.getAuthorizedEndAt()), visit.getLastOrderId().toString(),
                used.stream().map(id -> id.toString()).toList(), Boolean.TRUE.equals(visit.getReviewRequired()));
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
        long basePaid = visit.getLastOrderId() == null ? 0 : visits.basePaidForOrder(visit.getLastOrderId());
        return new VisitViews.Settlement(settlement.getId().toString(), settlement.getVisitId().toString(),
                settlement.getVersion(), settlement.getStatus(), "NOT_READY".equals(settlement.getStatus()),
                at(visit.getEntryAt()), at(visit.getExitAt()), at(visit.getAuthorizedEndAt()),
                settlement.getOvertimeMinutes() == null ? 0 : settlement.getOvertimeMinutes(), price, cap,
                amount, adjustment, totalDue, paid, remaining, 0, basePaid,
                Boolean.TRUE.equals(visit.getReviewRequired()));
    }

    private OffsetDateTime at(LocalDateTime utc) { return utc == null ? null : utc.atOffset(ZoneOffset.UTC); }
}
