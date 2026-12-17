package com.hiking.gymsaas.payment.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hiking.gymsaas.payment.model.entity.PaymentRecord;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 顾客侧现金流水：显式忽略租户改写，business_key 唯一防重复收费/退款。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface PaymentMapper extends BaseMapper<PaymentRecord> {

    @Select("SELECT * FROM payment_record WHERE merchant_id = #{merchantId} AND business_key = #{businessKey}")
    PaymentRecord byBusinessKey(@Param("merchantId") long merchantId, @Param("businessKey") String businessKey);

    @Select("SELECT * FROM payment_record WHERE order_id = #{orderId} AND kind = 'RECEIPT' "
            + "AND status = 'SUCCEEDED' ORDER BY id LIMIT 1")
    PaymentRecord orderReceipt(long orderId);

    /** 9.11 退还多付超时款：REFUND 流水。 */
    @Insert("INSERT INTO payment_record(merchant_id, user_id, payment_no, visit_id, refund_of_id, business_key, "
            + "kind, channel, amount_cent, status, completed_at) VALUES(#{merchantId}, #{userId}, #{paymentNo}, "
            + "#{visitId}, #{refundOfId}, #{businessKey}, 'REFUND', 'MOCK', #{amountCent}, 'SUCCEEDED', #{completedAt})")
    int insertOvertimeRefund(@Param("merchantId") long merchantId, @Param("userId") long userId,
                     @Param("paymentNo") String paymentNo, @Param("visitId") long visitId,
                     @Param("refundOfId") long refundOfId, @Param("businessKey") String businessKey,
                     @Param("amountCent") long amountCent, @Param("completedAt") LocalDateTime completedAt);

    @Select("SELECT * FROM payment_record WHERE id=#{id} AND merchant_id=#{merchantId} AND visit_id=#{visitId} FOR UPDATE")
    PaymentRecord lockOvertimeReceipt(long id,long merchantId,long visitId);
    /** 9.2 超时补缴收款（visit_id 归属），业务键含结算版本防重复收费。 */
    /** 7.6 购卡收款（member_card_id 归属）。 */
    @Insert("INSERT INTO payment_record(merchant_id, user_id, payment_no, member_card_id, business_key, kind, channel, "
            + "amount_cent, status, completed_at) VALUES(#{merchantId}, #{userId}, #{paymentNo}, #{memberCardId}, "
            + "#{businessKey}, 'RECEIPT', 'MOCK', #{amountCent}, 'SUCCEEDED', #{completedAt})")
    int insertCardReceipt(@Param("merchantId") long merchantId, @Param("userId") long userId,
                          @Param("paymentNo") String paymentNo, @Param("memberCardId") long memberCardId,
                          @Param("businessKey") String businessKey, @Param("amountCent") long amountCent,
                          @Param("completedAt") java.time.LocalDateTime completedAt);

    /** 7.9 退卡退款（refund_of_id 绑定原购卡收款）。 */
    @Insert("INSERT INTO payment_record(merchant_id, user_id, payment_no, member_card_id, refund_of_id, business_key, "
            + "kind, channel, amount_cent, status, completed_at) VALUES(#{merchantId}, #{userId}, #{paymentNo}, "
            + "#{memberCardId}, #{refundOfId}, #{businessKey}, 'REFUND', 'MOCK', #{amountCent}, 'SUCCEEDED', "
            + "#{completedAt})")
    int insertCardRefund(@Param("merchantId") long merchantId, @Param("userId") long userId,
                         @Param("paymentNo") String paymentNo, @Param("memberCardId") long memberCardId,
                         @Param("refundOfId") long refundOfId, @Param("businessKey") String businessKey,
                         @Param("amountCent") long amountCent,
                         @Param("completedAt") java.time.LocalDateTime completedAt);
    @Insert("INSERT INTO payment_record(merchant_id, user_id, payment_no, visit_id, business_key, kind, channel, "
            + "amount_cent, status, completed_at) VALUES(#{merchantId}, #{userId}, #{paymentNo}, #{visitId}, "
            + "#{businessKey}, 'RECEIPT', 'MOCK', #{amountCent}, 'SUCCEEDED', #{completedAt})")
    int insertOvertimeReceipt(@Param("merchantId") long merchantId, @Param("userId") long userId,
                              @Param("paymentNo") String paymentNo, @Param("visitId") long visitId,
                              @Param("businessKey") String businessKey, @Param("amountCent") long amountCent,
                              @Param("completedAt") LocalDateTime completedAt);
    /** 锁原成功收款：退款占额计算与写入在同一行锁内串行。 */
    @Select("SELECT * FROM payment_record WHERE order_id = #{orderId} AND merchant_id = #{merchantId} "
            + "AND user_id = #{userId} AND kind = 'RECEIPT' AND status = 'SUCCEEDED' ORDER BY id LIMIT 1 "
            + "FOR UPDATE")
    PaymentRecord lockReceipt(@Param("orderId") long orderId, @Param("merchantId") long merchantId,
                              @Param("userId") long userId);

    /** 已退 + 在途退款总额（Q074：退款不超过原款扣除已退后的余额）。 */
    @Select("SELECT COALESCE(SUM(amount_cent),0) FROM payment_record WHERE order_id = #{orderId} "
            + "AND merchant_id = #{merchantId} AND user_id = #{userId} AND kind = 'REFUND' "
            + "AND status IN ('PENDING','SUCCEEDED')")
    long refundedCent(@Param("orderId") long orderId, @Param("merchantId") long merchantId,
                      @Param("userId") long userId);

    @Select("SELECT * FROM payment_record WHERE merchant_id=#{merchant} AND user_id=#{user} AND order_id=#{orderId} AND kind='RECEIPT' AND status='SUCCEEDED' ORDER BY id FOR UPDATE")
    java.util.List<PaymentRecord> receipts(long merchant,long user,long orderId);

    @Select("SELECT amount_cent FROM payment_record WHERE refund_of_id=#{id} AND status IN ('PENDING','SUCCEEDED') ORDER BY id FOR UPDATE")
    java.util.List<Long> refunds(long id);

    @org.apache.ibatis.annotations.Update("UPDATE wallet_account SET balance_cent=balance_cent+#{delta} WHERE user_id=#{user} AND balance_cent+#{delta}>=0")
    int changeBalance(long user,long delta);

    @Insert("""
        INSERT INTO wallet_ledger(user_id,kind,delta_cent,balance_after_cent,payment_record_id,order_id,business_key)
        SELECT p.user_id,CASE WHEN p.kind='RECEIPT' THEN 'BOOKING_DEBIT' ELSE 'BOOKING_REFUND' END,#{delta},a.balance_cent,p.id,p.order_id,p.business_key
        FROM payment_record p JOIN wallet_account a ON a.user_id=p.user_id WHERE p.id=#{id} AND p.channel='WALLET'
        """)
    int postLedger(long id,long delta);

    @Insert("INSERT INTO payment_record(merchant_id, user_id, payment_no, order_id, refund_of_id, business_key, "
            + "kind, channel, amount_cent, status, completed_at) VALUES(#{merchantId}, #{userId}, #{paymentNo}, "
            + "#{orderId}, #{refundOfId}, #{businessKey}, 'REFUND', #{channel}, #{amountCent}, 'SUCCEEDED', "
            + "#{completedAt})")
    int insertRefund(@Param("channel") String channel,@Param("merchantId") long merchantId, @Param("userId") long userId,
                     @Param("paymentNo") String paymentNo, @Param("orderId") long orderId,
                     @Param("refundOfId") long refundOfId, @Param("businessKey") String businessKey,
                     @Param("amountCent") long amountCent, @Param("completedAt") LocalDateTime completedAt);

    @Insert("INSERT INTO payment_record(merchant_id, user_id, payment_no, order_id, business_key, kind, channel, "
            + "amount_cent, status, completed_at) VALUES(#{merchantId}, #{userId}, #{paymentNo}, #{orderId}, "
            + "#{businessKey}, 'RECEIPT', #{channel}, #{amountCent}, 'SUCCEEDED', #{completedAt})")
    int insertReceipt(@Param("channel") String channel,@Param("merchantId") long merchantId, @Param("userId") long userId,
                      @Param("paymentNo") String paymentNo, @Param("orderId") long orderId,
                      @Param("businessKey") String businessKey, @Param("amountCent") long amountCent,
                      @Param("completedAt") LocalDateTime completedAt);
}
