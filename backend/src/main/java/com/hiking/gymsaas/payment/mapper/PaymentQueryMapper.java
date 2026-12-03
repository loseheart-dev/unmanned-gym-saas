package com.hiking.gymsaas.payment.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.hiking.gymsaas.payment.model.entity.PaymentRecord;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 后台收退款流水（§9.6/§9.7）：按商家隔离，可按门店/顾客/类型/完成时间筛选。
 * 门店归属来自订单/到店（购卡无门店，传 storeId 时不包含无归属购卡款）。
 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface PaymentQueryMapper {

    @Select("<script>SELECT p.* FROM payment_record p "
            + "LEFT JOIN booking_order o ON o.id = p.order_id "
            + "LEFT JOIN visit_session v ON v.id = p.visit_id "
            + "WHERE p.merchant_id = #{merchantId} "
            + "<if test='storeId != null'>AND (o.store_id = #{storeId} OR v.store_id = #{storeId}) </if>"
            + "<if test='userId != null'>AND p.user_id = #{userId} </if>"
            + "<if test='kind != null'>AND p.kind = #{kind} </if>"
            + "<if test='from != null'>AND p.completed_at &gt;= #{from} </if>"
            + "<if test='to != null'>AND p.completed_at &lt; #{to} </if>"
            + "ORDER BY p.completed_at DESC, p.id DESC</script>")
    IPage<PaymentRecord> adminPage(IPage<PaymentRecord> page, @Param("merchantId") long merchantId,
                                   @Param("storeId") Long storeId, @Param("userId") Long userId,
                                   @Param("kind") String kind, @Param("from") LocalDateTime from,
                                   @Param("to") LocalDateTime to);
}
