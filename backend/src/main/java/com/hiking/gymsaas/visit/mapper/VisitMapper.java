package com.hiking.gymsaas.visit.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import org.apache.ibatis.annotations.Result;
import org.apache.ibatis.annotations.ResultMap;
import org.apache.ibatis.annotations.Results;
import com.hiking.gymsaas.visit.model.entity.VisitSession;
import com.hiking.gymsaas.visit.model.entity.VisitSettlement;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 到店/结算读写：顾客无"当前商家"上下文，显式忽略租户改写；
 * 每条 SQL 绑定已验证的 user_id / store_id / merchant_id 归属。
 */
@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface VisitMapper extends BaseMapper<VisitSession> {
    @Select("SELECT COALESCE((SELECT (rule_snapshot->>'exitGraceMinutes')::int FROM booking_order WHERE id=#{orderId}),0)")
    int exitGrace(Long orderId);


    /** 锁内当前时间（DB UTC），统一账单预估/确认时间基准。 */
    @Select("SELECT LOCALTIMESTAMP(3)")
    LocalDateTime lockedNow();

    @Select("SELECT * FROM visit_session WHERE id = #{id} FOR UPDATE")
    VisitSession lockVisit(long id);

    @Select("SELECT * FROM visit_session WHERE user_id = #{userId} AND store_id = #{storeId} "
            + "AND status = 'IN_STORE' FOR UPDATE")
    VisitSession lockActiveVisit(@Param("userId") long userId, @Param("storeId") long storeId);

    @Select("SELECT * FROM visit_session WHERE id = #{id}")
    VisitSession visit(long id);

    @Select("SELECT capacity FROM store WHERE id=#{storeId} AND status='OPEN' AND admission_paused=FALSE FOR UPDATE")
    Integer lockCapacity(long storeId);

    @Select("SELECT id FROM visit_session WHERE store_id=#{storeId} AND status='IN_STORE' ORDER BY id FOR UPDATE")
    List<Long> occupants(long storeId);

    @Select("SELECT * FROM visit_settlement WHERE visit_id = #{visitId} FOR UPDATE")
    @Results(id = "settlementRow", value = @Result(column = "calculation_snapshot", property = "calculationSnapshot",
            typeHandler = JacksonTypeHandler.class))
    VisitSettlement lockSettlement(long visitId);

    @Select("SELECT * FROM visit_settlement WHERE visit_id = #{visitId}")
    @ResultMap("settlementRow")
    VisitSettlement settlement(long visitId);

    /** 本次到店超时净已付（RECEIPT - REFUND，仅 SUCCEEDED）。 */
    @Select("SELECT COALESCE(SUM(CASE WHEN kind = 'RECEIPT' THEN amount_cent ELSE -amount_cent END),0) "
            + "FROM payment_record WHERE visit_id = #{visitId} AND status = 'SUCCEEDED'")
    long netPaidForVisit(long visitId);

    /** 关联订单成功净预约费（仅展示，不参与超时计算）。 */
    @Select("SELECT COALESCE(SUM(CASE WHEN kind = 'RECEIPT' THEN amount_cent ELSE -amount_cent END),0) "
            + "FROM payment_record WHERE order_id = #{orderId} AND status = 'SUCCEEDED'")
    long basePaidForOrder(long orderId);
    /** 9.10 调整前必须核实本商家、本次到店的复核待办。 */
    @Select("SELECT id, merchant_id, store_id, user_id, visit_id, category, status, resolution, resolved_by "
            + "FROM review_task WHERE id = #{taskId} AND merchant_id = #{merchantId} FOR UPDATE")
    java.util.Map<String, Object> reviewTask(@Param("taskId") long taskId, @Param("merchantId") long merchantId);

    @Update("UPDATE visit_session SET review_required = FALSE WHERE id = #{visitId}")
    int clearReview(long visitId);

    @Select("SELECT COUNT(*) FROM (SELECT 1 FROM review_task WHERE visit_id=#{visit} AND status<>'RESOLVED' AND category<>'OVERTIME_REFUND' FOR UPDATE) locked_rows")
    long unresolvedFacts(long visit);

    @Select("SELECT username FROM admin_user WHERE id=#{admin} AND merchant_id=#{merchant}")
    String operatorName(long admin,long merchant);

    @org.apache.ibatis.annotations.Insert("""
        INSERT INTO business_event(merchant_id,user_id,admin_id,event_type,target_type,target_id,actor_type,reason,detail,occurred_at)
        SELECT merchant_id,user_id,#{admin},'SETTLEMENT_REVISED','VISIT',id,'ADMIN',#{reason},
               jsonb_build_object('version',#{version},'refundPaymentId',CAST(#{refund} AS bigint)),LOCALTIMESTAMP(3) FROM visit_session WHERE id=#{visit}
        """)
    int auditSettlement(long visit,long admin,long version,String reason,Long refund);

    @org.apache.ibatis.annotations.Insert("""
        INSERT INTO review_task(merchant_id,store_id,user_id,visit_id,category,business_key,evidence)
        SELECT merchant_id,store_id,user_id,id,'OVERTIME_REFUND',CONCAT('OT_REFUND:',id,':',#{version}),
               jsonb_build_object('version',#{version},'refundDueCent',#{amount}) FROM visit_session WHERE id=#{visit}
        """)
    int reviewOverpayment(long visit,long version,long amount);
    /** 8.4 确认入场后订单进入使用中（提前入场也按实际使用记录）。 */
    @Update("UPDATE booking_order SET status = 'IN_USE' WHERE id = #{id} AND status = 'RESERVED'")
    int markOrderInUse(long id);

    @Select("SELECT order_id FROM visit_order WHERE visit_id=#{visitId} ORDER BY used_from,id LIMIT 1 FOR UPDATE")
    Long lockEntryOrderId(long visitId);

    @Select("SELECT order_id FROM visit_order WHERE visit_id=#{visitId} ORDER BY used_from,id")
    List<Long> usedOrderIds(long visitId);

    @org.apache.ibatis.annotations.Insert("""
        INSERT INTO business_event(merchant_id,user_id,event_type,target_type,target_id,device_event_id,actor_type,detail,occurred_at)
        SELECT merchant_id,user_id,'ENTRY_TIME_CORRECTED','VISIT',id,#{eventId},'DEVICE',
               jsonb_build_object('previousEntryAt',entry_at,'previousSource',entry_source,'entryAt',#{time}),#{time}
        FROM visit_session WHERE id=#{visitId}
        """)
    int recordCorrection(long visitId,long eventId,LocalDateTime time);

    @Update("""
        WITH corrected AS (
          UPDATE visit_session v SET entry_source='DEVICE',entry_at=#{time}
          FROM visit_order o,visit_settlement s
          WHERE o.visit_id=v.id AND o.order_id=#{orderId} AND s.visit_id=v.id AND s.status='NOT_READY'
            AND v.id=#{visitId} AND v.status='IN_STORE' AND v.entry_source IN ('SELF_CONFIRM','OPEN_CONFIRMED')
          RETURNING v.id
        ), adjusted AS (
          UPDATE visit_order o SET used_from=#{time} FROM corrected c WHERE o.visit_id=c.id AND o.order_id=#{orderId}
        )
        UPDATE visit_settlement s SET calculation_snapshot=jsonb_set(s.calculation_snapshot,'{entryAt}',to_jsonb(CAST(#{time} AS timestamp)))
        FROM corrected c WHERE s.visit_id=c.id
        """)
    int correctEntry(long visitId,long orderId,LocalDateTime time);

    @org.apache.ibatis.annotations.Insert("""
        INSERT INTO visit_order(merchant_id,store_id,user_id,visit_id,order_id,used_from)
        SELECT merchant_id,store_id,user_id,#{visitId},id,#{start} FROM booking_order WHERE id=#{orderId}
        """)
    int beginUse(long visitId, long orderId, LocalDateTime start);

    @Update("UPDATE visit_order SET used_to=GREATEST(used_from,#{end}) WHERE visit_id=#{visitId} AND order_id=#{orderId} AND used_to IS NULL")
    int endUse(long visitId,long orderId,LocalDateTime end);

    @Select("SELECT id FROM booking_order WHERE user_id=#{userId} AND store_id=#{storeId} "
            + "AND start_at=#{start} AND capacity_held=TRUE AND status='RESERVED' FOR UPDATE")
    Long nextReserved(long userId,long storeId,LocalDateTime start);

    @org.apache.ibatis.annotations.Insert("""
        INSERT INTO review_task(merchant_id,store_id,user_id,visit_id,category,business_key,evidence)
        SELECT merchant_id,store_id,user_id,id,'OTHER',CONCAT('VISIT_COVERAGE:',id),
          jsonb_build_object('reason','MISSING_VISIT_ORDER') FROM visit_session WHERE id=#{visitId}
        ON CONFLICT DO NOTHING
        """)
    int reviewCoverage(long visitId);

    @Update("UPDATE booking_order SET status = 'FINISHED' WHERE id = #{id} "
            + "AND status IN ('RESERVED','IN_USE') AND capacity_held=TRUE")
    int finishOrder(long id);

    // 门禁只读取订单的部分列，按实际入场记录判断，不能依赖内存中的规则快照或续时后的末单。
    @Select("""
        SELECT EXISTS(SELECT 1 FROM visit_order vo JOIN booking_order o ON o.id=vo.order_id
          WHERE vo.visit_id=#{visit} AND o.rule_snapshot->>'studioGate' IS NOT NULL)
        """)
    boolean isStudioVisit(long visit);

    @Update("""
        UPDATE device_operation op SET status='SUPERSEDED' FROM device d
        WHERE op.device_id=d.id AND d.provider='MOCK' AND op.store_id=#{store}
          AND op.status='PENDING' AND op.attempts=0 AND op.action='LIGHT_ON'
          AND op.request_summary->>'source'='VISIT' AND op.request_summary->>'visitId'=CAST(#{visit} AS text)
        """)
    int supersedeStudioLightOn(long store, long visit);

    @Update("UPDATE store SET light_generation=light_generation+1 WHERE id=#{store}")
    int advanceLightGeneration(long store);

    @org.apache.ibatis.annotations.Insert("""
        INSERT INTO device_operation(merchant_id,store_id,device_id,operation_no,action,generation,business_key,next_attempt_at,request_summary)
        SELECT s.merchant_id,s.id,d.id,gen_random_uuid()::text,#{action},s.light_generation,
          CASE WHEN #{studio} THEN CONCAT('STUDIO_VISIT:',#{visit},':',d.id,':',CAST(#{action} AS text))
               ELSE CONCAT(CAST(#{action} AS text),':',d.id,':',s.light_generation) END,
          CASE WHEN #{action}='LIGHT_ON' THEN LOCALTIMESTAMP(3) ELSE LOCALTIMESTAMP(3)
            + (s.quiet_seconds+s.light_off_delay_seconds)*INTERVAL '1 second' END,
          jsonb_build_object('source','VISIT','visitId',CAST(#{visit} AS TEXT),'provider',d.provider,'mockScenario',d.mock_scenario)
        FROM store s JOIN device d ON d.store_id=s.id AND d.status='ACTIVE' AND d.device_type='LIGHT'
        WHERE s.id=#{store} AND s.light_mode='AUTO' AND (NOT #{studio} OR d.provider='MOCK')
          AND (#{action}='LIGHT_ON' OR
          (s.message_health='HEALTHY' AND s.last_message_observed_at>=LOCALTIMESTAMP(3)-INTERVAL '7 seconds'
           AND EXISTS(SELECT 1 FROM device c WHERE c.store_id=s.id AND c.status='ACTIVE' AND c.device_type='CAMERA' AND c.online_status='ONLINE')
           AND NOT EXISTS(SELECT 1 FROM visit_session v WHERE v.store_id=s.id AND (v.status='IN_STORE' OR v.review_required=TRUE))))
        """)
    int lightTargets(long store,long visit,String action,boolean studio);

    @Update("""
        UPDATE device_operation op SET status='SUPERSEDED' FROM store s
        WHERE s.id=op.store_id AND s.id=#{store} AND op.action IN ('LIGHT_ON','LIGHT_OFF') AND op.generation<s.light_generation
          AND op.status='PENDING' AND op.attempts=0
        """)
    int supersedeLightTargets(long store);

    // The last activity must belong to this visit and the observation stream must be uninterrupted.
    @Select("""
        SELECT s.last_human_alarm_at FROM store s JOIN visit_session v ON v.store_id=s.id
        JOIN visit_order vo ON vo.visit_id=v.id AND vo.order_id=v.last_order_id AND vo.voided_at IS NULL
        JOIN booking_order o ON o.id=vo.order_id AND o.status='IN_USE' AND NOT o.review_required
        JOIN review_task t ON t.visit_id=v.id AND t.business_key='VISIT_CHECK:'||v.id
        WHERE v.id=#{id} AND v.status='IN_STORE' AND NOT v.review_required AND vo.used_to IS NULL
          AND t.category='SUSPECTED_EXIT' AND t.status='OPEN' AND t.assignee_admin_id IS NULL
          AND s.message_health='HEALTHY' AND s.last_message_observed_at>=LOCALTIMESTAMP(3)-INTERVAL '7 seconds'
          AND s.observation_since<=s.last_human_alarm_at AND s.last_human_alarm_at>v.entry_at
          AND s.last_human_alarm_at>=vo.used_from
          AND s.last_human_alarm_at<=s.last_message_observed_at-make_interval(mins => s.inactivity_minutes)
          AND EXISTS(SELECT 1 FROM device d WHERE d.store_id=s.id AND d.device_type='CAMERA'
                AND d.status='ACTIVE' AND d.online_status='ONLINE')
          AND NOT EXISTS(SELECT 1 FROM visit_session x WHERE x.store_id=s.id AND x.id<>v.id
                AND (x.status='IN_STORE' OR x.exit_at>=s.last_human_alarm_at))
          AND NOT EXISTS(SELECT 1 FROM visit_order x WHERE x.visit_id=v.id AND x.id<>vo.id AND x.voided_at IS NULL)
          AND NOT EXISTS(SELECT 1 FROM device_operation op WHERE op.store_id=s.id AND op.action='OPEN'
                AND op.status IN ('PENDING','RUNNING','UNKNOWN'))
        FOR UPDATE OF s,t SKIP LOCKED
        """)
    LocalDateTime inferredExit(long id);

    @Update("""
        UPDATE review_task SET evidence=evidence||jsonb_build_object('source','CAMERA','autoExit',true,
            'lastActivity',CAST(#{exit} AS timestamp),'note','已按最后活动时间推断离场，请核对录像后确认账单'),
            updated_at=LOCALTIMESTAMP(3)
        WHERE visit_id=#{id} AND business_key='VISIT_CHECK:'||visit_id AND status='OPEN'
        """)
    int noteInferred(long id, LocalDateTime exit);

    @Update("""
        UPDATE visit_order vo SET used_to=GREATEST(vo.used_from,LEAST(#{exit},o.end_at))
        FROM booking_order o WHERE vo.visit_id=#{id} AND o.id=vo.order_id AND vo.voided_at IS NULL
          AND o.status='FINISHED' AND NOT EXISTS(
            SELECT 1 FROM visit_session x WHERE x.user_id=vo.user_id AND x.id<>vo.visit_id
            AND x.entry_at>=vo.used_from AND x.entry_at<#{exit})
        """)
    int correctInferredUse(long id, LocalDateTime exit);

    @Update("UPDATE visit_session SET status = 'LEFT', exit_at = #{exitAt}, exit_source = #{source}, "
            + "review_required = #{reviewRequired} WHERE id = #{id} AND (status = 'IN_STORE' "
            + "OR (exit_source='CAMERA_INFERRED' AND review_required AND #{source}='MERCHANT_REVIEW'))")
    int leave(@Param("id") long id, @Param("exitAt") LocalDateTime exitAt, @Param("source") String source,
              @Param("reviewRequired") boolean reviewRequired);

    @Update("UPDATE visit_session SET last_order_id = #{orderId}, authorized_end_at = #{authorizedEndAt} "
            + "WHERE id = #{id}")
    int extendWindow(@Param("id") long id, @Param("orderId") long orderId,
                     @Param("authorizedEndAt") LocalDateTime authorizedEndAt);
}
