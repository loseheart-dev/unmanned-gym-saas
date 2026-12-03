package com.hiking.gymsaas.card.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hiking.gymsaas.card.model.entity.CardLedger;
import org.apache.ibatis.annotations.Mapper;

/** 卡权益流水（append-only）。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface CardLedgerMapper extends BaseMapper<CardLedger> { }