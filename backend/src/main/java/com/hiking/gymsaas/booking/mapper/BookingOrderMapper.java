package com.hiking.gymsaas.booking.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import com.hiking.gymsaas.booking.model.entity.BookingOrder;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/** 顾客侧订单写/读：显式忽略租户改写，由 Service 校验 user_id 归属。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface BookingOrderMapper extends BaseMapper<BookingOrder> {

    record Receipt(long orderId, String channel, long refundableCent) {}

    // 只查询本页已鉴权订单。未成功支付、零元和卡权益订单没有可推断的资金渠道。
    @Select("""
        <script>
        SELECT p.order_id,p.channel,GREATEST(0,p.amount_cent-COALESCE((
          SELECT sum(r.amount_cent) FROM payment_record r WHERE r.refund_of_id=p.id
          AND r.kind='REFUND' AND r.status IN ('SUCCEEDED','PENDING')),0))::bigint refundable_cent
        FROM payment_record p WHERE p.kind='RECEIPT' AND p.status='SUCCEEDED' AND p.order_id IN
        <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
        </script>
        """)
    List<Receipt> receipts(@Param("ids") List<Long> ids);

    default java.util.Map<Long,Receipt> receiptsByOrder(List<BookingOrder> page) {
        if (page.isEmpty()) return java.util.Map.of();
        return receipts(page.stream().map(BookingOrder::getId).toList()).stream()
                .collect(java.util.stream.Collectors.toMap(Receipt::orderId, r -> r));
    }

    // 自定义查询不套用实体 autoResultMap：rule_snapshot JSON 列必须显式声明 TypeHandler。
    @Select("SELECT * FROM booking_order WHERE id = #{id} FOR UPDATE")
    @Results(id = "bookingOrderRow", value = @Result(column = "rule_snapshot", property = "ruleSnapshot",
            typeHandler = JacksonTypeHandler.class))
    BookingOrder lockOrderById(long id);

    @Select("SELECT * FROM booking_order WHERE id = #{id} AND merchant_id = #{merchantId} "
            + "AND user_id = #{userId} FOR UPDATE")
    @ResultMap("bookingOrderRow")
    BookingOrder lockOrderScoped(@Param("id") long id, @Param("merchantId") long merchantId,
                                 @Param("userId") long userId);

    /** 后台操作：按本商家锁定订单（用户来自订单行）。 */
    @Select("SELECT * FROM booking_order WHERE id = #{id} AND merchant_id = #{merchantId} FOR UPDATE")
    @ResultMap("bookingOrderRow")
    BookingOrder lockOrderForAdmin(@Param("id") long id, @Param("merchantId") long merchantId);

    /** 确认支付：条件更新与截止判断在同一行锁内完成（严格早于截止）。 */
    @Update("UPDATE booking_order SET status = 'RESERVED', confirmed_at = #{now} "
            + "WHERE id = #{id} AND merchant_id = #{merchantId} AND user_id = #{userId} "
            + "AND status = 'PENDING_PAYMENT' AND capacity_held = TRUE AND pay_deadline > #{now}")
    int confirmOrder(@Param("id") long id, @Param("merchantId") long merchantId, @Param("userId") long userId,
                     @Param("now") LocalDateTime now);

    /** 未支付超时取消：条件更新，与支付确认互斥。 */
    @Update("UPDATE booking_order SET status = 'CANCELLED', capacity_held = FALSE, cancel_stage = 'COMPLETED', "
            + "cancel_requested_at = #{now}, cancelled_at = #{now}, cancel_reason = #{reason} "
            + "WHERE id = #{id} AND status = 'PENDING_PAYMENT' AND capacity_held = TRUE")
    int cancelUnpaid(@Param("id") long id, @Param("now") LocalDateTime now, @Param("reason") String reason);

    /** 6.5 顾客取消未支付订单：条件更新，天然与支付确认互斥。 */
    @Update("UPDATE booking_order SET status = 'CANCELLED', capacity_held = FALSE, cancel_stage = 'COMPLETED', "
            + "cancel_requested_at = #{now}, cancelled_at = #{now}, cancel_reason = #{reason} "
            + "WHERE id = #{id} AND merchant_id = #{merchantId} AND user_id = #{userId} "
            + "AND status = 'PENDING_PAYMENT' AND capacity_held = TRUE")
    int cancelUnpaidScoped(@Param("id") long id, @Param("merchantId") long merchantId,
                           @Param("userId") long userId, @Param("now") LocalDateTime now,
                           @Param("reason") String reason);

    /** 6.5 顾客取消已支付未开始订单：只有未开始才允许自助取消并全额退款（Q069）。 */
    @Update("UPDATE booking_order SET status = 'CANCELLED', capacity_held = FALSE, cancel_stage = 'COMPLETED', "
            + "cancel_requested_at = #{now}, cancelled_at = #{now}, cancel_reason = #{reason} "
            + "WHERE id = #{id} AND merchant_id = #{merchantId} AND user_id = #{userId} "
            + "AND status = 'RESERVED' AND capacity_held = TRUE AND start_at > #{now}")
    int cancelPaidScoped(@Param("id") long id, @Param("merchantId") long merchantId,
                         @Param("userId") long userId, @Param("now") LocalDateTime now,
                         @Param("reason") String reason);

    /** 6.5 存在未完成的撤权/设备命令时转取消处理中，未知前不退款不释放（Q071/Q072）。 */
    @Update("UPDATE booking_order SET status = 'CANCEL_PENDING', cancel_stage = 'REVOKE_PENDING', "
            + "cancel_requested_at = #{now}, cancel_reason = #{reason} "
            + "WHERE id = #{id} AND merchant_id = #{merchantId} AND user_id = #{userId} "
            + "AND status = 'RESERVED' AND capacity_held = TRUE")
    int markCancelPendingScoped(@Param("id") long id, @Param("merchantId") long merchantId,
                                @Param("userId") long userId, @Param("now") LocalDateTime now,
                                @Param("reason") String reason);

    /** 6.9 商家故障取消未支付订单。 */
    @Update("UPDATE booking_order SET status = 'CANCELLED', capacity_held = FALSE, cancel_stage = 'COMPLETED', "
            + "cancel_requested_at = #{now}, cancelled_at = #{now}, cancel_reason = #{reason} "
            + "WHERE id = #{id} AND merchant_id = #{merchantId} "
            + "AND status = 'PENDING_PAYMENT' AND capacity_held = TRUE")
    int adminCancelUnpaid(@Param("id") long id, @Param("merchantId") long merchantId,
                          @Param("now") LocalDateTime now, @Param("reason") String reason);

    /** 6.9 商家故障取消已支付订单（允许已开始但未实际使用，Q073）。 */
    @Update("UPDATE booking_order SET status = 'CANCELLED', capacity_held = FALSE, cancel_stage = 'COMPLETED', "
            + "cancel_requested_at = #{now}, cancelled_at = #{now}, cancel_reason = #{reason} "
            + "WHERE id = #{id} AND merchant_id = #{merchantId} "
            + "AND status = 'RESERVED' AND capacity_held = TRUE")
    int adminCancelPaid(@Param("id") long id, @Param("merchantId") long merchantId,
                        @Param("now") LocalDateTime now, @Param("reason") String reason);

    /** 6.9 仍有未完成撤权时转取消处理中。 */
    @Update("UPDATE booking_order SET status = 'CANCEL_PENDING', cancel_stage = 'REVOKE_PENDING', "
            + "cancel_requested_at = #{now}, cancel_reason = #{reason} "
            + "WHERE id = #{id} AND merchant_id = #{merchantId} "
            + "AND status = 'RESERVED' AND capacity_held = TRUE")
    int adminMarkCancelPending(@Param("id") long id, @Param("merchantId") long merchantId,
                               @Param("now") LocalDateTime now, @Param("reason") String reason);

    /** 6.5 撤权/命令确认完成后收尾：CANCEL_PENDING 原子转 CANCELLED，重复收尾不再命中。 */
    @Update("UPDATE booking_order SET status = 'CANCELLED', capacity_held = FALSE, cancel_stage = 'COMPLETED', "
            + "cancelled_at = #{now} "
            + "WHERE id = #{id} AND merchant_id = #{merchantId} AND user_id = #{userId} "
            + "AND status = 'CANCEL_PENDING' AND capacity_held = TRUE")
    int settleCancelPendingScoped(@Param("id") long id, @Param("merchantId") long merchantId,
                                   @Param("userId") long userId, @Param("now") LocalDateTime now);

    /** 6.9 商家取消的撤权确认后收尾。 */
    @Update("UPDATE booking_order SET status = 'CANCELLED', capacity_held = FALSE, cancel_stage = 'COMPLETED', "
            + "cancelled_at = #{now} "
            + "WHERE id = #{id} AND merchant_id = #{merchantId} "
            + "AND status = 'CANCEL_PENDING' AND capacity_held = TRUE")
    int adminSettleCancelPending(@Param("id") long id, @Param("merchantId") long merchantId,
                                 @Param("now") LocalDateTime now);

    /** 过期候选：只返回待支付且已过截止的订单，批量回收名额。 */
    @Select("SELECT id FROM booking_order WHERE status = 'PENDING_PAYMENT' AND capacity_held = TRUE "
            + "AND pay_deadline <= #{now} ORDER BY pay_deadline, id LIMIT #{limit}")
    List<Long> expiredCandidates(@Param("now") LocalDateTime now, @Param("limit") int limit);

    @Select("SELECT id FROM booking_order WHERE status = 'CANCEL_PENDING' AND capacity_held = TRUE "
            + "AND id > #{after} ORDER BY id LIMIT #{limit}")
    List<Long> pendingCancellations(@Param("after") long after, @Param("limit") int limit);

    @org.apache.ibatis.annotations.Update("UPDATE booking_order SET manual_cancel=TRUE WHERE merchant_id=#{merchant} AND id=#{id} AND status='RESERVED'")
    int markManual(long merchant,long id);

    @org.apache.ibatis.annotations.Insert("""
        INSERT INTO merchant_credit_event (merchant_id,order_id,business_key,type,score_delta,reason)
        SELECT merchant_id,id,CONCAT('CANCEL:',id),'MERCHANT_CANCELLATION',-2,'商家原因取消已确认预约'
        FROM booking_order WHERE merchant_id=#{merchant} AND id=#{id} AND manual_cancel=TRUE AND status='CANCELLED'
        """)
    int postCredit(long merchant,long id);
}
