package com.hiking.gymsaas.visit.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hiking.gymsaas.visit.model.entity.SettlementRevision;
import com.hiking.gymsaas.visit.model.entity.VisitSettlement;
import org.apache.ibatis.annotations.Mapper;

/** 到店结算与不可变修订写入（append-only），显式忽略租户改写。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface VisitSettlementMapper extends BaseMapper<VisitSettlement> { }
