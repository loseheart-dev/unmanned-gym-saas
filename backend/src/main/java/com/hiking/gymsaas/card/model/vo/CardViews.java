package com.hiking.gymsaas.card.model.vo;

import com.fasterxml.jackson.databind.JsonNode;
import com.hiking.gymsaas.payment.model.vo.PaymentViews;
import java.time.OffsetDateTime;
import java.util.List;

/** §7.1–§7.11 卡产品、持有卡、权益流水与退卡视图。 */
public final class CardViews {
    private CardViews() { }

    public record Product(String id, String merchantId, String name, String cardType, Integer totalCount,
                          long priceCent, int validDays, String status, String etag) { }

    public record MemberCard(String id, String merchantId, String userId, String productId, String purchaseNo,
                             String cardType, JsonNode productSnapshot, long purchaseAmountCent,
                             Integer totalCount, Integer remainingCount, OffsetDateTime validFrom,
                             OffsetDateTime validTo, String status, boolean isExpired, String freezeReason,
                             OffsetDateTime refundRequestedAt) { }

    public record PaymentResult(MemberCard card, PaymentViews.Payment payment, boolean zeroAmount) { }

    public record Ledger(String id, String memberCardId, String orderId, String kind, int countDelta,
                         String reversalOfId, String reason, OffsetDateTime createdAt) { }

    public record RefundEligibility(String memberCardId, boolean selfServiceAllowed, long maxRefundCent,
                                    List<String> relatedPendingOrderIds, boolean requiresReview,
                                    String reasonCode) {
        public RefundEligibility {
            relatedPendingOrderIds = List.copyOf(relatedPendingOrderIds);
        }
    }

    public record RefundResult(MemberCard card, String reviewTaskId, List<PaymentViews.Payment> refundPayments,
                               List<String> blockingOrderIds) {
        public RefundResult {
            refundPayments = List.copyOf(refundPayments);
            blockingOrderIds = List.copyOf(blockingOrderIds);
        }
    }
}
