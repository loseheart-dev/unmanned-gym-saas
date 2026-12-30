package com.hiking.gymsaas.customer.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hiking.gymsaas.account.model.entity.MerchantCustomer;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 商家顾客关系与信用读取：显式忽略租户改写，SQL 绑定已校验的 merchant_id。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface MerchantCustomerMapper extends BaseMapper<MerchantCustomer> {

    @Select("SELECT * FROM merchant_customer WHERE merchant_id = #{merchantId} AND user_id = #{userId} FOR UPDATE")
    MerchantCustomer lockRelation(@Param("merchantId") long merchantId, @Param("userId") long userId);

    @Select("SELECT * FROM merchant_customer WHERE merchant_id = #{merchantId} AND user_id = #{userId}")
    MerchantCustomer relation(@Param("merchantId") long merchantId, @Param("userId") long userId);

    @Insert("INSERT INTO merchant_customer(merchant_id, user_id) VALUES(#{merchantId}, #{userId}) ON CONFLICT DO NOTHING")
    int ensureRelation(@Param("merchantId") long merchantId, @Param("userId") long userId);

    // Count successful order, card and overtime receipts once. Wallet top-ups are not consumption.
    @Select("""
        <script>
        SELECT user_id, SUM(CASE WHEN kind='RECEIPT' THEN amount_cent ELSE -amount_cent END)::bigint AS net_cent
        FROM payment_record WHERE merchant_id=#{merchantId} AND status='SUCCEEDED'
          AND (order_id IS NOT NULL OR visit_id IS NOT NULL OR member_card_id IS NOT NULL)
          AND user_id IN <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
        GROUP BY user_id
        </script>
        """)
    List<Spending> spending(@Param("merchantId") long merchantId, @Param("ids") List<Long> ids);
    record Spending(long userId, long netCent) { }

    /** 已确认未结清超时欠费（PAYMENT_DUE 的剩余应收合计）。 */
    @Select("SELECT COALESCE(SUM(GREATEST(overtime_amount_cent + adjustment_cent - paid_cent, 0)),0) "
            + "FROM visit_settlement WHERE merchant_id = #{merchantId} AND user_id = #{userId} "
            + "AND status = 'PAYMENT_DUE'")
    long outstanding(@Param("merchantId") long merchantId, @Param("userId") long userId);

    @Select("SELECT id FROM visit_session WHERE merchant_id = #{merchantId} AND user_id = #{userId} "
            + "AND status = 'IN_STORE' ORDER BY id DESC LIMIT 1")
    Long inStoreVisit(@Param("merchantId") long merchantId, @Param("userId") long userId);

    @Select("SELECT name FROM merchant WHERE id = #{merchantId}")
    String merchantName(long merchantId);

    @Select("SELECT name FROM store WHERE id = #{storeId}")
    String storeName(long storeId);

    @Select("SELECT id FROM customer_user WHERE nickname LIKE CONCAT('%', #{keyword}::text, '%') ORDER BY id LIMIT 200")
    List<Long> userIdsByNickname(String keyword);

    @Update("UPDATE merchant_customer SET blocked = #{blocked}, block_reason = #{reason} "
            + "WHERE merchant_id = #{merchantId} AND user_id = #{userId}")
    int setBlocked(@Param("merchantId") long merchantId, @Param("userId") long userId,
                   @Param("blocked") boolean blocked, @Param("reason") String reason);

    @Update("UPDATE merchant_customer SET booking_restricted_until = NULL "
            + "WHERE merchant_id = #{merchantId} AND user_id = #{userId}")
    int releaseRestriction(@Param("merchantId") long merchantId, @Param("userId") long userId);

    @Update("UPDATE merchant_customer SET booking_restricted_until = #{until} "
            + "WHERE merchant_id = #{merchantId} AND user_id = #{userId}")
    int applyRestriction(@Param("merchantId") long merchantId, @Param("userId") long userId,
                         @Param("until") LocalDateTime until);

    /** 最近 30 天仍然有效的爽约扣分事件（排除已被冲正的原事件）。 */
    @Select("SELECT COUNT(*) FROM credit_event e WHERE e.merchant_id = #{merchantId} "
            + "AND e.user_id = #{userId} AND e.occurred_at >= #{since} AND e.score_delta < 0 "
            + "AND e.reversal_of_id IS NULL "
            + "AND NOT EXISTS (SELECT 1 FROM credit_event r WHERE r.reversal_of_id = e.id)")
    long effectiveNoShowPenalties(@Param("merchantId") long merchantId, @Param("userId") long userId,
                                  @Param("since") LocalDateTime since);

    @Update("UPDATE merchant_customer SET credit_score = credit_score + #{delta} "
            + "WHERE merchant_id = #{merchantId} AND user_id = #{userId}")
    int addCredit(@Param("merchantId") long merchantId, @Param("userId") long userId, @Param("delta") int delta);

    @Select("SELECT LOCALTIMESTAMP(3)")
    LocalDateTime lockedNow();
}
