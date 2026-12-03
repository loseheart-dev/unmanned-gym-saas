package com.hiking.gymsaas.deviceadmin.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hiking.gymsaas.device.model.entity.DeviceOperation;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Update;

@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface DeviceOperationEntityMapper extends BaseMapper<DeviceOperation> {

    @Update("UPDATE device_operation SET status = 'SUPERSEDED' WHERE id = #{id} AND status = 'FAILED'")
    int supersede(long id);
}
