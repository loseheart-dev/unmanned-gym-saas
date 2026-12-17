package com.hiking.gymsaas.billing.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** §20.5–20.8、20.11 结算/账单/人工取消读写。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface BillingMapper {

    @Select("SELECT LOCALTIMESTAMP(3)")
    LocalDateTime now();

    @Select("SELECT COUNT(*) FROM store WHERE id = #{storeId} AND merchant_id = #{merchantId}")
    long storeExists(@Param("merchantId") long merchantId, @Param("storeId") long storeId);

    @Select("SELECT COUNT(*) FROM admin_user WHERE id = #{adminId} AND merchant_id = #{merchantId} "
            + "AND status = 'ACTIVE'")
    long staffExists(@Param("merchantId") long merchantId, @Param("adminId") long adminId);

    // ---------- 20.6 已结算列表 ----------

    @Select("<script>SELECT vs.id AS settlement_id, vs.visit_id, vs.user_id, vs.store_id, vs.version, "
            + "vs.status, vs.overtime_amount_cent, vs.adjustment_cent, vs.calculation_snapshot, vs.updated_at, "
            + "v.visit_no, v.entry_at, v.exit_at, s.name AS store_name, cu.nickname AS customer_name "
            + "FROM visit_settlement vs JOIN visit_session v ON v.id = vs.visit_id "
            + "JOIN store s ON s.id = vs.store_id LEFT JOIN customer_user cu ON cu.id = vs.user_id "
            + "WHERE vs.merchant_id = #{merchantId} AND vs.status = 'SETTLED' "
            + "AND vs.updated_at &gt;= #{from} AND vs.updated_at &lt; #{to} "
            + "<if test='storeId != null'>AND vs.store_id = #{storeId} </if>"
            + "ORDER BY vs.updated_at DESC, vs.id DESC LIMIT #{size} OFFSET #{offset}</script>")
    List<Map<String, Object>> settlementRows(@Param("merchantId") long merchantId,
                                             @Param("storeId") Long storeId,
                                             @Param("from") LocalDateTime from,
                                             @Param("to") LocalDateTime to,
                                             @Param("size") long size, @Param("offset") long offset);

    @Select("<script>SELECT COUNT(*) FROM visit_settlement vs "
            + "WHERE vs.merchant_id = #{merchantId} AND vs.status = 'SETTLED' "
            + "AND vs.updated_at &gt;= #{from} AND vs.updated_at &lt; #{to} "
            + "<if test='storeId != null'>AND vs.store_id = #{storeId} </if></script>")
    long settlementCount(@Param("merchantId") long merchantId, @Param("storeId") Long storeId,
                         @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);

    // ---------- 20.7 结算修订列表 ----------

    @Select("<script>SELECT r.id AS revision_id, r.settlement_id, vs.visit_id, r.version, r.total_due_cent, "
            + "r.reason, r.admin_id, r.calculation_snapshot, r.created_at, v.visit_no, vs.store_id, "
            + "s.name AS store_name, au.username AS operator_name "
            + "FROM settlement_revision r JOIN visit_settlement vs ON vs.id = r.settlement_id "
            + "JOIN visit_session v ON v.id = vs.visit_id JOIN store s ON s.id = vs.store_id "
            + "LEFT JOIN admin_user au ON au.id = r.admin_id "
            + "WHERE r.merchant_id = #{merchantId} AND r.version &gt;= 2 "
            + "AND r.created_at &gt;= #{from} AND r.created_at &lt; #{to} "
            + "<if test='storeId != null'>AND vs.store_id = #{storeId} </if>"
            + "<if test='visitNo != null'>AND v.visit_no = #{visitNo} </if>"
            + "ORDER BY r.created_at DESC, r.id DESC LIMIT #{size} OFFSET #{offset}</script>")
    List<Map<String, Object>> revisionRows(@Param("merchantId") long merchantId,
                                           @Param("storeId") Long storeId,
                                           @Param("visitNo") String visitNo,
                                           @Param("from") LocalDateTime from,
                                           @Param("to") LocalDateTime to,
                                           @Param("size") long size, @Param("offset") long offset);
    @Select("<script>SELECT COUNT(*) FROM settlement_revision r "
            + "JOIN visit_settlement vs ON vs.id = r.settlement_id "
            + "JOIN visit_session v ON v.id = vs.visit_id "
            + "WHERE r.merchant_id = #{merchantId} AND r.version &gt;= 2 "
            + "AND r.created_at &gt;= #{from} AND r.created_at &lt; #{to} "
            + "<if test='storeId != null'>AND vs.store_id = #{storeId} </if>"
            + "<if test='visitNo != null'>AND v.visit_no = #{visitNo} </if></script>")
    long revisionCount(@Param("merchantId") long merchantId, @Param("storeId") Long storeId,
                       @Param("visitNo") String visitNo, @Param("from") LocalDateTime from,
                       @Param("to") LocalDateTime to);
    @Select("SELECT version, total_due_cent, calculation_snapshot FROM settlement_revision "
            + "WHERE settlement_id = #{settlementId} AND version < #{version} ORDER BY version DESC LIMIT 1")
    Map<String, Object> previousRevision(@Param("settlementId") long settlementId,
                                         @Param("version") long version);

    // ---------- 20.5 混合账单 ----------

    @Select("<script>SELECT v.id, v.merchant_id, v.user_id, v.store_id, s.name AS store_name, v.entry_at, v.exit_at, vs.status, "
            + "COALESCE(vs.overtime_amount_cent,0) + COALESCE(vs.adjustment_cent,0) AS total_due_cent, "
            + "vs.calculation_snapshot, "
            + "COALESCE((SELECT SUM(p.amount_cent) FROM payment_record p WHERE p.status='SUCCEEDED' "
            + "AND (p.order_id IN (SELECT vo.order_id FROM visit_order vo WHERE vo.visit_id = v.id "
            + "AND vo.voided_at IS NULL) OR p.visit_id = v.id) AND p.kind='RECEIPT'),0) AS receipt_cent, "
            + "COALESCE((SELECT SUM(p.amount_cent) FROM payment_record p WHERE p.status='SUCCEEDED' "
            + "AND (p.order_id IN (SELECT vo.order_id FROM visit_order vo WHERE vo.visit_id = v.id "
            + "AND vo.voided_at IS NULL) OR p.visit_id = v.id) AND p.kind='REFUND'),0) AS refund_cent "
            + "FROM visit_session v JOIN store s ON s.id = v.store_id "
            + "LEFT JOIN visit_settlement vs ON vs.visit_id = v.id "
            + "WHERE v.exit_at &gt;= #{from} AND v.exit_at &lt; #{to} "
            + "<if test='merchantId != null'>AND v.merchant_id = #{merchantId} </if>"
            + "<if test='storeId != null'>AND v.store_id = #{storeId} </if>"
            + "ORDER BY v.exit_at DESC, v.id DESC</script>")
    List<Map<String, Object>> visitBillingRows(@Param("merchantId") Long merchantId,
                                               @Param("storeId") Long storeId,
                                               @Param("from") LocalDateTime from,
                                               @Param("to") LocalDateTime to);

    @Select("<script>SELECT cl.id, cl.merchant_id, cl.user_id, cl.member_card_id, cl.kind, cl.count_delta, cl.created_at, "
            + "mc.card_type FROM card_ledger cl JOIN member_card mc ON mc.id = cl.member_card_id "
            + "WHERE cl.created_at &gt;= #{from} "
            + "<if test='merchantId != null'>AND cl.merchant_id = #{merchantId} </if>"
            + "AND cl.created_at &lt; #{to} AND cl.count_delta &lt;&gt; 0 "
            + "<if test='storeId != null'>AND 1 = 0 </if>"
            + "ORDER BY cl.created_at DESC, cl.id DESC</script>")
    List<Map<String, Object>> cardUseRows(@Param("merchantId") Long merchantId,
                                          @Param("storeId") Long storeId,
                                          @Param("from") LocalDateTime from,
                                          @Param("to") LocalDateTime to);

    @Select("<script>SELECT id, merchant_id, user_id, purchase_amount_cent, valid_from, card_type FROM member_card "
            + "WHERE valid_from &gt;= #{from} AND valid_from &lt; #{to} "
            + "<if test='merchantId != null'>AND merchant_id = #{merchantId} </if>"
            + "ORDER BY valid_from DESC, id DESC</script>")
    List<Map<String, Object>> cardPurchaseRows(@Param("merchantId") Long merchantId,
                                               @Param("from") LocalDateTime from,
                                               @Param("to") LocalDateTime to);

    @Select("<script>SELECT id, merchant_id, user_id, amount_cent, channel, member_card_id, completed_at FROM payment_record "
            + "WHERE kind = 'REFUND' AND status = 'SUCCEEDED' "
            + "<if test='merchantId != null'>AND merchant_id = #{merchantId} </if>"
            + "AND member_card_id IS NOT NULL AND completed_at &gt;= #{from} AND completed_at &lt; #{to} "
            + "ORDER BY completed_at DESC, id DESC</script>")
    List<Map<String, Object>> cardRefundRows(@Param("merchantId") Long merchantId,
                                             @Param("from") LocalDateTime from,
                                             @Param("to") LocalDateTime to);

    @Select("<script>SELECT p.id, p.merchant_id, o.store_id, p.user_id, p.order_id, p.amount_cent, p.channel, p.completed_at, o.benefit_type "
            + "FROM payment_record p JOIN booking_order o ON o.id = p.order_id "
            + "WHERE p.kind = 'RECEIPT' AND p.status = 'SUCCEEDED' "
            + "<if test='merchantId != null'>AND p.merchant_id = #{merchantId} </if>"
            + "AND p.order_id IS NOT NULL AND p.completed_at &gt;= #{from} AND p.completed_at &lt; #{to} "
            + "AND NOT EXISTS (SELECT 1 FROM visit_order vo WHERE vo.order_id = p.order_id AND vo.voided_at IS NULL) "
            + "ORDER BY p.completed_at DESC, p.id DESC</script>")
    List<Map<String, Object>> bookingMovementRows(@Param("merchantId") Long merchantId,
                                                  @Param("from") LocalDateTime from,
                                                  @Param("to") LocalDateTime to);

    @Select("SELECT COALESCE(SUM(amount_cent),0) FROM payment_record WHERE order_id = #{orderId} "
            + "AND kind = 'REFUND' AND status = 'SUCCEEDED'")
    long refundedForOrder(long orderId);

    // ---------- 20.11 后台人工取消 ----------

    @Select("SELECT * FROM booking_order WHERE id = #{orderId} AND merchant_id = #{merchantId} FOR UPDATE")
    com.hiking.gymsaas.booking.model.entity.BookingOrder lockOrder(@Param("orderId") long orderId,
                                                                   @Param("merchantId") long merchantId);

    @Select("SELECT COUNT(*) FROM visit_session WHERE merchant_id = #{merchantId} AND last_order_id = #{orderId}")
    long inStoreEvidence(@Param("orderId") long orderId, @Param("merchantId") long merchantId);

    @Select("SELECT COUNT(*) FROM visit_order WHERE order_id = #{orderId} AND voided_at IS NULL")
    long visitOrderEvidence(long orderId);

    @Select("SELECT COUNT(*) FROM device_operation WHERE order_id = #{orderId} "
            + "AND status IN ('PENDING','RUNNING','UNKNOWN')")
    long pendingOperations(long orderId);

    @Select("SELECT * FROM payment_record WHERE order_id = #{orderId} AND kind = 'RECEIPT' "
            + "AND status = 'SUCCEEDED' ORDER BY id LIMIT 1")
    com.hiking.gymsaas.payment.model.entity.PaymentRecord orderReceipt(long orderId);

    @Update("UPDATE booking_order SET status = 'CANCEL_PENDING', cancel_stage = 'REVOKE_PENDING', "
            + "cancel_requested_at = #{now}, cancel_reason = #{reason} WHERE id = #{orderId} "
            + "AND merchant_id = #{merchantId} AND status = 'RESERVED'")
    int markCancelPending(@Param("orderId") long orderId, @Param("merchantId") long merchantId,
                          @Param("now") LocalDateTime now, @Param("reason") String reason);

    @Update("UPDATE booking_order SET status = 'CANCELLED', capacity_held = FALSE, cancel_stage = 'COMPLETED', "
            + "cancel_requested_at = #{now}, cancelled_at = #{now}, cancel_reason = #{reason} "
            + "WHERE id = #{orderId} AND merchant_id = #{merchantId} "
            + "AND status IN ('PENDING_PAYMENT','RESERVED')")
    int completeCancel(@Param("orderId") long orderId, @Param("merchantId") long merchantId,
                       @Param("now") LocalDateTime now, @Param("reason") String reason);

    @Update("UPDATE store_slot SET reserved_count = GREATEST(reserved_count - 1, 0) "
            + "WHERE id = #{slotId} AND merchant_id = #{merchantId} AND store_id = #{storeId}")
    int releaseCapacity(@Param("slotId") long slotId, @Param("merchantId") long merchantId,
                        @Param("storeId") long storeId);

    @Insert("INSERT INTO payment_record(merchant_id, user_id, payment_no, order_id, refund_of_id, business_key, "
            + "kind, channel, amount_cent, status, completed_at) VALUES(#{merchantId}, #{userId}, #{paymentNo}, "
            + "#{orderId}, #{refundOfId}, #{businessKey}, 'REFUND', #{channel}, #{amountCent}, 'SUCCEEDED', #{now})")
    int insertOrderRefund(@Param("merchantId") long merchantId, @Param("userId") long userId,
                          @Param("paymentNo") String paymentNo, @Param("orderId") long orderId,
                          @Param("refundOfId") long refundOfId, @Param("businessKey") String businessKey,
                          @Param("channel") String channel, @Param("amountCent") long amountCent,
                          @Param("now") LocalDateTime now);

    @Select("SELECT id FROM payment_record WHERE merchant_id = #{merchantId} AND business_key = #{businessKey}")
    Long refundByBusinessKey(@Param("merchantId") long merchantId, @Param("businessKey") String businessKey);

    @Select("SELECT * FROM member_card WHERE id = #{cardId} AND merchant_id = #{merchantId} FOR UPDATE")
    com.hiking.gymsaas.card.model.entity.MemberCard lockCard(@Param("cardId") long cardId,
                                                             @Param("merchantId") long merchantId);

    @Update("UPDATE member_card SET remaining_count = remaining_count + 1 WHERE id = #{cardId} "
            + "AND merchant_id = #{merchantId}")
    int returnCardCount(@Param("cardId") long cardId, @Param("merchantId") long merchantId);

    @Insert("INSERT INTO card_ledger(merchant_id, user_id, member_card_id, order_id, reversal_of_id, "
            + "business_key, kind, count_delta, reason) VALUES(#{merchantId}, #{userId}, #{cardId}, #{orderId}, "
            + "#{debitId}, #{businessKey}, 'RETURN', 1, #{reason})")
    int insertCardReturn(@Param("merchantId") long merchantId, @Param("userId") long userId,
                         @Param("cardId") long cardId, @Param("orderId") long orderId,
                         @Param("debitId") long debitId, @Param("businessKey") String businessKey,
                         @Param("reason") String reason);

    @Select("SELECT id FROM card_ledger WHERE member_card_id = #{cardId} AND order_id = #{orderId} "
            + "AND kind = 'DEBIT' ORDER BY id DESC LIMIT 1")
    Long cardDebitId(@Param("cardId") long cardId, @Param("orderId") long orderId);

    // ---------- 20.8 结算证据复核 ----------

    @Select("SELECT * FROM review_task WHERE id = #{taskId} AND merchant_id = #{merchantId} FOR UPDATE")
    @Results(id = "reviewTaskRow", value = @Result(column = "evidence", property = "evidence",
            typeHandler = JacksonTypeHandler.class))
    com.hiking.gymsaas.review.model.entity.ReviewTaskEntity lockTask(@Param("taskId") long taskId,
                                                                     @Param("merchantId") long merchantId);

    @Select("SELECT * FROM visit_settlement WHERE visit_id = #{visitId} AND merchant_id = #{merchantId} FOR UPDATE")
    @Results(id = "visitSettlementRow", value = @Result(column = "calculation_snapshot",
            property = "calculationSnapshot", typeHandler = JacksonTypeHandler.class))
    com.hiking.gymsaas.visit.model.entity.VisitSettlement lockSettlement(
            @Param("visitId") long visitId, @Param("merchantId") long merchantId);

    @Update("UPDATE visit_settlement SET version = #{version}, status = #{status}, overtime_amount_cent = #{overtime}, "
            + "adjustment_cent = #{adjustment}, calculation_snapshot = CAST(#{snapshot} AS JSONB) WHERE id = #{id}")
    int updateSettlement(@Param("id") long id, @Param("version") long version, @Param("status") String status,
                         @Param("overtime") long overtime, @Param("adjustment") long adjustment,
                         @Param("snapshot") String snapshot);

    @Insert("INSERT INTO settlement_revision(merchant_id, store_id, user_id, settlement_id, version, "
            + "total_due_cent, calculation_snapshot, reason, admin_id) VALUES(#{merchantId}, #{storeId}, "
            + "#{userId}, #{settlementId}, #{version}, #{totalDue}, CAST(#{snapshot} AS JSONB), #{reason}, #{adminId})")
    int insertRevision(@Param("merchantId") long merchantId, @Param("storeId") long storeId,
                       @Param("userId") long userId, @Param("settlementId") long settlementId,
                       @Param("version") long version, @Param("totalDue") long totalDue,
                       @Param("snapshot") String snapshot, @Param("reason") String reason,
                       @Param("adminId") long adminId);

    @Update("UPDATE review_task SET status = 'RESOLVED', resolution = #{resolution}, resolved_by = #{adminId}, "
            + "resolved_at = #{now}, updated_at = #{now} WHERE id = #{taskId} AND merchant_id = #{merchantId} "
            + "AND status IN ('OPEN','PROCESSING')")
    int resolveTask(@Param("taskId") long taskId, @Param("merchantId") long merchantId,
                    @Param("adminId") long adminId, @Param("resolution") String resolution,
                    @Param("now") LocalDateTime now);
}
