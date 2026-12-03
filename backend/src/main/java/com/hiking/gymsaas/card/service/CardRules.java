package com.hiking.gymsaas.card.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hiking.gymsaas.card.model.entity.CardProduct;
import com.hiking.gymsaas.card.model.entity.MemberCard;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 卡规则纯函数（Q079–Q084）：次卡固定 180 天、月卡固定 30 天；到期是计算属性；
 * 购卡快照冻结名称/次数/售价/有效天数/规则版本，后续产品修改不影响已售卡。
 */
public final class CardRules {
    public static final int COUNT_CARD_VALID_DAYS = 180;
    public static final int MONTH_CARD_VALID_DAYS = 30;
    public static final String RULE_VERSION = "v1.0";
    private static final DateTimeFormatter PURCHASE_STAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final char[] ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789".toCharArray();

    private CardRules() { }

    public static int validDays(String cardType) {
        return "COUNT_CARD".equals(cardType) ? COUNT_CARD_VALID_DAYS : MONTH_CARD_VALID_DAYS;
    }

    public static boolean isCardType(String value) {
        return "COUNT_CARD".equals(value) || "MONTH_CARD".equals(value);
    }

    public static boolean isExpired(MemberCard card, LocalDateTime nowUtc) {
        return card != null && card.getValidTo() != null && !nowUtc.isBefore(card.getValidTo());
    }

    /** 产品配置摘要；与 HTTP ETag 一致。 */
    public static String etag(CardProduct product) {
        String raw = product.getId() + "|" + product.getMerchantId() + "|" + product.getName() + "|"
                + product.getCardType() + "|" + product.getTotalCount() + "|" + product.getPriceCent() + "|"
                + product.getStatus();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            return "\"" + HexFormat.of().formatHex(digest, 0, 12) + "\"";
        } catch (Exception ex) {
            return "\"" + Integer.toHexString(raw.hashCode()) + "\"";
        }
    }

    public static Map<String, Object> productSnapshot(CardProduct product) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("name", product.getName());
        snapshot.put("cardType", product.getCardType());
        snapshot.put("priceCent", product.getPriceCent());
        snapshot.put("totalCount", product.getTotalCount());
        snapshot.put("validDays", validDays(product.getCardType()));
        snapshot.put("ruleVersion", RULE_VERSION);
        return snapshot;
    }

    public static String purchaseNo(LocalDateTime nowUtc) {
        var random = ThreadLocalRandom.current();
        StringBuilder suffix = new StringBuilder(6);
        for (int i = 0; i < 6; i++) suffix.append(ALPHABET[random.nextInt(ALPHABET.length)]);
        return "C" + nowUtc.format(PURCHASE_STAMP) + suffix;
    }

    /** 退卡复核业务键按轮次区分：被拒绝后的新申请不能与历史待办冲突。 */
    public static String refundReviewKey(long cardId, long round) {
        return "CARD_REFUND_REVIEW:" + cardId + ":" + round;
    }

    /** 7.8 阻挡原因：未过期、未冻结、未使用且无未解除预约依赖才可自助退。 */
    public static String refundReasonCode(MemberCard card, boolean expired, boolean hasPendingOrders) {
        if (!"ACTIVE".equals(card.getStatus()) && !"FROZEN".equals(card.getStatus())) return "CARD_NOT_REFUNDABLE";
        if (expired) return "CARD_EXPIRED";
        if ("FROZEN".equals(card.getStatus())) return "CARD_FROZEN";
        if (hasPendingOrders) return "PENDING_ORDERS";
        if (card.getRemainingCount() != null && card.getTotalCount() != null
                && card.getRemainingCount() < card.getTotalCount()) return "CARD_USED";
        return null;
    }

    public static JsonNode mergeEvidence(JsonNode current, ObjectNode fallback, String key, Object value,
                                          com.fasterxml.jackson.databind.ObjectMapper json) {
        ObjectNode node = current != null && current.isObject()
                ? ((ObjectNode) current).deepCopy() : fallback;
        node.put(key, json.valueToTree(value));
        return node;
    }
    public static boolean validProduct(String cardType, Integer totalCount) {
        if ("COUNT_CARD".equals(cardType)) return totalCount != null && totalCount > 0;
        if ("MONTH_CARD".equals(cardType)) return totalCount == null;
        return false;
    }

    public static boolean canCompensate(MemberCard card, int countDelta) {
        return "COUNT_CARD".equals(card.getCardType()) && card.getTotalCount() != null
                && card.getRemainingCount() != null
                && card.getRemainingCount() + countDelta <= card.getTotalCount()
                && countDelta > 0;
    }
}