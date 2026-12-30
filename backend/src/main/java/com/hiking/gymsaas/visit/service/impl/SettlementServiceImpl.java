package com.hiking.gymsaas.visit.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hiking.gymsaas.booking.mapper.BookingOrderMapper;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.util.Ids;
import com.hiking.gymsaas.payment.mapper.PaymentMapper;
import com.hiking.gymsaas.payment.model.entity.PaymentRecord;
import com.hiking.gymsaas.payment.model.vo.PaymentViews;
import com.hiking.gymsaas.visit.mapper.SettlementRevisionMapper;
import com.hiking.gymsaas.visit.mapper.VisitMapper;
import com.hiking.gymsaas.visit.mapper.VisitSettlementMapper;
import com.hiking.gymsaas.visit.model.dto.SettlementRequests;
import com.hiking.gymsaas.visit.model.entity.SettlementRevision;
import com.hiking.gymsaas.visit.model.entity.VisitSession;
import com.hiking.gymsaas.visit.model.entity.VisitSettlement;
import com.hiking.gymsaas.visit.model.vo.SettlementViews;
import com.hiking.gymsaas.visit.model.vo.VisitViews;
import com.hiking.gymsaas.visit.service.SettlementRules;
import com.hiking.gymsaas.visit.service.SettlementService;
import com.hiking.gymsaas.visit.service.VisitRules;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 账单实现（Q061–Q067）：
 * 在场只返回实时预估（isEstimate=true，不最终扣款）；已离场返回确认版本；
 * 补缴仅 LEFT + PAYMENT_DUE + 无未决复核时可用，业务键按结算版本唯一，换幂等键不重复收费。
 */
@Service
@Profile("!bootstrap")
public class SettlementServiceImpl implements SettlementService {
    private static final long DEFAULT_PRICE = 100L;
    private static final long DEFAULT_CAP = 3000L;

    private final VisitMapper visits;
    private final VisitSettlementMapper settlements;
    private final SettlementRevisionMapper revisions;
    private final PaymentMapper payments;
    private final BookingOrderMapper orders;
    private final IdempotencyService idempotency;
    private final ObjectMapper json;

    public SettlementServiceImpl(VisitMapper visits, VisitSettlementMapper settlements,
                                 SettlementRevisionMapper revisions, PaymentMapper payments,
                                 BookingOrderMapper orders, IdempotencyService idempotency, ObjectMapper json) {
        this.visits = visits;
        this.settlements = settlements;
        this.revisions = revisions;
        this.payments = payments;
        this.orders = orders;
        this.idempotency = idempotency;
        this.json = json;
    }

    @Override
    public VisitViews.Settlement mine(String visitId) {
        long userId = CurrentIdentity.customer().id();
        var visit = visits.visit(Ids.parse(visitId));
        if (visit == null || !visit.getUserId().equals(userId)) throw new BusinessException(ErrorCode.NOT_FOUND);
        return view(visit, visits.settlement(visit.getId()), visits.lockedNow());
    }

    @Override
    public VisitViews.Settlement adminMine(String visitId) {
        long merchantId = CurrentIdentity.merchantId();
        var visit = visits.visit(Ids.parse(visitId));
        if (visit == null || !visit.getMerchantId().equals(merchantId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return view(visit, visits.settlement(visit.getId()), visits.lockedNow());
    }

    @Override
    public IdempotencyService.Outcome<SettlementViews.SettlementPaymentResult> mockOvertimePayment(
            String visitId, String key) {
        long userId = CurrentIdentity.customer().id();
        long id = Ids.parse(visitId);
        return idempotency.execute("mockOvertimePayment", "POST",
                "/api/v1/app/visits/" + id + "/mock-overtime-payment", key, java.util.Map.of(),
                SettlementViews.SettlementPaymentResult.class, () -> {
                    var visit = visits.lockVisit(id);
                    if (visit == null || !visit.getUserId().equals(userId)) {
                        throw new BusinessException(ErrorCode.NOT_FOUND);
                    }
                    var settlement = visits.lockSettlement(id);
                    if (settlement == null) throw new BusinessException(ErrorCode.NOT_FOUND);
                    LocalDateTime now = visits.lockedNow();
                    // 9.2 仅 LEFT 账单可补缴；在场只允许查看实时预估
                    if (!"LEFT".equals(visit.getStatus())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    if (Boolean.TRUE.equals(visit.getReviewRequired())
                            || "REVIEW_REQUIRED".equals(settlement.getStatus())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    long amount = settlement.getOvertimeAmountCent() == null ? 0 : settlement.getOvertimeAmountCent();
                    long adjustment = settlement.getAdjustmentCent() == null ? 0 : settlement.getAdjustmentCent();
                    long paid = settlement.getPaidCent() == null ? 0 : settlement.getPaidCent();
                    long totalDue = amount + adjustment;
                    long remaining = VisitRules.remaining(totalDue, paid);
                    String businessKey = SettlementRules.overtimeBusinessKey(id, settlement.getVersion());
                    if (remaining <= 0) {
                        // 已结清：返回原结果，不重复收费
                        PaymentRecord existing = payments.byBusinessKey(visit.getMerchantId(), businessKey);
                        return new IdempotencyService.Outcome<>(200, new SettlementViews.SettlementPaymentResult(
                                view(visit, settlement, now), existing == null ? null : paymentView(existing)));
                    }
                    if (!SettlementRules.canMockPay(visit.getStatus(), settlement.getStatus(),
                            Boolean.TRUE.equals(visit.getReviewRequired()), remaining)) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    PaymentRecord existing = payments.byBusinessKey(visit.getMerchantId(), businessKey);
                    if (existing == null) {
                        String paymentNo = SettlementRules.overtimePaymentNo(now);
                        payments.insertOvertimeReceipt(visit.getMerchantId(), userId, paymentNo, id, businessKey,
                                remaining, now);
                        existing = payments.byBusinessKey(visit.getMerchantId(), businessKey);
                    }
                    long newVersion = SettlementRules.nextVersion(settlement.getVersion());
                    settlement.setPaidCent(paid + remaining);
                    settlement.setStatus("SETTLED");
                    settlement.setVersion(newVersion);
                    settlement.setCalculationSnapshot(mergeSnapshot(settlement, newVersion, existing.getId(),
                            paid + remaining, remaining));
                    settlements.updateById(settlement);

                    var revision = new SettlementRevision();
                    revision.setMerchantId(visit.getMerchantId());
                    revision.setStoreId(visit.getStoreId());
                    revision.setUserId(visit.getUserId());
                    revision.setSettlementId(settlement.getId());
                    revision.setVersion(newVersion);
                    revision.setTotalDueCent(totalDue);
                    revision.setCalculationSnapshot(settlement.getCalculationSnapshot());
                    revision.setReason("超时补缴");
                    revisions.insert(revision);
                    return new IdempotencyService.Outcome<>(200, new SettlementViews.SettlementPaymentResult(
                            view(visit, settlements.selectById(settlement.getId()), now), paymentView(existing)));
                });
    }

    // ---------- 9.8/9.9 修订历史 ----------

    @Override
    public PageResult<VisitViews.Revision> revisionsMine(String visitId, PageQuery query) {
        long userId = CurrentIdentity.customer().id();
        var visit = visits.visit(Ids.parse(visitId));
        if (visit == null || !visit.getUserId().equals(userId)) throw new BusinessException(ErrorCode.NOT_FOUND);
        return revisionPage(visit.getId(), query);
    }

    @Override
    public PageResult<VisitViews.Revision> revisionsAdmin(String visitId, PageQuery query) {
        long merchantId = CurrentIdentity.merchantId();
        var visit = visits.visit(Ids.parse(visitId));
        if (visit == null || !visit.getMerchantId().equals(merchantId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return revisionPage(visit.getId(), query);
    }

    private PageResult<VisitViews.Revision> revisionPage(long visitId, PageQuery query) {
        var settlement = visits.settlement(visitId);
        if (settlement == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        var filter = new LambdaQueryWrapper<SettlementRevision>()
                .eq(SettlementRevision::getSettlementId, settlement.getId())
                .orderByDesc(SettlementRevision::getVersion);
        var page = revisions.selectPage(query.toPage(), filter);
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                page.getRecords().stream().map(record -> new VisitViews.Revision(record.getId().toString(),
                        record.getSettlementId().toString(), record.getVersion(), record.getTotalDueCent(),
                        record.getReason(),
                        record.getAdminId() == null ? null : record.getAdminId().toString(),
                        at(record.getCreatedAt()))).toList());
    }

    // ---------- 9.10 人工调整 ----------

    @Override
    @Transactional
    public VisitViews.Settlement adjust(String visitId, SettlementRequests.Adjustment input) {
        long merchantId = CurrentIdentity.merchantId();
        long adminId = CurrentIdentity.admin().id();
        long id = Ids.parse(visitId);
        var visit = visits.lockVisit(id);
        if (visit == null || !visit.getMerchantId().equals(merchantId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        var settlement = visits.lockSettlement(id);
        if (settlement == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        if (!settlement.getVersion().equals(input.expectedVersion())) throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        if (!"LEFT".equals(visit.getStatus())) throw new BusinessException(ErrorCode.STATE_CONFLICT);
        long taskId = Ids.parse(input.reviewTaskId());
        var task = visits.reviewTask(taskId, merchantId);
        if (task == null || !"RESOLVED".equals(String.valueOf(task.get("status")))) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        }
        Object taskVisitId = task.get("visit_id");
        if (!(taskVisitId instanceof Number number) || number.longValue() != id) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        }
        LocalDateTime now = visits.lockedNow();
        long overtime = settlement.getOvertimeAmountCent() == null ? 0 : settlement.getOvertimeAmountCent();
        long paid = settlement.getPaidCent() == null ? 0 : settlement.getPaidCent();
        long totalDue = overtime + input.adjustmentCent();
        if (totalDue < 0) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        long remaining = VisitRules.remaining(totalDue, paid);
        long newVersion = SettlementRules.nextVersion(settlement.getVersion());
        settlement.setAdjustmentCent(input.adjustmentCent());
        settlement.setVersion(newVersion);
        settlement.setStatus(remaining > 0 ? "PAYMENT_DUE" : "SETTLED");
        settlement.setCalculationSnapshot(merge(settlement, java.util.Map.of(
                "settlementVersion", newVersion, "adjustmentCent", input.adjustmentCent(),
                "totalDueCent", totalDue, "reviewTaskId", taskId, "reason", input.reason(),
                "calculation", "ADJUSTED")));
        settlements.updateById(settlement);
        if (visits.unresolvedFacts(id)>0) throw new BusinessException(ErrorCode.STATE_CONFLICT);
        visits.clearReview(id);
        visits.auditSettlement(id,adminId,newVersion,input.reason(),null);
        if (paid>totalDue) visits.reviewOverpayment(id,newVersion,paid-totalDue);
        insertRevision(visit, settlement, newVersion, totalDue, "人工调整：" + input.reason(), adminId);
        return view(visits.visit(id), settlements.selectById(settlement.getId()), now);
    }

    // ---------- 9.11 退还多付超时款 ----------

    @Override
    @Transactional
    public SettlementViews.RefundResult refund(String visitId, SettlementRequests.Refund input) {
        long merchantId = CurrentIdentity.merchantId();
        long adminId = CurrentIdentity.admin().id();
        long id = Ids.parse(visitId);
        var visit = visits.lockVisit(id);
        if (visit == null || !visit.getMerchantId().equals(merchantId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        var settlement = visits.lockSettlement(id);
        if (settlement == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        if (!settlement.getVersion().equals(input.expectedVersion())) throw new BusinessException(ErrorCode.VERSION_CONFLICT);
        if (!"LEFT".equals(visit.getStatus()) || Boolean.TRUE.equals(visit.getReviewRequired()) ||
                "REVIEW_REQUIRED".equals(settlement.getStatus()) || visits.unresolvedFacts(id)>0)
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        var original = payments.lockOvertimeReceipt(Ids.parse(input.originalPaymentId()),merchantId,id);
        if (original == null || !"RECEIPT".equals(original.getKind())
                || !merchantIdEquals(original.getMerchantId(), merchantId)
                || original.getVisitId() == null || original.getVisitId() != id
                || !"SUCCEEDED".equals(original.getStatus())) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        long overtime = settlement.getOvertimeAmountCent() == null ? 0 : settlement.getOvertimeAmountCent();
        long adjustment = settlement.getAdjustmentCent() == null ? 0 : settlement.getAdjustmentCent();
        long paid = settlement.getPaidCent() == null ? 0 : settlement.getPaidCent();
        long totalDue = overtime + adjustment;
        long refundDue = SettlementRules.refundDue(totalDue, paid);
        long alreadyRefunded = payments.refunds(original.getId()).stream().mapToLong(Long::longValue).sum();
        long refundable = SettlementRules.refundable(original.getAmountCent(), alreadyRefunded, refundDue);
        if (input.amountCent() > refundable) throw new BusinessException(ErrorCode.STATE_CONFLICT);
        LocalDateTime now = visits.lockedNow();
        long newVersion = SettlementRules.nextVersion(settlement.getVersion());
        String businessKey = "OT_REFUND:" + id + ":" + newVersion;
        payments.insertOvertimeRefund(merchantId, original.getUserId(), SettlementRules.overtimePaymentNo(now), id,
                original.getId(), businessKey, input.amountCent(), now);
        var refundPayment = payments.byBusinessKey(merchantId, businessKey);
        long newPaid = paid - input.amountCent();
        long remaining = VisitRules.remaining(totalDue, newPaid);
        long newRefundDue = SettlementRules.refundDue(totalDue, newPaid);
        settlement.setPaidCent(newPaid);
        settlement.setVersion(newVersion);
        settlement.setStatus(remaining > 0 ? "PAYMENT_DUE" : "SETTLED");
        settlement.setCalculationSnapshot(merge(settlement, java.util.Map.of(
                "settlementVersion", newVersion, "refundPaymentId", refundPayment.getId(),
                "overtimeRefundCent", input.amountCent(), "originalPaymentId", original.getId(),
                "remainingRefundableCent", newRefundDue, "reason", input.reason(),
                "calculation", "REFUNDED")));
        settlements.updateById(settlement);
        insertRevision(visit, settlement, newVersion, totalDue, "退还多付：" + input.reason(), adminId);
        visits.auditSettlement(id,adminId,newVersion,input.reason(),refundPayment.getId());
        return new SettlementViews.RefundResult(paymentView(refundPayment), newRefundDue);
    }

    private void insertRevision(VisitSession visit, VisitSettlement settlement, long version, long totalDue,
                                String reason, Long adminId) {
        var revision = new SettlementRevision();
        revision.setMerchantId(visit.getMerchantId());
        revision.setStoreId(visit.getStoreId());
        revision.setUserId(visit.getUserId());
        revision.setSettlementId(settlement.getId());
        revision.setVersion(version);
        revision.setTotalDueCent(totalDue);
        revision.setCalculationSnapshot(settlement.getCalculationSnapshot());
        revision.setReason(reason);
        revision.setAdminId(adminId);
        if (adminId != null && settlement.getCalculationSnapshot() instanceof ObjectNode snapshot) {
            snapshot.put("operatorName",visits.operatorName(adminId,visit.getMerchantId()));
            revision.setCalculationSnapshot(snapshot);
        }
        revisions.insert(revision);
    }

    private JsonNode merge(VisitSettlement settlement, java.util.Map<String, Object> additions) {
        JsonNode current = settlement.getCalculationSnapshot();
        ObjectNode node = current != null && current.isObject()
                ? ((ObjectNode) current).deepCopy() : json.createObjectNode();
        additions.forEach((key, value) -> node.set(key, json.valueToTree(value)));
        return node;
    }

    private boolean merchantIdEquals(Long left, long right) { return left != null && left == right; }
    // ---------- 视图/内部 ----------

    private JsonNode mergeSnapshot(VisitSettlement settlement, long version, long paymentId, long paid,
                                   long paidNow) {
        JsonNode current = settlement.getCalculationSnapshot();
        ObjectNode snapshot = current != null && current.isObject()
                ? ((ObjectNode) current).deepCopy() : json.createObjectNode();
        snapshot.put("settlementVersion", version);
        snapshot.put("paymentId", paymentId);
        snapshot.put("paidCent", paid);
        snapshot.put("paidNowCent", paidNow);
        snapshot.put("calculation", "OVERTIME_PAID");
        return snapshot;
    }

    private VisitViews.Settlement view(VisitSession visit, VisitSettlement settlement, LocalDateTime now) {
        if (settlement == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        var lastOrder = visit.getLastOrderId() == null ? null : orders.selectById(visit.getLastOrderId());
        JsonNode rule = lastOrder == null ? null : lastOrder.getRuleSnapshot();
        long price = rule != null && rule.hasNonNull("overtimePriceCent")
                ? rule.get("overtimePriceCent").asLong() : DEFAULT_PRICE;
        long cap = rule != null && rule.hasNonNull("overtimeCapCent")
                ? rule.get("overtimeCapCent").asLong() : DEFAULT_CAP;
        boolean estimate = "IN_STORE".equals(visit.getStatus());
        long minutes = settlement.getOvertimeMinutes() == null ? 0 : settlement.getOvertimeMinutes();
        long amount = settlement.getOvertimeAmountCent() == null ? 0 : settlement.getOvertimeAmountCent();
        long version = settlement.getVersion();
        String status = settlement.getStatus();
        if (estimate) {
            // 在场：实时预估，不最终扣款
            var live = SettlementRules.liveEstimate(VisitRules.billingEnd(visit.getAuthorizedEndAt(), rule), now, price, cap);
            minutes = live.minutes();
            amount = live.amountCent();
            status = "NOT_READY";
        }
        long adjustment = settlement.getAdjustmentCent() == null ? 0 : settlement.getAdjustmentCent();
        long paid = settlement.getPaidCent() == null ? 0 : settlement.getPaidCent();
        long totalDue = amount + adjustment;
        long remaining = VisitRules.remaining(totalDue, paid);
        var used = visits.usedOrderIds(visit.getId());
        long basePaid = used.stream().mapToLong(visits::basePaidForOrder).sum();
        var snapshot = settlement.getCalculationSnapshot();
        var charges = new java.util.ArrayList<VisitViews.BaseCharge>();
        var modes = new java.util.HashSet<String>();
        if (estimate) {
            for (long id : used) {
                var order = orders.selectById(id);
                if (!"TIME_FEE".equals(order.getBenefitType())) {
                    modes.add("CARD_ONLY");
                    continue;
                }
                String mode = order.getRuleSnapshot().path("basePricingMode").asText("FIXED_SLOT");
                modes.add(mode);
                charges.add(VisitRules.baseCharge(order,visit.getEntryAt(),now,mode));
            }
        } else if (snapshot.has("baseOrderCharges")) {
            charges.addAll(json.convertValue(snapshot.get("baseOrderCharges"),
                    new com.fasterxml.jackson.core.type.TypeReference<java.util.List<VisitViews.BaseCharge>>() {}));
        }
        long refund = charges.stream().mapToLong(VisitViews.BaseCharge::refundCent).sum();
        String pricing = modes.size()>1 ? "MIXED" : modes.stream().findFirst().orElse("FIXED_SLOT");
        return new VisitViews.Settlement(settlement.getId().toString(), visit.getId().toString(), version,
                status, estimate, at(visit.getEntryAt()), at(visit.getExitAt()), at(visit.getAuthorizedEndAt()),
                rule == null ? 0 : rule.path("exitGraceMinutes").asInt(0), minutes, price, cap, amount, adjustment, totalDue, paid, remaining, SettlementRules.refundDue(totalDue, paid), basePaid,
                Boolean.TRUE.equals(visit.getReviewRequired()),estimate ? pricing : snapshot.path("basePricingMode").asText("FIXED_SLOT"),
                estimate ? at(now) : snapshot.hasNonNull("baseQuoteAt") ? OffsetDateTime.parse(snapshot.get("baseQuoteAt").asText()) : at(visit.getExitAt()),
                charges.stream().mapToLong(VisitViews.BaseCharge::billedMinutes).sum(),
                charges.isEmpty() && !estimate ? snapshot.path("baseUsageCent").asLong(basePaid) : charges.stream().mapToLong(VisitViews.BaseCharge::usageCent).sum(),
                estimate ? refund : snapshot.path("refundCent").asLong(),snapshot.path("baseRefundedCent").asLong(),
                estimate ? (refund>0 ? "ESTIMATE" : "NOT_APPLICABLE") : snapshot.path("baseRefundStatus").asText("NOT_APPLICABLE"),charges);
    }

    private PaymentViews.Payment paymentView(PaymentRecord record) {
        return new PaymentViews.Payment(record.getId().toString(), record.getPaymentNo(), record.getKind(),
                record.getChannel(), record.getAmountCent(), record.getStatus(), at(record.getCompletedAt()),
                record.getOrderId() == null ? null : record.getOrderId().toString(),
                record.getVisitId() == null ? null : record.getVisitId().toString(),
                record.getMemberCardId() == null ? null : record.getMemberCardId().toString(),
                record.getRefundOfId() == null ? null : record.getRefundOfId().toString());
    }

    private OffsetDateTime at(LocalDateTime utc) { return utc == null ? null : utc.atOffset(ZoneOffset.UTC); }
}
