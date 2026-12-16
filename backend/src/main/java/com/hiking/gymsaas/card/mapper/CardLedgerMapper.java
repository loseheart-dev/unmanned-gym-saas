package com.hiking.gymsaas.card.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hiking.gymsaas.card.model.entity.CardLedger;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/** 卡权益流水（append-only）。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface CardLedgerMapper extends BaseMapper<CardLedger> {
    @Select("""
            SELECT id FROM card_ledger
            WHERE merchant_id=#{merchant} AND user_id=#{user} AND member_card_id=#{card}
              AND order_id=#{orderId} AND kind=#{kind} FOR SHARE
            """)
    Long originalBenefit(long merchant, long user, long card, long orderId, String kind);
}
