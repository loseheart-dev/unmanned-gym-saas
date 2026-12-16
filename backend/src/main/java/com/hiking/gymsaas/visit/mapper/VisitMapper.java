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

    /** 锁内当前时间（DB UTC），统一账单预估/确认时间基准。 */
    @Select("SELECT UTC_TIMESTAMP(3)")
    LocalDateTime lockedNow();

    @Select("SELECT * FROM visit_session WHERE id = #{id} FOR UPDATE")
    VisitSession lockVisit(long id);

    @Select("SELECT * FROM visit_session WHERE user_id = #{userId} AND store_id = #{storeId} "
            + "AND status = 'IN_STORE' FOR UPDATE")
    VisitSession lockActiveVisit(@Param("userId") long userId, @Param("storeId") long storeId);

    @Select("SELECT * FROM visit_session WHERE id = #{id}")
    VisitSession visit(long id);

    @Select("SELECT capacity FROM store WHERE id=#{storeId} AND status='OPEN' AND admission_paused=0 FOR UPDATE")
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

    @Update("UPDATE visit_session SET review_required = 0 WHERE id = #{visitId}")
    int clearReview(long visitId);

    @Select("SELECT COUNT(*) FROM review_task WHERE visit_id=#{visit} AND status<>'RESOLVED' AND category<>'OVERTIME_REFUND' FOR UPDATE")
    long unresolvedFacts(long visit);

    @Select("SELECT username FROM admin_user WHERE id=#{admin} AND merchant_id=#{merchant}")
    String operatorName(long admin,long merchant);

    @org.apache.ibatis.annotations.Insert("""
        INSERT INTO business_event(merchant_id,user_id,admin_id,event_type,target_type,target_id,actor_type,reason,detail,occurred_at)
        SELECT merchant_id,user_id,#{admin},'SETTLEMENT_REVISED','VISIT',id,'ADMIN',#{reason},
               JSON_OBJECT('version',#{version},'refundPaymentId',#{refund}),UTC_TIMESTAMP(3) FROM visit_session WHERE id=#{visit}
        """)
    int auditSettlement(long visit,long admin,long version,String reason,Long refund);

    @org.apache.ibatis.annotations.Insert("""
        INSERT INTO review_task(merchant_id,store_id,user_id,visit_id,category,business_key,evidence)
        SELECT merchant_id,store_id,user_id,id,'OVERTIME_REFUND',CONCAT('OT_REFUND:',id,':',#{version}),
               JSON_OBJECT('version',#{version},'refundDueCent',#{amount}) FROM visit_session WHERE id=#{visit}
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
               JSON_OBJECT('previousEntryAt',entry_at,'previousSource',entry_source,'entryAt',#{time}),#{time}
        FROM visit_session WHERE id=#{visitId}
        """)
    int recordCorrection(long visitId,long eventId,LocalDateTime time);

    @Update("""
        UPDATE visit_session v JOIN visit_order o ON o.visit_id=v.id AND o.order_id=#{orderId}
        JOIN visit_settlement s ON s.visit_id=v.id AND s.status='NOT_READY'
        SET v.entry_source='DEVICE',v.entry_at=#{time},o.used_from=#{time},
            s.calculation_snapshot=JSON_SET(s.calculation_snapshot,'$.entryAt',#{time})
        WHERE v.id=#{visitId} AND v.status='IN_STORE' AND v.entry_source IN ('SELF_CONFIRM','OPEN_CONFIRMED')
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
            + "AND start_at=#{start} AND capacity_held=1 AND status='RESERVED' FOR UPDATE")
    Long nextReserved(long userId,long storeId,LocalDateTime start);

    @org.apache.ibatis.annotations.Insert("""
        INSERT INTO review_task(merchant_id,store_id,user_id,visit_id,category,business_key,evidence)
        SELECT merchant_id,store_id,user_id,id,'OTHER',CONCAT('VISIT_COVERAGE:',id),
          JSON_OBJECT('reason','MISSING_VISIT_ORDER') FROM visit_session WHERE id=#{visitId}
        ON DUPLICATE KEY UPDATE id=review_task.id
        """)
    int reviewCoverage(long visitId);

    @Update("UPDATE booking_order SET status = 'FINISHED' WHERE id = #{id} "
            + "AND status IN ('RESERVED','IN_USE') AND capacity_held=1")
    int finishOrder(long id);

    @Update("UPDATE store SET light_generation=light_generation+1 WHERE id=#{store}")
    int advanceLightGeneration(long store);

    @org.apache.ibatis.annotations.Insert("""
        INSERT INTO device_operation(merchant_id,store_id,device_id,operation_no,action,generation,business_key,next_attempt_at,request_summary)
        SELECT s.merchant_id,s.id,d.id,UUID(),#{action},s.light_generation,CONCAT(#{action},':',d.id,':',s.light_generation),
          IF(#{action}='LIGHT_ON',UTC_TIMESTAMP(3),TIMESTAMPADD(MINUTE,5,UTC_TIMESTAMP(3))),
          JSON_OBJECT('source','VISIT','visitId',CAST(#{visit} AS CHAR),'provider',d.provider,'mockScenario',d.mock_scenario)
        FROM store s JOIN device d ON d.store_id=s.id AND d.status='ACTIVE' AND d.device_type='LIGHT'
        WHERE s.id=#{store} AND s.light_mode='AUTO' AND (#{action}='LIGHT_ON' OR
          (s.message_health='HEALTHY' AND s.last_message_observed_at>=s.last_human_alarm_at+INTERVAL 15 MINUTE
           AND s.last_human_alarm_at<=UTC_TIMESTAMP(3)-INTERVAL 15 MINUTE
           AND EXISTS(SELECT 1 FROM device c WHERE c.store_id=s.id AND c.status='ACTIVE' AND c.device_type='CAMERA' AND c.online_status='ONLINE')
           AND NOT EXISTS(SELECT 1 FROM visit_session v WHERE v.store_id=s.id AND (v.status='IN_STORE' OR v.review_required=1))))
        """)
    int lightTargets(long store,long visit,String action);

    @Update("""
        UPDATE device_operation op JOIN store s ON s.id=op.store_id
        SET op.status='SUPERSEDED'
        WHERE s.id=#{store} AND op.action IN ('LIGHT_ON','LIGHT_OFF') AND op.generation<s.light_generation
          AND op.status='PENDING' AND op.attempts=0
        """)
    int supersedeLightTargets(long store);

    @Update("UPDATE visit_session SET status = 'LEFT', exit_at = #{exitAt}, exit_source = #{source}, "
            + "review_required = #{reviewRequired} WHERE id = #{id} AND status = 'IN_STORE'")
    int leave(@Param("id") long id, @Param("exitAt") LocalDateTime exitAt, @Param("source") String source,
              @Param("reviewRequired") boolean reviewRequired);

    @Update("UPDATE visit_session SET last_order_id = #{orderId}, authorized_end_at = #{authorizedEndAt} "
            + "WHERE id = #{id}")
    int extendWindow(@Param("id") long id, @Param("orderId") long orderId,
                     @Param("authorizedEndAt") LocalDateTime authorizedEndAt);
}
