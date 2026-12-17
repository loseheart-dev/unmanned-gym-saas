package com.hiking.gymsaas.card.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hiking.gymsaas.card.model.entity.MemberCard;
import com.hiking.gymsaas.payment.model.entity.PaymentRecord;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;

/** 持有卡与退卡依赖读取；显式忽略租户改写，每条 SQL 绑定 user_id/card 归属。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface CardMapper extends BaseMapper<MemberCard> {

    @Insert("INSERT INTO merchant_customer(merchant_id, user_id) VALUES(#{merchantId}, #{userId}) ON CONFLICT DO NOTHING")
    int ensureMerchantCustomer(@Param("merchantId") long merchantId, @Param("userId") long userId);

    @Select("SELECT LOCALTIMESTAMP(3)")
    java.time.LocalDateTime lockedNow();

    @Select("SELECT status FROM merchant WHERE id = #{merchantId}")
    String merchantStatus(long merchantId);

    @Select("SELECT * FROM member_card WHERE id = #{id} FOR UPDATE")
    MemberCard lockCardById(long id);

    @Select("SELECT * FROM member_card WHERE id = #{id} AND merchant_id = #{merchantId}")
    MemberCard cardForMerchant(@Param("id") long id, @Param("merchantId") long merchantId);

    @Select("SELECT * FROM member_card WHERE id = #{id} AND user_id = #{userId} FOR UPDATE")
    MemberCard lockCard(@Param("id") long id, @Param("userId") long userId);

    @Select("SELECT * FROM member_card WHERE id = #{id}")
    MemberCard card(long id);

    @Select("SELECT * FROM member_card WHERE id = #{id} AND user_id = #{userId}")
    MemberCard cardForOwner(@Param("id") long id, @Param("userId") long userId);

    /** 7.8/7.9 退卡依赖：未支付/已承诺/在场/取消中/爽约中的卡订单都需先处理。 */
    @Select("SELECT id FROM booking_order WHERE member_card_id = #{cardId} "
            + "AND status IN ('PENDING_PAYMENT','RESERVED','IN_USE','CANCEL_PENDING','NO_SHOW_PENDING') "
            + "ORDER BY id")
    List<Long> pendingOrderIds(long cardId);

    @Select("SELECT COALESCE(SUM(CASE WHEN kind = 'RECEIPT' THEN amount_cent ELSE -amount_cent END),0) "
            + "FROM payment_record WHERE member_card_id = #{cardId} AND status = 'SUCCEEDED'")
    long cardNetPaid(long cardId);

    @Select("SELECT * FROM payment_record WHERE member_card_id = #{cardId} AND kind = 'REFUND' "
            + "AND status = 'SUCCEEDED' ORDER BY id")
    List<PaymentRecord> refundPayments(long cardId);
}