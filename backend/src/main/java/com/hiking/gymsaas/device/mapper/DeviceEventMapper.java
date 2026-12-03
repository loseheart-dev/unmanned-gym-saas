package com.hiking.gymsaas.device.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hiking.gymsaas.device.model.entity.DeviceEvent;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/** 设备事件收件箱（16.3 Mock 注入与真实事件共用）。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface DeviceEventMapper extends BaseMapper<DeviceEvent> {

    @Select("SELECT * FROM device_event WHERE device_id = #{deviceId} AND dedup_key = #{dedupKey}")
    DeviceEvent byDedupKey(@org.apache.ibatis.annotations.Param("deviceId") long deviceId,
                           @org.apache.ibatis.annotations.Param("dedupKey") String dedupKey);

    @Select("SELECT * FROM device_event WHERE id = #{id}")
    DeviceEvent event(long id);
}
