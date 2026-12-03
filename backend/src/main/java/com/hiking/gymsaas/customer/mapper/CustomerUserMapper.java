package com.hiking.gymsaas.customer.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hiking.gymsaas.account.model.entity.CustomerUser;
import org.apache.ibatis.annotations.Mapper;

/** 全局顾客资料读取（昵称等；手机号仅存密文）。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface CustomerUserMapper extends BaseMapper<CustomerUser> { }
