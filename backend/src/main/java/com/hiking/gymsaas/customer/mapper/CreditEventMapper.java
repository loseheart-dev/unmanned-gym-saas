package com.hiking.gymsaas.customer.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hiking.gymsaas.account.model.entity.CreditEvent;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 信用流水（append-only）；冲正按原事件唯一。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface CreditEventMapper extends BaseMapper<CreditEvent> {

    @Select("SELECT * FROM credit_event WHERE id = #{id} AND merchant_id = #{merchantId}")
    CreditEvent lockEvent(@Param("id") long id, @Param("merchantId") long merchantId);

    @Select("SELECT COUNT(*) FROM credit_event WHERE reversal_of_id = #{originalId}")
    int reversalCount(long originalId);

    @Select("SELECT COUNT(*) FROM visit_order WHERE visit_id = #{visitId} AND order_id = #{orderId} "
            + "AND merchant_id = #{merchantId} AND user_id = #{userId}")
    int visitContainsOrder(@Param("visitId") long visitId, @Param("orderId") long orderId,
                           @Param("merchantId") long merchantId, @Param("userId") long userId);
}
