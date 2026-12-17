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

    @Update("UPDATE device_operation SET status = 'SUCCEEDED', executed_at = #{executed}, "
            + "received_at = #{received}, result_summary = CAST(#{resultSummary} AS JSONB) "
            + "WHERE id = #{id} AND status IN ('PENDING','RUNNING')")
    int markSucceeded(@Param("id") long id, @Param("executed") LocalDateTime executed, @Param("received") LocalDateTime received,
                      @Param("resultSummary") String resultSummary);

    @Update("UPDATE device_operation SET status = 'FAILED', received_at = #{now}, error_code = #{errorCode}, "
            + "error_message = #{errorMessage}, result_summary = CAST(#{resultSummary} AS JSONB) "
            + "WHERE id = #{id} AND status IN ('PENDING','RUNNING')")
    int markFailed(@Param("id") long id, @Param("now") LocalDateTime now, @Param("errorCode") String errorCode,
                   @Param("errorMessage") String errorMessage, @Param("resultSummary") String resultSummary);
    /** 8.4 确认入场后把 OPEN 任务绑定到店，保证同一操作不会创建第二次到店（entry_visit_guard）。 */
    @Update("UPDATE device_operation SET visit_id = #{visitId}, entry_visit_guard = #{visitId} "
            + "WHERE id = #{id} AND status = 'SUCCEEDED' AND entry_visit_guard IS NULL")
    int bindEntryVisit(@Param("id") long id, @Param("visitId") long visitId);

    @org.apache.ibatis.annotations.Insert("""
        INSERT INTO business_event(merchant_id,user_id,event_type,target_type,target_id,device_event_id,actor_type,detail,occurred_at)
        SELECT merchant_id,user_id,'OPEN_CONFIRMED','VISIT',visit_id,#{eventId},'DEVICE',
               jsonb_build_object('operationId',id,'generation',generation),executed_at FROM device_operation WHERE id=#{id}
        """)
    int auditEntry(long id, Long eventId);

    @Update("UPDATE device_operation SET status='UNKNOWN',received_at=#{received},error_code='OPERATION_UNCERTAIN' "
            + "WHERE id=#{id} AND status IN ('PENDING','RUNNING')")
    int uncertain(long id, LocalDateTime received);
}
