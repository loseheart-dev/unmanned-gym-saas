package com.hiking.gymsaas.device.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.*;
import java.util.List;

@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface StudioMapper {
    record Gate(String id, String name, String scanCode, String onlineStatus) {}
    record Snapshot(int occupants, boolean opened, boolean lit, int alarms, boolean automatic, int quietSeconds, int lightOffDelaySeconds,
                    boolean lightHeldForReview) {}

    @Select("""
        SELECT CAST(id AS TEXT), name, scan_code, online_status FROM device
        WHERE merchant_id=#{merchant} AND store_id=#{store} AND provider='MOCK'
          AND direction='ENTRY' AND status='ACTIVE'
          AND device_type IN ('ACCESS','LOCK') AND scan_code IS NOT NULL
          AND capabilities->>'remoteOpen'='true' AND mock_scenario='SUCCESS'
        ORDER BY id
        """)
    List<Gate> gates(long merchant, long store);

    @Select("""
        SELECT (SELECT COUNT(*) FROM visit_session WHERE store_id=s.id AND status='IN_STORE') occupants,
          EXISTS(SELECT 1 FROM device_operation WHERE device_id=#{gate} AND store_id=s.id
            AND action='OPEN' AND status='SUCCEEDED' AND executed_at>=LOCALTIMESTAMP(3)-INTERVAL '6 SECOND')
          OR EXISTS(SELECT 1 FROM device_event WHERE device_id=#{gate} AND event_type='ENTRY'
            AND processing_status='PROCESSED' AND occurred_at>=LOCALTIMESTAMP(3)-INTERVAL '6 SECOND') opened,
          COALESCE((SELECT o.action='LIGHT_ON' FROM device_operation o JOIN device d ON d.id=o.device_id
            WHERE o.store_id=s.id AND d.provider='MOCK' AND o.action IN ('LIGHT_ON','LIGHT_OFF')
              AND o.status='SUCCEEDED' ORDER BY o.executed_at DESC,o.id DESC LIMIT 1),false) lit,
          (SELECT COUNT(*) FROM device_event WHERE store_id=s.id AND event_type='HUMAN_ALARM'
            AND occurred_at>=LOCALTIMESTAMP(3)-INTERVAL '1 HOUR') alarms,
          s.light_mode='AUTO' AND EXISTS(SELECT 1 FROM device WHERE store_id=s.id AND device_type='LIGHT'
            AND provider='MOCK' AND status='ACTIVE' AND mock_scenario='SUCCESS') automatic,
          s.quiet_seconds, s.light_off_delay_seconds,
          EXISTS(SELECT 1 FROM visit_session v WHERE v.store_id=s.id AND v.review_required) light_held_for_review
        FROM store s WHERE s.id=#{store} AND s.merchant_id=#{merchant}
        """)
    Snapshot snapshot(long merchant, long store, long gate);

    record Activity(String action, String status, String orderId, String orderNo, java.time.LocalDateTime at, String receiptId) {}

    @Select("""
        SELECT o.action,o.status,o.order_id::text AS order_id,b.order_no,
            COALESCE(o.executed_at,o.received_at,o.accepted_at,o.created_at) AS at,concat('open-',o.id) receipt_id
        FROM device_operation o JOIN device d ON d.id=o.device_id AND d.provider='MOCK'
        LEFT JOIN booking_order b ON b.id=o.order_id AND b.store_id=o.store_id AND b.merchant_id=o.merchant_id
        WHERE o.merchant_id=#{merchant} AND o.store_id=#{store}
          AND ((o.device_id=#{gate} AND o.action='OPEN') OR o.action IN ('LIGHT_ON','LIGHT_OFF'))
        UNION ALL
        SELECT e.event_type,e.processing_status,e.matched_order_id::text,b.order_no,e.occurred_at,concat('event-',e.id)
        FROM device_event e JOIN device d ON d.id=e.device_id AND d.provider='MOCK'
        LEFT JOIN booking_order b ON b.id=e.matched_order_id AND b.store_id=e.store_id AND b.merchant_id=e.merchant_id
        WHERE e.merchant_id=#{merchant} AND e.store_id=#{store}
          AND ((e.device_id=#{gate} AND e.event_type IN ('ENTRY','ONLINE','OFFLINE','LOW_BATTERY','DOOR_LEFT_OPEN'))
            OR e.event_type='HUMAN_ALARM')
        ORDER BY at DESC LIMIT 12
        """)
    List<Activity> events(long merchant, long store, long gate);

    @Select("""
        SELECT id FROM device WHERE merchant_id=#{merchant} AND store_id=#{store}
        AND provider='MOCK' AND device_type='CAMERA' AND status='ACTIVE' AND online_status='ONLINE'
        ORDER BY id LIMIT 1
        """)
    Long camera(long merchant, long store);

    @Select("""
        SELECT EXISTS(SELECT 1 FROM device WHERE merchant_id=#{merchant} AND store_id=#{store}
          AND provider='MOCK' AND device_type='CAMERA' AND status='ACTIVE')
        """)
    boolean hasCamera(long merchant, long store);

    @Insert("""
        INSERT INTO device_event (merchant_id,store_id,device_id,dedup_key,event_type,occurred_at,
          received_at,payload_summary,processing_status,processed_at)
        VALUES(#{merchant},#{store},#{camera},CONCAT('STUDIO:',FLOOR(EXTRACT(EPOCH FROM clock_timestamp())/10)),
          'HUMAN_ALARM',LOCALTIMESTAMP(3),LOCALTIMESTAMP(3),jsonb_build_object('source','LOCAL_CAMERA'),
          'PROCESSED',LOCALTIMESTAMP(3))
        ON CONFLICT DO NOTHING
        """)
    void activity(long merchant, long store, long camera);

    @Select("""
        SELECT light_generation FROM store WHERE merchant_id=#{merchant} AND id=#{store} FOR UPDATE
        """)
    Long lock(long merchant, long store);

    // A gap in camera observations invalidates the quiet interval. Never drive a physical light.
    @Update("""
        UPDATE store SET last_human_alarm_at=CASE WHEN #{person} THEN LOCALTIMESTAMP(3) ELSE last_human_alarm_at END,
          observation_since=CASE WHEN last_message_observed_at>=LOCALTIMESTAMP(3)-INTERVAL '7 seconds'
            THEN COALESCE(observation_since,LOCALTIMESTAMP(3)) ELSE LOCALTIMESTAMP(3) END,
          message_health='HEALTHY',last_message_observed_at=LOCALTIMESTAMP(3)
        WHERE merchant_id=#{merchant} AND id=#{store} AND NOT EXISTS
          (SELECT 1 FROM device WHERE store_id=#{store} AND provider<>'MOCK' AND status='ACTIVE')
        """)
    int observe(long merchant, long store, boolean person);

    @Insert("""
        INSERT INTO device_operation(merchant_id,store_id,device_id,operation_no,action,generation,
            business_key,next_attempt_at,request_summary,status,executed_at,received_at)
        SELECT s.merchant_id,s.id,d.id,gen_random_uuid()::text,CASE WHEN #{on} THEN 'LIGHT_ON' ELSE 'LIGHT_OFF' END,s.light_generation,
          CONCAT('STUDIO_LIGHT:',d.id,':',s.light_generation,':',gen_random_uuid()::text),LOCALTIMESTAMP(3),
          jsonb_build_object('source','STUDIO','provider','MOCK'),'SUCCEEDED',LOCALTIMESTAMP(3),LOCALTIMESTAMP(3)
        FROM store s JOIN device d ON d.store_id=s.id AND d.device_type='LIGHT'
          AND d.provider='MOCK' AND d.status='ACTIVE' AND d.online_status='ONLINE' AND d.mock_scenario='SUCCESS'
        WHERE s.id=#{store} AND s.merchant_id=#{merchant} AND s.light_mode='AUTO'
          AND (#{on} OR (NOT EXISTS(SELECT 1 FROM visit_session v WHERE v.store_id=s.id AND (v.status='IN_STORE' OR v.review_required=TRUE))
          AND (SELECT action FROM device_operation WHERE device_id=d.id AND status='SUCCEEDED'
               AND action IN ('LIGHT_ON','LIGHT_OFF') ORDER BY executed_at DESC,id DESC LIMIT 1)='LIGHT_ON'))
        """)
    int switchLight(long merchant, long store, boolean on);

}
