package com.hiking.gymsaas.booking.service.impl;

import com.hiking.gymsaas.config.SchemaBootstrap;
import com.hiking.gymsaas.booking.mapper.BookingMapper;
import com.hiking.gymsaas.booking.mapper.BookingOrderMapper;
import com.hiking.gymsaas.customer.mapper.MerchantCustomerMapper;
import com.hiking.gymsaas.customer.service.CustomerRules;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@Profile("!bootstrap")
@RequiredArgsConstructor
public class AttendanceJob {
    private final SchemaBootstrap schema;
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final BookingMapper booking;
    private final BookingOrderMapper orders;
    private final PaidCancellation cancellation;
    private final MerchantCustomerMapper relations;
    private final com.hiking.gymsaas.visit.service.VisitService visits;

    // Adjacent paid slots may already be covered by an ongoing visit before visit_order is finalized.
    private static final String UNUSED="""
        AND NOT EXISTS(SELECT 1 FROM visit_order vo WHERE vo.order_id=o.id AND vo.voided_at IS NULL)
        AND NOT EXISTS(SELECT 1 FROM visit_session v WHERE v.store_id=o.store_id AND v.user_id=o.user_id
            AND v.entry_at<o.end_at AND COALESCE(v.exit_at,v.authorized_end_at)>o.start_at)
        """;

    @Scheduled(fixedDelayString="${booking.attendance.interval-ms:60000}",initialDelayString="${booking.attendance.delay-ms:60000}")
    public void run() {
        if (!schema.isReady()) return;
        List<Long> candidates=db.queryForList("""
            SELECT o.id FROM booking_order o WHERE o.status IN ('RESERVED','NO_SHOW_PENDING')
              AND o.end_at<=LOCALTIMESTAMP(3) AND NOT o.review_required
              AND (o.no_show_check_at IS NULL OR o.no_show_check_at<=LOCALTIMESTAMP(3))
            """+UNUSED+" ORDER BY o.end_at,o.id LIMIT 100",Long.class);
        for (var id:candidates) tx.executeWithoutResult(t->check(id));
        reviews();
        // A sensor has no identity. Only an unambiguous, continuously observed session may leave automatically.
        var waiting=db.queryForList("""
            SELECT v.id FROM visit_session v JOIN review_task t ON t.visit_id=v.id
              JOIN store s ON s.id=v.store_id
            WHERE v.status='IN_STORE' AND NOT v.review_required AND t.category='SUSPECTED_EXIT'
              AND t.business_key='VISIT_CHECK:'||v.id AND t.status='OPEN'
              AND s.message_health='HEALTHY' AND s.last_message_observed_at>=LOCALTIMESTAMP(3)-INTERVAL '7 seconds'
              AND s.last_human_alarm_at<=s.last_message_observed_at-make_interval(mins => s.inactivity_minutes)
            ORDER BY v.id
            """,Long.class);
        for (long visit:waiting) tx.executeWithoutResult(t->visits.inferDeparture(visit));
    }

    private void check(long id) {
        var probe=orders.selectById(id);
        if (probe==null) return;
        long user=probe.getUserId(), merchant=probe.getMerchantId();
        booking.lockCustomerUser(user);
        var customer=booking.lockMerchantCustomer(merchant,user);
        var order=orders.lockOrderById(id);
        var now=booking.lockedNow();
        if (order==null || order.getEndAt().isAfter(now) || Boolean.TRUE.equals(order.getReviewRequired())
                || !List.of("RESERVED","NO_SHOW_PENDING").contains(order.getStatus())
                || db.queryForObject("SELECT COUNT(*) FROM booking_order o WHERE o.id=? "+UNUSED,Integer.class,id)==0) return;
        if ("RESERVED".equals(order.getStatus())) {
            db.update("UPDATE booking_order SET status='NO_SHOW_PENDING',no_show_check_at=end_at+INTERVAL '5 minutes' WHERE id=?",id);
        }
        if (order.getEndAt().plusMinutes(5).isAfter(now)) return;
        // An unobserved gate, offline period, ambiguous receipt or disputed visit requires a human decision.
        boolean conflict=Boolean.TRUE.equals(db.queryForObject("""
            SELECT NOT EXISTS(SELECT 1 FROM device d WHERE d.store_id=o.store_id AND d.direction='ENTRY'
                  AND d.status='ACTIVE' AND d.provider='MOCK' AND d.online_status='ONLINE' AND d.created_at<=o.end_at)
              OR EXISTS(SELECT 1 FROM device_operation p WHERE p.order_id=o.id AND p.action='OPEN' AND p.status<>'SUPERSEDED')
              OR EXISTS(SELECT 1 FROM device_event e WHERE e.store_id=o.store_id
                AND e.occurred_at BETWEEN mono_entry_start(o.start_at,o.rule_snapshot) AND o.end_at+INTERVAL '5 minutes'
                AND (e.event_type='OFFLINE' OR (e.event_type IN ('ENTRY','OPEN_RESULT') AND
                  (e.matched_order_id=o.id OR e.processing_status<>'PROCESSED'))))
              OR EXISTS(SELECT 1 FROM review_task r WHERE r.order_id=o.id AND r.status<>'RESOLVED')
              OR EXISTS(SELECT 1 FROM simulator_delivery j JOIN device d ON d.id=j.device_id
                WHERE d.store_id=o.store_id AND j.state<>'SENT' AND j.body->>'monoEvent' IN ('ENTRY','OPEN_RESULT'))
              OR EXISTS(SELECT 1 FROM simulator_pass p WHERE p.order_id=o.id AND p.state<>'REVOKED')
            FROM booking_order o WHERE o.id=?
            """,Boolean.class,id));
        if (conflict) {
            db.update("UPDATE booking_order SET review_required=true WHERE id=?",id);
            db.update("""
                INSERT INTO review_task(merchant_id,store_id,user_id,order_id,category,business_key,evidence)
                SELECT merchant_id,store_id,user_id,id,'MISSING_ENTRY','NO_SHOW_CHECK:'||id,
                  jsonb_build_object('note','入场证据不完整，暂未扣分','observedAt',LOCALTIMESTAMP(3))
                FROM booking_order WHERE id=? ON CONFLICT DO NOTHING
                """,id);
            return;
        }
        db.update("UPDATE booking_order SET status='NO_SHOW',capacity_held=false WHERE id=?",id);
        if (Boolean.TRUE.equals(order.getCapacityHeld())) booking.releaseCapacity(order.getSlotId(),merchant,order.getStoreId());
        cancellation.refreshTargets(order,"VISIT_FINISH");
        int penalty = order.getRuleSnapshot()==null ? 10 : order.getRuleSnapshot().path("noShowPenalty").asInt(10);
        int created=db.update("""
            INSERT INTO credit_event(merchant_id,user_id,order_id,business_key,score_delta,reason,occurred_at)
            VALUES(?,?,?,?,?,'预约结束五分钟后仍无入场记录',LOCALTIMESTAMP(3)) ON CONFLICT DO NOTHING
            """,merchant,user,id,"NO_SHOW:"+id,-penalty);
        if (created==1) {
            relations.addCredit(merchant,user,-penalty);
            long recent=relations.effectiveNoShowPenalties(merchant,user,now.minusDays(30));
            var until=CustomerRules.restrictionAfterReversal(recent,now,customer.bookingRestrictedUntil(),CustomerRules.noShowLimit(order));
            if (until!=null) relations.applyRestriction(merchant,user,until);
        }
    }

    private void reviews() {
        db.update("""
            INSERT INTO review_task(merchant_id,store_id,user_id,visit_id,category,business_key,evidence)
            SELECT v.merchant_id,v.store_id,v.user_id,v.id,'SUSPECTED_EXIT','VISIT_CHECK:'||v.id,
                jsonb_build_object('source',CASE WHEN quiet THEN 'CAMERA' ELSE 'OVERTIME' END,
                    'observedAt',s.last_message_observed_at,'lastActivity',s.last_human_alarm_at,
                    'note',CASE WHEN quiet THEN '持续未检测到活动，请核对录像' ELSE '超时未离场，请联系顾客' END)
            FROM visit_session v JOIN store s ON s.id=v.store_id
            LEFT JOIN booking_order o ON o.id=v.last_order_id
            CROSS JOIN LATERAL (SELECT s.message_health='HEALTHY'
                AND s.last_message_observed_at>=LOCALTIMESTAMP(3)-INTERVAL '10 seconds'
                AND s.last_human_alarm_at>=v.entry_at
                AND s.last_human_alarm_at<=s.last_message_observed_at-make_interval(mins => s.inactivity_minutes)
                AND s.observation_since<=s.last_message_observed_at-make_interval(mins => s.inactivity_minutes)
                AND EXISTS(SELECT 1 FROM device d WHERE d.store_id=v.store_id AND d.device_type='CAMERA'
                    AND d.status='ACTIVE' AND d.online_status='ONLINE') AS quiet) state
            WHERE v.status='IN_STORE' AND (quiet OR mono_exit_deadline(v.authorized_end_at,o.rule_snapshot)<LOCALTIMESTAMP(3)-INTERVAL '30 minutes')
            ON CONFLICT DO NOTHING
            """);
    }
}
