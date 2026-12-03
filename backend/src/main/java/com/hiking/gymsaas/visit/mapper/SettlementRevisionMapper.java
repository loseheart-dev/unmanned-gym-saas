package com.hiking.gymsaas.visit.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hiking.gymsaas.visit.model.entity.SettlementRevision;
import org.apache.ibatis.annotations.Mapper;

/** 结算修订只追加、不覆盖（append-only）。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface SettlementRevisionMapper extends BaseMapper<SettlementRevision> { }
