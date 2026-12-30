package com.hiking.gymsaas.device.mapper;

import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!bootstrap")
@RequiredArgsConstructor
public class QuickTestCleanupMapper {
    private final NamedParameterJdbcTemplate db;

    public long owner(long merchant, long store, long root) {
        return db.queryForList("""
            SELECT user_id FROM booking_order WHERE merchant_id=:merchant AND store_id=:store AND id=:root AND
            """ + QuickTestMapper.UNCLEARED, Map.of("merchant", merchant, "store", store, "root", root), Long.class)
                .stream().findFirst().orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    public record Scope(List<Long> orders, MapSqlParameterSource args) {}

    // The caller holds the customer and store locks. Resolve the complete set again under row locks.
    public Scope lock(long merchant, long store, long user, long root) {
        var args = new MapSqlParameterSource(Map.of("merchant", merchant, "store", store, "user", user, "root", root));
        var slots = db.queryForList("""
            SELECT slot_id,(rule_snapshot->>'studioRenewalSlot')::bigint AS renewal FROM booking_order
            WHERE merchant_id=:merchant AND store_id=:store AND user_id=:user AND id=:root AND
            """ + QuickTestMapper.UNCLEARED + " FOR UPDATE", args);
        if (slots.isEmpty()) throw new BusinessException(ErrorCode.NOT_FOUND);
        var slot = slots.getFirst();
        args.addValue("slot", slot.get("slot_id")).addValue("renewal", slot.get("renewal"));
        var orders = db.queryForList("""
            SELECT id FROM booking_order WHERE merchant_id=:merchant AND store_id=:store AND user_id=:user
              AND (id=:root OR (rule_snapshot->>'studioQuickParent'=CAST(:root AS text) AND slot_id=:renewal))
              AND benefit_type='TIME_FEE' ORDER BY id FOR UPDATE
            """, args, Long.class);
        if (!orders.contains(root)) throw new BusinessException(ErrorCode.STATE_CONFLICT);
        args.addValue("orders", orders);
        var visits = db.queryForList("""
            SELECT v.id FROM visit_session v WHERE v.merchant_id=:merchant AND v.store_id=:store AND v.user_id=:user
              AND EXISTS(SELECT 1 FROM visit_order vo WHERE vo.visit_id=v.id AND vo.order_id IN (:orders))
            ORDER BY v.id FOR UPDATE
            """, args, Long.class);
        args.addValue("visits", visits.isEmpty() ? java.util.Collections.singletonList(null) : visits);
        if (visits.isEmpty() && db.queryForObject("SELECT EXISTS(SELECT 1 FROM visit_order WHERE order_id IN (:orders))",
                args, Boolean.class)) throw new BusinessException(ErrorCode.STATE_CONFLICT);
        if (db.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM visit_session WHERE id IN (:visits) AND last_order_id NOT IN (:orders))
                OR EXISTS(SELECT 1 FROM visit_order WHERE visit_id IN (:visits) AND order_id NOT IN (:orders))
                OR EXISTS(SELECT 1 FROM visit_order WHERE order_id IN (:orders) AND visit_id NOT IN (:visits))
                OR EXISTS(SELECT 1 FROM payment_record WHERE (order_id IN (:orders) OR visit_id IN (:visits))
                    AND channel<>'MOCK')
                OR EXISTS(SELECT 1 FROM booking_order WHERE slot_id IN (:slot,:renewal) AND id NOT IN (:orders))
            """, args, Boolean.class)) throw new BusinessException(ErrorCode.STATE_CONFLICT);
        return new Scope(orders, args);
    }

    // The application has no DELETE privileges. Retain order and settlement history with explicit reversals.
    public void clear(Scope scope, long admin) {
        var args = scope.args().addValue("admin", admin);
        db.update("""
            UPDATE booking_order SET status='CANCELLED',capacity_held=false,cancel_stage='COMPLETED',
              cancelled_at=LOCALTIMESTAMP(3),cancel_reason='模拟门禁测试已清理',
              rule_snapshot=rule_snapshot||jsonb_build_object('studioClearedAt',LOCALTIMESTAMP(3),
                  'studioClearedBy',CAST(:admin AS text))
            WHERE id IN (:orders)
            """, args);
        db.update("""
            UPDATE store_slot SET reserved_count=0,status='CLOSED'
            WHERE merchant_id=:merchant AND store_id=:store AND id IN (:slot,:renewal)
            """, args);
        db.update("""
            UPDATE visit_order SET used_to=COALESCE(used_to,LOCALTIMESTAMP(3))
            WHERE visit_id IN (:visits) AND order_id IN (:orders)
            """, args);
        db.update("""
            UPDATE visit_session SET status='LEFT',exit_at=LOCALTIMESTAMP(3),exit_source='MERCHANT_REVIEW'
            WHERE id IN (:visits) AND status='IN_STORE'
            """, args);
        db.update("""
            UPDATE review_task SET status='RESOLVED',resolution='模拟门禁测试已清理',resolved_by=:admin,
                resolved_at=LOCALTIMESTAMP(3) WHERE merchant_id=:merchant AND store_id=:store AND user_id=:user
                AND visit_id IN (:visits) AND order_id IS NULL AND member_card_id IS NULL
                AND category='SUSPECTED_EXIT' AND business_key='VISIT_CHECK:'||visit_id AND status='OPEN'
            """, args);
        reverseMockCharges(args);
        revoke(args);
        restoreLights(args);
    }

    private void reverseMockCharges(MapSqlParameterSource args) {
        db.update("""
            INSERT INTO payment_record(merchant_id,user_id,payment_no,order_id,visit_id,refund_of_id,
                business_key,kind,channel,amount_cent,status,completed_at)
            SELECT p.merchant_id,p.user_id,gen_random_uuid()::text,p.order_id,p.visit_id,p.id,
                'STUDIO_CLEAR:'||p.id,'REFUND','MOCK',p.amount_cent-r.refunded,'SUCCEEDED',LOCALTIMESTAMP(3)
            FROM payment_record p CROSS JOIN LATERAL (
                SELECT COALESCE(SUM(amount_cent),0) refunded FROM payment_record
                WHERE refund_of_id=p.id AND status IN ('SUCCEEDED','PENDING')) r
            WHERE (p.order_id IN (:orders) OR p.visit_id IN (:visits)) AND p.channel='MOCK'
              AND p.kind='RECEIPT' AND p.status='SUCCEEDED' AND p.amount_cent>r.refunded
            """, args);
        db.update("""
            WITH cleared AS (
                UPDATE visit_settlement SET status='SETTLED',paid_cent=0,adjustment_cent=-overtime_amount_cent,
                  version=version+1,calculation_snapshot=jsonb_build_object('studioCleared',true,'baseUsageCent',0)
                WHERE visit_id IN (:visits) RETURNING *)
            INSERT INTO settlement_revision(merchant_id,store_id,user_id,settlement_id,version,total_due_cent,
                calculation_snapshot,reason,admin_id)
            SELECT merchant_id,store_id,user_id,id,version,0,calculation_snapshot,'模拟门禁测试已清理',:admin FROM cleared
            """, args);
    }

    private void revoke(MapSqlParameterSource args) {
        db.update("UPDATE simulator_pass SET state='REVOKED' WHERE order_id IN (:orders) AND state<>'REVOKED'", args);
        db.update("""
            UPDATE device_operation op SET status='SUPERSEDED' FROM device d
            WHERE d.id=op.device_id AND d.provider='MOCK' AND op.merchant_id=:merchant AND op.store_id=:store
              AND ((op.order_id IN (:orders) AND op.user_id=:user AND op.action='OPEN' AND entry_visit_guard IS NULL
                    AND op.status IN ('PENDING','RUNNING','UNKNOWN','SUCCEEDED'))
                OR (op.action IN ('LIGHT_ON','LIGHT_OFF') AND op.status='PENDING'
                    AND op.request_summary->>'source'='VISIT' AND op.request_summary->>'visitId' IN
                        (SELECT id::text FROM visit_session WHERE id IN (:visits))))
            """, args);
        // The simulator has no cancelled state. Acknowledge queued OPEN locally and keep the reason.
        // A leased delivery may already hold its row while waiting for the order lock in execute().
        db.update("""
            UPDATE simulator_delivery j SET state='SENT',body=j.body||'{"studioCleared":true}'::jsonb
            FROM device_operation op JOIN device d ON d.id=op.device_id AND d.provider='MOCK'
            WHERE j.kind='OPEN' AND j.state='WAITING' AND j.device_id=op.device_id AND j.reference_id=op.id
              AND op.action='OPEN' AND op.status='SUPERSEDED' AND op.merchant_id=:merchant
              AND op.store_id=:store AND op.user_id=:user AND op.order_id IN (:orders)
            """, args);
        // PIN pushes have no OPEN operation. Retire even leased pushes so finish() cannot retry
        // or flag them. Keep the original body intact for receive() to authenticate an in-flight copy.
        db.update("""
            UPDATE simulator_delivery j SET state='SENT'
            FROM simulator_pass p JOIN booking_order o ON o.id=p.order_id
              JOIN device d ON d.id=p.device_id AND d.store_id=o.store_id AND d.merchant_id=o.merchant_id
            WHERE o.id IN (:orders) AND o.merchant_id=:merchant AND o.store_id=:store AND o.user_id=:user
              AND d.provider='MOCK' AND o.rule_snapshot->>'studioGate'=d.id::text AND p.used_at IS NOT NULL
              AND j.device_id=d.id AND j.kind='PUSH' AND j.msg_type=10004 AND j.state IN ('WAITING','RUNNING')
              AND j.dedup_key='PIN:'||p.id AND j.body->>'monoEvent'='ENTRY' AND j.body->>'monoDevice'=d.id::text
              AND j.body->>'orderId'=o.id::text AND j.body->>'userId'=o.user_id::text
            """, args);
        // A QR credential may also authorize ordinary bookings. Never rotate their generation or shorten their windows.
        var credentials = db.queryForList("""
            UPDATE credential_window w SET basis_order_ids=w.basis_order_ids -
                ARRAY(SELECT id::text FROM booking_order WHERE id IN (:orders))
            WHERE w.merchant_id=:merchant AND w.store_id=:store AND w.user_id=:user
              AND EXISTS(SELECT 1 FROM booking_order o WHERE o.id IN (:orders)
                  AND w.basis_order_ids @> jsonb_build_array(o.id::text))
            RETURNING credential_id
            """, args, Long.class);
        if (!credentials.isEmpty()) {
            args.addValue("credentials", credentials);
            db.update("""
                UPDATE access_credential c SET observed_status='REVOKED'
                WHERE c.id IN (:credentials) AND c.observed_status='ACTIVE' AND c.generation=c.observed_generation
                  AND NOT EXISTS(SELECT 1 FROM credential_window w WHERE w.credential_id=c.id
                    AND w.generation=c.generation AND w.basis_order_ids<>'[]'::jsonb)
                """, args);
        }
    }

    // Restore only a light switched on by a test. A previous manual/ordinary ON, a live task
    // or another occupant takes precedence. Never advance the shared store generation.
    // As in DeviceEventMapper.applyMockLight, the mock scenario determines success regardless of online_status.
    private void restoreLights(MapSqlParameterSource args) {
        db.update("""
            INSERT INTO device_operation(merchant_id,store_id,device_id,operation_no,action,generation,
                business_key,request_summary,status,executed_at,received_at)
            SELECT s.merchant_id,s.id,d.id,gen_random_uuid()::text,'LIGHT_OFF',s.light_generation,
              CONCAT('STUDIO_CLEAR:',:root,':',d.id),
              jsonb_build_object('source','STUDIO_CLEAR','provider','MOCK','orderId',CAST(:root AS text)),
              'SUCCEEDED',clock_timestamp(),clock_timestamp()
            FROM store s JOIN device d ON d.store_id=s.id AND d.merchant_id=s.merchant_id
            CROSS JOIN LATERAL (
                SELECT op.action,op.generation,op.request_summary FROM device_operation op WHERE op.device_id=d.id
                  AND op.status='SUCCEEDED' AND op.action IN ('LIGHT_ON','LIGHT_OFF')
                ORDER BY op.executed_at DESC,op.id DESC LIMIT 1
            ) last
            WHERE s.id=:store AND s.merchant_id=:merchant AND s.light_mode='AUTO'
              AND d.device_type='LIGHT' AND d.provider='MOCK' AND d.status='ACTIVE'
              AND d.mock_scenario IN ('SUCCESS','DUPLICATE_EVENT')
              AND NOT EXISTS(SELECT 1 FROM visit_session v WHERE v.store_id=s.id
                  AND (v.status='IN_STORE' OR v.review_required))
              AND NOT EXISTS(SELECT 1 FROM device_operation op WHERE op.device_id=d.id
                  AND op.action IN ('LIGHT_ON','LIGHT_OFF') AND op.status IN ('PENDING','RUNNING','UNKNOWN'))
              AND last.action='LIGHT_ON' AND last.generation=s.light_generation
              AND last.request_summary->>'source'='VISIT'
              AND EXISTS(SELECT 1 FROM visit_session owner JOIN visit_order vo ON vo.visit_id=owner.id
                  JOIN booking_order o ON o.id=vo.order_id
                  WHERE owner.store_id=s.id AND owner.id::text=last.request_summary->>'visitId'
                    AND o.rule_snapshot->>'studioClearedAt' IS NOT NULL
                    AND (owner.id IN (:visits) OR EXISTS(SELECT 1 FROM visit_session v WHERE v.id IN (:visits)
                        AND owner.created_at<=v.exit_at AND v.created_at<=owner.exit_at)))
              AND (SELECT op.action FROM device_operation op WHERE op.device_id=d.id
                  AND op.status='SUCCEEDED' AND op.action IN ('LIGHT_ON','LIGHT_OFF')
                  AND op.business_key<>CONCAT('STUDIO_VISIT:',op.request_summary->>'visitId',':',d.id,':LIGHT_ON')
                  ORDER BY op.executed_at DESC,op.id DESC LIMIT 1) IS DISTINCT FROM 'LIGHT_ON'
            """, args);
    }
}
