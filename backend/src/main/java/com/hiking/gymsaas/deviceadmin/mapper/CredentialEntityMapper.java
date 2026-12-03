package com.hiking.gymsaas.deviceadmin.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hiking.gymsaas.device.model.entity.AccessCredential;
import org.apache.ibatis.annotations.Mapper;

@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface CredentialEntityMapper extends BaseMapper<AccessCredential> { }
