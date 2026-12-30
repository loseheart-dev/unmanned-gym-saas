package com.hiking.gymsaas.booking.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.hiking.gymsaas.booking.model.entity.BookingOrder;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.*;

@Mapper
@InterceptorIgnore(tenantLine = "true")
public interface CancellationMapper {
    @Select("""
        SELECT c.id FROM access_credential c WHERE c.merchant_id=#{merchantId} AND c.store_id=#{storeId}
          AND c.user_id=#{userId} AND EXISTS (SELECT 1 FROM credential_window w WHERE w.credential_id=c.id
            AND w.generation=c.generation AND w.basis_order_ids @> jsonb_build_array(CAST(#{id} AS TEXT)) FOR SHARE)
          ORDER BY c.id FOR UPDATE
        """)
    List<Long> affected(BookingOrder order);

    @Update("UPDATE access_credential SET generation=generation+1 WHERE id=#{id}")
    int advance(long id);

    // Intersect with previously authorised intervals so removing an order cannot extend device access.
    @Insert("""
        INSERT INTO credential_window(merchant_id,store_id,user_id,credential_id,generation,valid_from,valid_to,basis_order_ids)
        WITH parts AS (
          SELECT c.merchant_id,c.store_id,c.user_id,c.id credential_id,c.generation,o.id order_id,
                 GREATEST(mono_entry_start(o.start_at,o.rule_snapshot),w.valid_from) lo,LEAST(mono_exit_deadline(o.end_at,o.rule_snapshot),w.valid_to) hi
          FROM access_credential c JOIN credential_window w ON w.credential_id=c.id AND w.generation=c.generation-1
          JOIN booking_order o ON o.user_id=c.user_id AND o.store_id=c.store_id AND o.merchant_id=c.merchant_id
           AND w.basis_order_ids @> jsonb_build_array(CAST(o.id AS TEXT))
          WHERE c.id=#{id} AND o.status IN ('RESERVED','IN_USE') AND o.capacity_held=TRUE
            AND o.start_at<w.valid_to AND o.end_at>w.valid_from
        ), edges AS (
          SELECT parts.*,MAX(hi) OVER (ORDER BY lo,hi,order_id ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING) prev_hi FROM parts
        ), islands AS (
          SELECT edges.*,SUM((prev_hi IS NULL OR lo>prev_hi)::int) OVER (ORDER BY lo,hi,order_id) grp FROM edges
        )
        SELECT merchant_id,store_id,user_id,credential_id,generation,MIN(lo),MAX(hi),jsonb_agg(CAST(order_id AS TEXT))
        FROM islands GROUP BY merchant_id,store_id,user_id,credential_id,generation,grp
        """)
    int rebuild(long id);

    @Select("""
        SELECT COUNT(*) FROM access_credential c WHERE c.id=#{id} AND c.observed_status='NOT_GRANTED'
          AND NOT EXISTS(SELECT 1 FROM credential_window w WHERE w.credential_id=c.id AND w.generation=c.generation FOR SHARE)
          AND NOT EXISTS(SELECT 1 FROM device_operation d WHERE d.credential_id=c.id
            AND (d.status<>'SUPERSEDED' OR d.attempts>0) FOR SHARE)
        """)
    int neverGranted(long id);

    @Insert("""
        INSERT INTO device_operation(merchant_id,store_id,device_id,user_id,order_id,credential_id,operation_no,
          action,generation,business_key,request_summary)
        SELECT c.merchant_id,c.store_id,c.device_id,c.user_id,#{orderId},c.id,gen_random_uuid()::text,'SYNC_CREDENTIAL',
          c.generation,CONCAT(CASE WHEN #{source}='ORDER_CANCELLATION' THEN 'CANCEL_SYNC' ELSE 'VISIT_SYNC' END,':',c.id,':',c.generation),jsonb_build_object('source',CAST(#{source} AS text),
            'provider',d.provider,'mockScenario',d.mock_scenario)
        FROM access_credential c JOIN device d ON d.id=c.device_id WHERE c.id=#{credentialId}
        """)
    int enqueue(long credentialId,long orderId,String source);

    @Select("""
        SELECT DISTINCT order_id FROM device_operation
        WHERE action='SYNC_CREDENTIAL' AND status='PENDING'
          AND request_summary->>'source'='VISIT_FINISH' AND request_summary->>'provider'='MOCK'
          AND request_summary->>'mockScenario' IN ('SUCCESS','DUPLICATE_EVENT','FAILURE','EXECUTED_TIMEOUT')
        ORDER BY order_id LIMIT 100
        """)
    List<Long> pendingVisitTargets();

    // A mock acknowledgement is scoped to the exact current target. Real providers supply their own evidence.
    @Update("""
        WITH confirmed AS (
          UPDATE device_operation op SET status='SUCCEEDED',executed_at=LOCALTIMESTAMP(3),received_at=LOCALTIMESTAMP(3)
          FROM access_credential c JOIN device d ON d.id=c.device_id AND d.provider='MOCK' AND d.status='ACTIVE'
          WHERE c.id=op.credential_id AND c.generation=op.generation AND op.order_id=#{id} AND op.action='SYNC_CREDENTIAL' AND op.status='PENDING'
          AND op.request_summary->>'source' IN ('ORDER_CANCELLATION','VISIT_FINISH') AND op.request_summary->>'provider'='MOCK'
          AND op.request_summary->>'mockScenario' IN ('SUCCESS','DUPLICATE_EVENT')
          AND NOT EXISTS (SELECT 1 FROM (SELECT DISTINCT credential_id FROM device_operation
            WHERE status IN ('RUNNING','UNKNOWN')) pending WHERE pending.credential_id=c.id)
          RETURNING op.credential_id,op.generation
        )
        UPDATE access_credential c SET observed_generation=c.generation,
          observed_status=CASE WHEN EXISTS(SELECT 1 FROM credential_window w
            WHERE w.credential_id=c.id AND w.generation=c.generation) THEN 'ACTIVE' ELSE 'REVOKED' END
        FROM confirmed WHERE c.id=confirmed.credential_id AND c.generation=confirmed.generation
        """)
    int confirmMock(long id);

    @Update("""
        UPDATE device_operation op
        SET status=CASE WHEN op.request_summary->>'mockScenario'='FAILURE' THEN 'FAILED' ELSE 'UNKNOWN' END,
            received_at=LOCALTIMESTAMP(3) FROM device d
        WHERE d.id=op.device_id AND d.provider='MOCK' AND op.order_id=#{id} AND op.action='SYNC_CREDENTIAL' AND op.status='PENDING'
          AND op.request_summary->>'source' IN ('ORDER_CANCELLATION','VISIT_FINISH') AND op.request_summary->>'provider'='MOCK'
          AND op.request_summary->>'mockScenario' IN ('FAILURE','EXECUTED_TIMEOUT')
        """)
    int recordMockFailure(long id);

    @Insert("""
        INSERT INTO review_task(merchant_id,store_id,user_id,order_id,category,business_key,evidence)
        SELECT merchant_id,store_id,user_id,id,'REVOKE_UNKNOWN',CONCAT('CANCEL_REVOKE:',id),
          jsonb_build_object('reason','取消撤权超过五分钟未确认') FROM booking_order WHERE id=#{id}
          AND status='CANCEL_PENDING' AND cancel_stage='REVOKE_PENDING'
          AND cancel_requested_at<=LOCALTIMESTAMP(3)-INTERVAL '5 MINUTE'
        ON CONFLICT DO NOTHING
        """)
    int escalate(long id);

    @Update("""
        UPDATE device_operation SET status='SUPERSEDED' WHERE credential_id=#{id} AND action='SYNC_CREDENTIAL'
          AND status='PENDING' AND attempts=0 AND generation<(SELECT generation FROM access_credential WHERE id=#{id})
        """)
    int supersedeUnsent(long id);

    @Select("""
        SELECT COUNT(*) FROM device_operation op JOIN access_credential c ON c.id=op.credential_id
        WHERE op.order_id=#{id} AND op.action='SYNC_CREDENTIAL'
          AND op.request_summary->>'source'='ORDER_CANCELLATION' AND (
            NOT(c.observed_generation  IS NOT DISTINCT FROM  c.generation) OR c.observed_status NOT IN ('ACTIVE','REVOKED')
            OR EXISTS(SELECT 1 FROM credential_window w WHERE w.credential_id=c.id AND w.generation=c.generation
              AND w.basis_order_ids @> jsonb_build_array(CAST(#{id} AS TEXT)) FOR SHARE)
            OR (c.observed_status='ACTIVE' AND NOT EXISTS(SELECT 1 FROM credential_window w
              WHERE w.credential_id=c.id AND w.generation=c.generation FOR SHARE))
            OR (c.observed_status='REVOKED' AND EXISTS(SELECT 1 FROM credential_window w
              WHERE w.credential_id=c.id AND w.generation=c.generation FOR SHARE))
            OR EXISTS(SELECT 1 FROM device_operation d WHERE d.credential_id=c.id
              AND d.status IN ('PENDING','RUNNING','UNKNOWN') FOR SHARE))
        """)
    int unconfirmed(long id);

    @Update("""
        UPDATE booking_order SET cancel_stage='RETURN_PENDING'
        WHERE id=#{id} AND status='CANCEL_PENDING' AND cancel_stage='REVOKE_PENDING'
        """)
    int readyToRefund(long id);

    @Update("""
        UPDATE review_task SET status='PROCESSING',evidence=jsonb_set(evidence,'{pendingCancellation}',
          jsonb_build_object('orderId',CAST(#{orderId} AS TEXT),'adminId',CAST(#{adminId} AS TEXT)))
        WHERE id=#{taskId} AND merchant_id=#{merchantId} AND status IN ('OPEN','PROCESSING')
          AND (evidence->'pendingCancellation' IS NULL OR evidence->'pendingCancellation'->>'orderId'=CAST(#{orderId} AS TEXT))
        """)
    int associateTask(long taskId,long merchantId,long orderId,long adminId);

    @Update("""
        UPDATE review_task SET status='RESOLVED',resolved_at=#{now},
          resolved_by=CAST(evidence->'pendingCancellation'->>'adminId' AS BIGINT),
          resolution=LEFT(CONCAT('订单故障取消：',CAST(#{reason} AS text)),500)
        WHERE merchant_id=#{merchantId} AND status='PROCESSING'
          AND evidence->'pendingCancellation'->>'orderId'=CAST(#{orderId} AS TEXT)
        """)
    int resolveTasks(long orderId,long merchantId,String reason,LocalDateTime now);
}
