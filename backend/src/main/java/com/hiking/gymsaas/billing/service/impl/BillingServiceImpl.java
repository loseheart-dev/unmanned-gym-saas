package com.hiking.gymsaas.billing.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hiking.gymsaas.billing.mapper.BillingMapper;
import com.hiking.gymsaas.billing.model.dto.BillingRequests;
import com.hiking.gymsaas.billing.model.vo.BillingViews;
import com.hiking.gymsaas.billing.service.BillingRules;
import com.hiking.gymsaas.billing.service.BillingService;
import com.hiking.gymsaas.booking.model.entity.BookingOrder;
import com.hiking.gymsaas.card.model.entity.MemberCard;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.util.Hashes;
import com.hiking.gymsaas.common.util.Ids;
import com.hiking.gymsaas.operation.service.AuditService;
import com.hiking.gymsaas.payment.model.entity.PaymentRecord;
import com.hiking.gymsaas.review.model.entity.ReviewTaskEntity;
import com.hiking.gymsaas.visit.model.entity.VisitSettlement;
import com.hiking.gymsaas.wallet.service.WalletService;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("!bootstrap")
public class BillingServiceImpl implements BillingService {
    private final BillingMapper mapper;
    private final IdempotencyService idempotency;
    private final AuditService audit;
    private final WalletService wallets;
    private final ObjectMapper json;

    public BillingServiceImpl(BillingMapper mapper, IdempotencyService idempotency, AuditService audit,
                              WalletService wallets, ObjectMapper json) {
        this.mapper = mapper;
        this.idempotency = idempotency;
        this.audit = audit;
        this.wallets = wallets;
        this.json = json;
    }

    // ---------- 20.5 本人混合账单 ----------

    @Override
    @Transactional(readOnly = true)
    public BillingViews.BillingHistory billingHistory(String monthText, String merchantId, PageQuery query) {
        long userId = CurrentIdentity.customer().id();
        YearMonth month;
        try {
            month = BillingRules.parseMonth(monthText);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        Long merchant = merchantId == null || merchantId.isBlank() ? null : Ids.parse(merchantId);
        LocalDateTime from = BillingRules.monthStartUtc(month);
        LocalDateTime to = BillingRules.monthEndUtc(month);
        List<BillingViews.BillingItem> items = new ArrayList<>();

        {
            for (Map<String, Object> row : mapper.visitBillingRows(merchant, null, from, to)) {
                if (!Objects.equals(longOf(row.get("user_id")), userId)) continue;
                long receipt = longOf(row.get("receipt_cent"));
                long refund = longOf(row.get("refund_cent"));
                String status = settlementStatus(row.get("status"));
                items.add(new BillingViews.BillingItem("VISIT", string(row.get("id")),
                        at(row.get("exit_at")), String.valueOf(merchant), string(row.get("store_id")),
                        string(row.get("store_name")), at(row.get("entry_at")), at(row.get("exit_at")),
                        status, List.of(), List.of(), receipt - refund, 0));
            }
            // 卡流水/购卡/退卡/未关联到店的收退款按商家过滤
            for (Map<String, Object> row : mapper.cardUseRows(merchant, null, from, to)) {
                if (!Objects.equals(longOf(row.get("user_id")), userId)) continue;
                items.add(new BillingViews.BillingItem("CARD_USE", string(row.get("id")),
                        at(row.get("created_at")), String.valueOf(merchant), null, null, null, null,
                        "POSTED", List.of(), List.of(), 0, longOf(row.get("count_delta"))));
            }
            for (Map<String, Object> row : mapper.cardPurchaseRows(merchant, from, to)) {
                if (!Objects.equals(longOf(row.get("user_id")), userId)) continue;
                items.add(new BillingViews.BillingItem("CARD_PURCHASE", string(row.get("id")),
                        at(row.get("valid_from")), String.valueOf(merchant), null, null, null, null,
                        "POSTED", List.of(), List.of("MOCK"), longOf(row.get("purchase_amount_cent")), 0));
            }
            for (Map<String, Object> row : mapper.cardRefundRows(merchant, from, to)) {
                if (!Objects.equals(longOf(row.get("user_id")), userId)) continue;
                items.add(new BillingViews.BillingItem("CARD_REFUND", string(row.get("id")),
                        at(row.get("completed_at")), String.valueOf(merchant), null, null, null, null,
                        "POSTED", List.of(), channels(row.get("channel")), -longOf(row.get("amount_cent")), 0));
            }
            for (Map<String, Object> row : mapper.bookingMovementRows(merchant, from, to)) {
                long orderId = longOf(row.get("order_id"));
                if (!Objects.equals(longOf(row.get("user_id")), userId)) continue;
                long refunded = mapper.refundedForOrder(orderId);
                items.add(new BillingViews.BillingItem("BOOKING_MOVEMENT", string(row.get("id")),
                        at(row.get("completed_at")), String.valueOf(merchant), null, null, null, null,
                        "POSTED", benefits(row.get("benefit_type")), channels(row.get("channel")),
                        longOf(row.get("amount_cent")) - refunded, 0));
            }
        }

        items.sort(Comparator.comparing(BillingViews.BillingItem::occurredAt,
                        Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(BillingViews.BillingItem::kind)
                .thenComparing(item -> parseId(item.id()), Comparator.reverseOrder()));
        long total = items.size();
        var page = query.toPage();
        int fromIdx = (int) Math.min(total, (Math.max(1, page.getCurrent()) - 1) * page.getSize());
        int toIdx = (int) Math.min(total, fromIdx + page.getSize());
        return new BillingViews.BillingHistory(month.toString(), BillingRules.TIMEZONE,
                page.getCurrent(), page.getSize(), total, items.subList(fromIdx, toIdx));
    }

    // ---------- 20.6 已结算列表 ----------

    @Override
    @Transactional(readOnly = true)
    public BillingViews.Settlements settlements(String storeId, String fromAt, String toAt, PageQuery query) {
        long merchantId = CurrentIdentity.merchantId();
        Long store = storeId == null || storeId.isBlank() ? null : Ids.parse(storeId);
        if (store != null && mapper.storeExists(merchantId, store) == 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        LocalDateTime now = mapper.now();
        LocalDateTime from;
        LocalDateTime to;
        try {
            if ((fromAt == null || fromAt.isBlank()) != (toAt == null || toAt.isBlank())) {
                throw new IllegalArgumentException("unpaired");
            }
            if (fromAt != null && !fromAt.isBlank()) {
                from = BillingRules.parseUtc(fromAt);
                to = BillingRules.parseUtc(toAt);
                if (!BillingRules.validSettlementRange(from, to)) throw new IllegalArgumentException("range");
            } else {
                to = now;
                from = now.minus(BillingRules.DEFAULT_SETTLEMENT_RANGE);
            }
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        var page = query.toPage();
        long total = mapper.settlementCount(merchantId, store, from, to);
        long offset = (Math.max(1, page.getCurrent()) - 1) * page.getSize();
        List<BillingViews.SettlementItem> items = mapper.settlementRows(merchantId, store, from, to,
                        page.getSize(), offset).stream()
                .map(this::settlementItem).toList();
        return new BillingViews.Settlements(page.getCurrent(), page.getSize(), total, items);
    }

    // ---------- 20.7 结算修订列表 ----------

    @Override
    @Transactional(readOnly = true)
    public BillingViews.Revisions revisions(String storeId, String visitNo, String fromAt, String toAt,
                                            PageQuery query) {
        long merchantId = CurrentIdentity.merchantId();
        Long store = storeId == null || storeId.isBlank() ? null : Ids.parse(storeId);
        if (store != null && mapper.storeExists(merchantId, store) == 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        if (visitNo != null && (visitNo.isBlank() || visitNo.length() > 64)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        LocalDateTime now = mapper.now();
        LocalDateTime from;
        LocalDateTime to;
        try {
            if ((fromAt == null || fromAt.isBlank()) != (toAt == null || toAt.isBlank())) {
                throw new IllegalArgumentException("unpaired");
            }
            if (fromAt != null && !fromAt.isBlank()) {
                from = BillingRules.parseUtc(fromAt);
                to = BillingRules.parseUtc(toAt);
                if (!BillingRules.validSettlementRange(from, to)) throw new IllegalArgumentException("range");
            } else {
                to = now;
                from = now.minus(BillingRules.DEFAULT_SETTLEMENT_RANGE);
            }
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        var page = query.toPage();
        long total = mapper.revisionCount(merchantId, store, visitNo, from, to);
        long offset = (Math.max(1, page.getCurrent()) - 1) * page.getSize();
        List<BillingViews.RevisionItem> items = mapper.revisionRows(merchantId, store, visitNo, from, to,
                        page.getSize(), offset).stream()
                .map(this::revisionItem).toList();
        return new BillingViews.Revisions(page.getCurrent(), page.getSize(), total, items);
    }

    // ---------- 20.11 后台人工取消 ----------

    @Override
    public IdempotencyService.Outcome<BillingViews.ManualCancellation> manualCancellation(String orderId,
            BillingRequests.ManualCancellation input, String key) {
        long id = Ids.parse(orderId);
        long merchantId = CurrentIdentity.merchantId();
        long adminId = CurrentIdentity.admin().id();
        return idempotency.execute("adminManualCancellation", "POST",
                "/api/v1/admin/orders/" + id + "/manual-cancellation", key, input,
                BillingViews.ManualCancellation.class, () -> {
                    BookingOrder order = mapper.lockOrder(id, merchantId);
                    if (order == null) throw new BusinessException(ErrorCode.NOT_FOUND);
                    if (!BillingRules.cancellable(order.getStatus())) {
                        if (BillingRules.usedStatus(order.getStatus())) {
                            throw new BusinessException(ErrorCode.ORDER_ALREADY_USED);
                        }
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    if (mapper.inStoreEvidence(id, merchantId) > 0 || mapper.visitOrderEvidence(id) > 0) {
                        throw new BusinessException(ErrorCode.ORDER_ALREADY_USED);
                    }
                    LocalDateTime now = mapper.now();
                    long refundTarget = refundTarget(order);
                    int countReturn = countReturnTarget(order);
                    if (mapper.pendingOperations(id) > 0) {
                        if ("RESERVED".equals(order.getStatus())) {
                            mapper.markCancelPending(id, merchantId, now, input.reason());
                        }
                        audit.append(merchantId, "ADMIN_MANUAL_CANCEL_ACCEPTED", "ORDER", id, input.reason(),
                                Map.of("summary", "人工取消待撤权确认", "refundTargetCent", refundTarget,
                                        "countReturnTarget", countReturn));
                        BookingOrder current = mapper.lockOrder(id, merchantId);
                        return new IdempotencyService.Outcome<>(202, cancellationView(current, refundTarget, countReturn));
                    }
                    if (mapper.completeCancel(id, merchantId, now, input.reason()) != 1) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    if (refundTarget > 0) {
                        PaymentRecord receipt = mapper.orderReceipt(id);
                        if (receipt != null) {
                            String businessKey = "ADMIN_MANUAL_CANCEL_REFUND:" + id;
                            mapper.insertOrderRefund(merchantId, order.getUserId(),
                                    "MR" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 22),
                                    id, receipt.getId(), businessKey, receipt.getChannel(), refundTarget, now);
                            if ("WALLET".equals(receipt.getChannel())) {
                                Long refundId = mapper.refundByBusinessKey(merchantId, businessKey);
                                if (refundId != null) {
                                    wallets.creditForRefund(order.getUserId(), id, refundTarget, refundId,
                                            "WALLET_REFUND:" + id);
                                }
                            }
                        }
                    }
                    if (countReturn == 1 && order.getMemberCardId() != null) {
                        MemberCard card = mapper.lockCard(order.getMemberCardId(), merchantId);
                        if (card != null && !"REFUNDED".equals(card.getStatus())) {
                            mapper.returnCardCount(card.getId(), merchantId);
                            Long debitId = mapper.cardDebitId(card.getId(), id);
                            if (debitId != null) {
                                mapper.insertCardReturn(merchantId, card.getUserId(), card.getId(), id, debitId,
                                        "ADMIN_MANUAL_CANCEL_RETURN:" + id, "人工取消返还次数");
                            }
                        }
                    }
                    if (Boolean.TRUE.equals(order.getCapacityHeld())) {
                        mapper.releaseCapacity(order.getSlotId(), merchantId, order.getStoreId());
                    }
                    audit.append(merchantId, "ADMIN_MANUAL_CANCEL_ACCEPTED", "ORDER", id, input.reason(),
                            Map.of("summary", "人工取消完成", "refundTargetCent", refundTarget,
                                    "countReturnTarget", countReturn));
                    BookingOrder current = mapper.lockOrder(id, merchantId);
                    return new IdempotencyService.Outcome<>(202, cancellationView(current, refundTarget, countReturn));
                });
    }

    // ---------- 20.8 结算证据复核 ----------

    @Override
    public IdempotencyService.Outcome<BillingViews.SettlementDecision> settlementDecision(String taskId,
            BillingRequests.SettlementDecision input, String key) {
        long id = Ids.parse(taskId);
        long merchantId = CurrentIdentity.merchantId();
        long adminId = CurrentIdentity.admin().id();
        return idempotency.execute("settlementDecision", "POST",
                "/api/v1/admin/review-tasks/" + id + "/settlement-decision", key, input,
                BillingViews.SettlementDecision.class, () -> {
                    ReviewTaskEntity task = mapper.lockTask(id, merchantId);
                    if (task == null) throw new BusinessException(ErrorCode.NOT_FOUND);
                    if ("RESOLVED".equals(task.getStatus())) throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    if (!List.of("OPEN", "PROCESSING").contains(task.getStatus())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    if (task.getAssigneeAdminId() != null && !task.getAssigneeAdminId().equals(adminId)) {
                        throw new BusinessException(ErrorCode.FORBIDDEN);
                    }
                    LocalDateTime expected;
                    try {
                        expected = BillingRules.parseUtc(input.expectedUpdatedAt());
                    } catch (IllegalArgumentException ex) {
                        throw new BusinessException(ErrorCode.VALIDATION_ERROR);
                    }
                    if (!expected.equals(task.getUpdatedAt())) throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    Long visitId = task.getVisitId();
                    if (visitId == null) throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    VisitSettlement settlement = mapper.lockSettlement(visitId, merchantId);
                    if (settlement == null) throw new BusinessException(ErrorCode.NOT_FOUND);
                    if (settlement.getVersion() == null
                            || settlement.getVersion().longValue() != input.expectedSettlementVersion()) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    JsonNode evidence = task.getEvidence() == null ? json.createObjectNode() : task.getEvidence();
                    String currentSnapshot = Hashes.sha256(evidence.toString());
                    if (!currentSnapshot.equals(input.snapshotId())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    String selectedSource = BillingRules.selectedSource(
                            evidence.path("selectedSource").asText(evidence.path("source").asText(null)));
                    JsonNode declared = evidence.path("settlement");
                    long baseUsage = declared.path("baseUsageCent").asLong(0);
                    long overtimeDue = declared.path("overtimeDueCent").asLong(
                            longOf(settlement.getOvertimeAmountCent()) + longOf(settlement.getAdjustmentCent()));
                    long refund = declared.path("refundCent").asLong(0);
                    long version = settlement.getVersion() + 1;
                    String status = BillingRules.settlementStatus(longOf(settlement.getPaidCent()),
                            baseUsage + overtimeDue);
                    ObjectNode snapshot = settlement.getCalculationSnapshot() != null
                            && settlement.getCalculationSnapshot().isObject()
                            ? ((ObjectNode) settlement.getCalculationSnapshot()).deepCopy()
                            : json.createObjectNode();
                    snapshot.put("settlementVersion", version);
                    snapshot.put("reviewTaskId", id);
                    snapshot.put("snapshotId", input.snapshotId());
                    snapshot.put("selectedSource", selectedSource);
                    snapshot.put("baseUsageCent", baseUsage);
                    snapshot.put("totalDueCent", overtimeDue);
                    snapshot.put("refundCent", refund);
                    snapshot.put("calculation", "REVIEW_DECISION");
                    snapshot.put("reason", input.reason());
                    LocalDateTime now = mapper.now();
                    mapper.updateSettlement(settlement.getId(), version, status, overtimeDue, 0,
                            snapshot.toString());
                    mapper.insertRevision(merchantId, settlement.getStoreId(), settlement.getUserId(),
                            settlement.getId(), version, overtimeDue, snapshot.toString(),
                            "结算证据复核：" + input.reason(), adminId);
                    mapper.resolveTask(id, merchantId, adminId, "结算证据复核：" + input.reason(), now);
                    return new IdempotencyService.Outcome<>(200, new BillingViews.SettlementDecision(
                            String.valueOf(id), "RESOLVED", String.valueOf(visitId),
                            String.valueOf(settlement.getId()), version, status, selectedSource,
                            baseUsage, overtimeDue, refund, at(now)));
                });
    }

    // ---------- 内部 ----------

    private BillingViews.SettlementItem settlementItem(Map<String, Object> row) {
        JsonNode snapshot = jsonNode(row.get("calculation_snapshot"));
        long baseUsage = snapshot == null ? 0 : snapshot.path("baseUsageCent").asLong(0);
        long overtime = longOf(row.get("overtime_amount_cent"));
        long adjustment = longOf(row.get("adjustment_cent"));
        long due = overtime + adjustment;
        long refund = snapshot == null ? 0 : snapshot.path("refundCent").asLong(0);
        return new BillingViews.SettlementItem(string(row.get("settlement_id")), string(row.get("visit_id")),
                string(row.get("visit_no")), string(row.get("store_id")), string(row.get("store_name")),
                string(row.get("user_id")), string(row.get("customer_name")), at(row.get("entry_at")),
                at(row.get("exit_at")), at(row.get("updated_at")), longOf(row.get("version")), "SETTLED",
                baseUsage, due, refund, baseUsage + due);
    }

    private BillingViews.RevisionItem revisionItem(Map<String, Object> row) {
        long version = longOf(row.get("version"));
        long settlementId = longOf(row.get("settlement_id"));
        JsonNode snapshot = jsonNode(row.get("calculation_snapshot"));
        Long cashDue = snapshot != null && snapshot.has("baseUsageCent")
                ? snapshot.path("baseUsageCent").asLong(0) + longOf(row.get("total_due_cent")) : null;
        Long previousVersion = null;
        Long previousCashDue = null;
        Map<String, Object> previous = mapper.previousRevision(settlementId, version);
        if (previous != null) {
            previousVersion = longOf(previous.get("version"));
            JsonNode previousSnapshot = jsonNode(previous.get("calculation_snapshot"));
            previousCashDue = previousSnapshot != null && previousSnapshot.has("baseUsageCent")
                    ? previousSnapshot.path("baseUsageCent").asLong(0) + longOf(previous.get("total_due_cent"))
                    : null;
        }
        Long delta = cashDue != null && previousCashDue != null ? cashDue - previousCashDue : null;
        return new BillingViews.RevisionItem(string(row.get("revision_id")), string(row.get("settlement_id")),
                string(row.get("visit_id")), string(row.get("visit_no")), string(row.get("store_id")),
                string(row.get("store_name")), version, previousVersion, previousCashDue, cashDue, delta,
                string(row.get("reason")), string(row.get("admin_id")), string(row.get("operator_name")),
                at(row.get("created_at")));
    }

    private BillingViews.ManualCancellation cancellationView(BookingOrder order, long refundTarget,
                                                             int countReturn) {
        return new BillingViews.ManualCancellation(String.valueOf(order.getId()), order.getOrderNo(),
                order.getStatus(), order.getCancelStage(), at(order.getCancelRequestedAt()),
                at(order.getCancelledAt()), refundTarget, countReturn);
    }

    private long refundTarget(BookingOrder order) {
        PaymentRecord receipt = mapper.orderReceipt(order.getId());
        if (receipt == null) return 0;
        return Math.max(0, longOf(receipt.getAmountCent()) - mapper.refundedForOrder(order.getId()));
    }

    private int countReturnTarget(BookingOrder order) {
        return "COUNT_CARD".equals(order.getBenefitType()) && order.getMemberCardId() != null ? 1 : 0;
    }

    private Long longOf(Object value) {
        if (value == null) return 0L;
        if (value instanceof Number number) return number.longValue();
        try {
            return Long.parseLong(value.toString());
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }

    private String string(Object value) { return value == null ? null : value.toString(); }

    private OffsetDateTime at(Object value) {
        if (value == null) return null;
        if (value instanceof LocalDateTime local) return local.atOffset(ZoneOffset.UTC);
        if (value instanceof java.sql.Timestamp timestamp) {
            return timestamp.toLocalDateTime().atOffset(ZoneOffset.UTC);
        }
        if (value instanceof OffsetDateTime offset) return offset;
        if (value instanceof java.util.Date date) {
            return date.toInstant().atOffset(ZoneOffset.UTC);
        }
        return null;
    }

    private JsonNode jsonNode(Object value) {
        if (value == null) return null;
        if (value instanceof JsonNode node) return node;
        try {
            return json.readTree(value.toString());
        } catch (Exception ex) {
            return null;
        }
    }

    private String settlementStatus(Object status) {
        String value = string(status);
        return value == null ? "NOT_READY" : value;
    }

    private List<String> channels(Object value) {
        return value == null ? List.of() : List.of(value.toString());
    }

    private List<String> benefits(Object value) {
        return value == null ? List.of() : List.of(value.toString());
    }

    private long parseId(String id) {
        try {
            return Long.parseLong(id);
        } catch (RuntimeException ex) {
            return 0;
        }
    }
}
