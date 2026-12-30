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

    /** 并发去重：唯一键冲突后用当前读确认最新已提交事件，避免事务旧快照读不到。 */
    @Select("SELECT * FROM device_event WHERE device_id = #{deviceId} AND dedup_key = #{dedupKey} FOR UPDATE")
    DeviceEvent byDedupKeyForUpdate(@org.apache.ibatis.annotations.Param("deviceId") long deviceId,
                                    @org.apache.ibatis.annotations.Param("dedupKey") String dedupKey);

    @Select("""
        SELECT id FROM device_event WHERE payload_summary->>'mock'='true' AND
        ((processing_status IN ('PENDING','FAILED') AND next_attempt_at<=LOCALTIMESTAMP(3))
         OR (processing_status='PROCESSING' AND lease_until<=LOCALTIMESTAMP(3)))
        ORDER BY next_attempt_at,id LIMIT 50
        """)
    java.util.List<Long> ready();

    @org.apache.ibatis.annotations.Update("""
        UPDATE device_event SET processing_status='PROCESSING', attempts=attempts+1,
          lease_until=LOCALTIMESTAMP(3)+INTERVAL '30 seconds'
        WHERE id=#{id} AND payload_summary->>'mock'='true' AND
         ((processing_status IN ('PENDING','FAILED') AND next_attempt_at<=LOCALTIMESTAMP(3))
          OR (processing_status='PROCESSING' AND lease_until<=LOCALTIMESTAMP(3)))
        """)
    int claim(long id);

    @Select("SELECT attempts FROM device_event WHERE id=#{id} AND processing_status='PROCESSING' "
            + "AND lease_until>LOCALTIMESTAMP(3) FOR UPDATE")
    Long version(long id);

    @Select("SELECT * FROM device_event WHERE id=#{id} AND processing_status='PROCESSING' AND attempts=#{version} "
            + "AND lease_until>LOCALTIMESTAMP(3) FOR UPDATE")
    @org.apache.ibatis.annotations.Results(@org.apache.ibatis.annotations.Result(column="payload_summary",property="payloadSummary",
            typeHandler=com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler.class))
    DeviceEvent claimed(long id,long version);

    @org.apache.ibatis.annotations.Update("""
        UPDATE device_event SET processing_status=#{processingStatus}, matched_user_id=#{matchedUserId},
          matched_order_id=#{matchedOrderId},operation_id=#{operationId},error_message=#{errorMessage},
          processed_at=LOCALTIMESTAMP(3),lease_until=NULL
        WHERE id=#{id} AND processing_status='PROCESSING' AND attempts=#{attempts} AND lease_until>LOCALTIMESTAMP(3)
        """)
    int complete(DeviceEvent event);

    @org.apache.ibatis.annotations.Update("""
        UPDATE device_event SET processing_status=#{status},error_message=#{reason},lease_until=NULL,
          next_attempt_at=LOCALTIMESTAMP(3)+LEAST(attempts*5,300)*INTERVAL '1 second'
        WHERE id=#{id} AND processing_status='PROCESSING' AND attempts=#{version} AND lease_until>LOCALTIMESTAMP(3)
        """)
    int failed(long id,long version,String status,String reason);

    @org.apache.ibatis.annotations.Insert("""
        INSERT INTO review_task(merchant_id,store_id,category,business_key,evidence)
        SELECT merchant_id,store_id,'OTHER',CONCAT('DEVICE_EVENT:',id),
          jsonb_build_object('eventId',CAST(id AS TEXT),'reason',error_message) FROM device_event WHERE id=#{id}
        ON CONFLICT DO NOTHING
        """)
    int review(long id);

    // 测试在场期间暂缓关灯，保留原任务。离场后仍按原代际、监控和在场状态重新判断。
    String NO_STUDIO_OCCUPANT = """
        AND (op.action<>'LIGHT_OFF' OR NOT EXISTS (
          SELECT 1 FROM visit_session v JOIN visit_order vo ON vo.visit_id=v.id
          JOIN booking_order o ON o.id=vo.order_id
          WHERE v.store_id=op.store_id AND v.status='IN_STORE' AND o.rule_snapshot->>'studioGate' IS NOT NULL))
        """;

    @org.apache.ibatis.annotations.Update("""
        WITH decision AS (SELECT op.id,CASE WHEN s.light_mode<>'AUTO' OR d.status<>'ACTIVE' OR s.light_generation<>op.generation
             OR (op.action='LIGHT_OFF' AND (s.message_health<>'HEALTHY'
               OR s.last_human_alarm_at>op.created_at
               OR s.last_message_observed_at IS NULL OR s.last_message_observed_at<LOCALTIMESTAMP(3)-INTERVAL '7 seconds'
               OR COALESCE(GREATEST(s.observation_since,s.last_human_alarm_at),LOCALTIMESTAMP(3))
                    >s.last_message_observed_at-(s.quiet_seconds+s.light_off_delay_seconds)*INTERVAL '1 second'
               OR EXISTS(SELECT 1 FROM device_operation done WHERE done.device_id=op.device_id
                    AND done.id<>op.id AND done.action='LIGHT_OFF' AND done.status='SUCCEEDED' AND done.executed_at>=op.created_at)
               OR EXISTS(SELECT 1 FROM visit_session v WHERE v.store_id=s.id AND (v.status='IN_STORE' OR v.review_required=TRUE))
               OR NOT EXISTS(SELECT 1 FROM device c WHERE c.store_id=s.id AND c.device_type='CAMERA'
                 AND c.status='ACTIVE' AND c.online_status='ONLINE'))) THEN 'SUPERSEDED'
             WHEN d.mock_scenario IN ('SUCCESS','DUPLICATE_EVENT') THEN 'SUCCEEDED'
             WHEN d.mock_scenario='FAILURE' THEN 'FAILED' ELSE 'UNKNOWN' END outcome
          FROM device_operation op JOIN store s ON s.id=op.store_id
          JOIN device d ON d.id=op.device_id AND d.provider='MOCK'
          WHERE op.id=#{id} AND op.status='PENDING' AND op.next_attempt_at<=LOCALTIMESTAMP(3)
          AND op.action IN ('LIGHT_ON','LIGHT_OFF') AND op.request_summary->>'source'='VISIT'
        """ + NO_STUDIO_OCCUPANT + """
        )
        UPDATE device_operation op SET status=outcome,
          executed_at=CASE WHEN outcome='SUCCEEDED' THEN LOCALTIMESTAMP(3) END,received_at=LOCALTIMESTAMP(3)
        FROM decision WHERE decision.id=op.id AND op.status='PENDING'
        """)
    int applyMockLight(long id);

    @Select("""
        SELECT id FROM device_operation op WHERE status='PENDING' AND next_attempt_at<=LOCALTIMESTAMP(3)
        AND action IN ('LIGHT_ON','LIGHT_OFF') AND request_summary->>'source'='VISIT'
        AND request_summary->>'provider'='MOCK'
        """ + NO_STUDIO_OCCUPANT + """
        ORDER BY next_attempt_at,id LIMIT 100
        """)
    java.util.List<Long> readyLights();

    @org.apache.ibatis.annotations.Insert("""
        INSERT INTO review_task(merchant_id,store_id,category,business_key,evidence)
        SELECT merchant_id,store_id,'OTHER',CONCAT('VISIT_LIGHT:',id),jsonb_build_object('operationId',CAST(id AS TEXT),'status',status)
        FROM device_operation WHERE id=#{id} AND status IN ('FAILED','UNKNOWN')
        ON CONFLICT DO NOTHING
        """)
    int reviewLight(long id);

    @org.apache.ibatis.annotations.Update("""
        UPDATE device SET battery_percent=#{battery},observed_at=#{at}
        WHERE id=#{device} AND provider='MOCK' AND (observed_at IS NULL OR observed_at<=#{at})
        """)
    void updateBattery(long device,int battery,java.time.LocalDateTime at);

    @org.apache.ibatis.annotations.Update("""
        UPDATE store s SET last_human_alarm_at=GREATEST(s.last_human_alarm_at,e.occurred_at)
        FROM device_event e WHERE e.id=#{id} AND e.store_id=s.id
        """)
    void noteActivity(long id);

    @org.apache.ibatis.annotations.Insert("""
        INSERT INTO review_task(merchant_id,store_id,category,business_key,evidence)
        SELECT merchant_id,store_id,CASE WHEN event_type='DOOR_LEFT_OPEN' THEN event_type ELSE 'SUSPECTED_INTRUSION' END,
            CONCAT('STUDIO_ALARM:',id),jsonb_build_object('eventId',id,'deviceId',device_id,'observedAt',occurred_at)
        FROM device_event e WHERE id=#{id} AND (event_type='DOOR_LEFT_OPEN' OR
          (NOT EXISTS(SELECT 1 FROM booking_order o WHERE o.store_id=e.store_id AND o.start_at<=e.occurred_at
            AND o.end_at>e.occurred_at AND o.status IN ('RESERVED','IN_USE','FINISHED'))
          AND NOT EXISTS(SELECT 1 FROM visit_session v WHERE v.store_id=e.store_id AND v.entry_at<=e.occurred_at
            AND (v.exit_at IS NULL OR v.exit_at>=e.occurred_at))))
        ON CONFLICT DO NOTHING
        """)
    void reviewAlarm(long id);
}
