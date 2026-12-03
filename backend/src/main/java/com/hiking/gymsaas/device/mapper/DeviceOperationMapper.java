package com.hiking.gymsaas.device.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.hiking.gymsaas.device.model.entity.DeviceOperation;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

/** 开门/凭证/灯控命令写入：显式忽略租户改写，由 Service 校验归属。 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface DeviceOperationMapper extends BaseMapper<DeviceOperation> {

    @Update("UPDATE device_operation SET status = 'SUCCEEDED', accepted_at = #{now}, executed_at = #{now}, "
            + "received_at = #{now}, result_summary = CAST(#{resultSummary} AS JSON) "
            + "WHERE id = #{id} AND status IN ('PENDING','RUNNING')")
    int markSucceeded(@Param("id") long id, @Param("now") LocalDateTime now,
                      @Param("resultSummary") String resultSummary);

    @Update("UPDATE device_operation SET status = 'FAILED', received_at = #{now}, error_code = #{errorCode}, "
            + "error_message = #{errorMessage}, result_summary = CAST(#{resultSummary} AS JSON) "
            + "WHERE id = #{id} AND status IN ('PENDING','RUNNING')")
    int markFailed(@Param("id") long id, @Param("now") LocalDateTime now, @Param("errorCode") String errorCode,
                   @Param("errorMessage") String errorMessage, @Param("resultSummary") String resultSummary);
}
