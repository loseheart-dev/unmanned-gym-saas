package com.hiking.gymsaas.device.mapper;

import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.device.model.vo.QuickTestViews.Member;
import com.hiking.gymsaas.device.model.vo.QuickTestViews.Test;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!bootstrap")
@RequiredArgsConstructor
public class QuickTestMapper {
    private final JdbcTemplate db;

    public boolean storeExists(long merchant, long store) {
        return db.queryForObject("SELECT EXISTS(SELECT 1 FROM store WHERE merchant_id=? AND id=?)",
                Boolean.class, merchant, store);
    }

    private static final String NAME = "COALESCE(NULLIF(trim(u.nickname),''),'会员 '||u.id)";
    private static final String MEMBERS = "SELECT u.id," + NAME + """
         FROM customer_user u JOIN merchant_customer mc ON mc.user_id=u.id
         WHERE mc.merchant_id=? AND u.status='ACTIVE' AND NOT mc.blocked
           AND (u.wx_app_id=? OR (? AND u.wx_app_id='dev:fixture'))
           AND (NOT ? OR EXISTS(SELECT 1 FROM booking_order o WHERE o.merchant_id=mc.merchant_id
                AND o.store_id=? AND o.user_id=u.id))
        """;

    public List<Member> members(long merchant, long store, boolean limited, String app, boolean fixtures, Long lockUser) {
        var sql = MEMBERS + (lockUser == null ? " ORDER BY u.id" : " AND u.id=? FOR UPDATE OF u,mc");
        Object[] args = lockUser == null ? new Object[]{merchant, app, fixtures, limited, store}
                : new Object[]{merchant, app, fixtures, limited, store, lockUser};
        return db.query(sql, (rs, i) -> new Member(rs.getString(1), rs.getString(2)), args);
    }

    public boolean eligibleGate(long merchant, long store, long gate) {
        return !db.queryForList("""
            SELECT id FROM device d WHERE merchant_id=? AND store_id=? AND id=? AND provider='MOCK'
              AND NOT EXISTS (SELECT 1 FROM device other WHERE other.store_id=d.store_id
                  AND other.status='ACTIVE' AND other.provider<>'MOCK')
              AND direction='ENTRY' AND status='ACTIVE' AND online_status='ONLINE' AND mock_scenario='SUCCESS'
              AND device_type IN ('ACCESS','LOCK') AND length(trim(scan_code))>0 AND capabilities @> '{"remoteOpen":true}'
            FOR SHARE
            """, Long.class, merchant, store, gate).isEmpty();
    }

    // Global conflicts are only a yes/no decision. A store-limited admin must not miss visits at another store.
    public boolean busy(long user, LocalDateTime start, LocalDateTime end) {
        return db.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM visit_session WHERE user_id=? AND status='IN_STORE')
                OR EXISTS(SELECT 1 FROM device_operation WHERE user_id=? AND action='OPEN' AND entry_visit_guard IS NULL
                    AND (status IN ('PENDING','RUNNING','UNKNOWN') OR (status='SUCCEEDED'
                        AND executed_at>LOCALTIMESTAMP(3)-INTERVAL '5 minutes')))
                OR EXISTS(SELECT 1 FROM booking_order WHERE user_id=? AND end_at>=? AND start_at<=?
                    AND status IN ('PENDING_PAYMENT','RESERVED','IN_USE','CANCEL_PENDING'))
            """, Boolean.class, user, user, user, start, end);
    }

    public record Timing(int slotMinutes, int entryGrace, int exitGrace) {}

    public Timing timing(long merchant, long store) {
        return db.queryForObject("""
            SELECT slot_minutes,entry_grace_minutes,exit_grace_minutes FROM store
            WHERE merchant_id=? AND id=?
            """, (rs, row) -> new Timing(rs.getInt(1), rs.getInt(2), rs.getInt(3)), merchant, store);
    }

    public long insertSlot(long merchant, long store, LocalDateTime start, int duration, boolean renewal) {
        var rows = db.queryForList("""
            INSERT INTO store_slot(merchant_id,store_id,start_at,end_at,capacity,price_cent,status)
            SELECT merchant_id,id,?,?,1,slot_price_cent,? FROM store WHERE merchant_id=? AND id=?
            ON CONFLICT (store_id,start_at,end_at) DO NOTHING RETURNING id
            """, Long.class, start, start.plusMinutes(duration), renewal ? "CLOSED" : "OPEN", merchant, store);
        if (rows.isEmpty()) throw new BusinessException(ErrorCode.SLOT_UNAVAILABLE);
        return rows.getFirst();
    }

    static final String ROOT = "rule_snapshot->>'studioQuickTest' IN ('ENTRY','ENDING','OVERTIME')";

    static final String UNCLEARED = ROOT + " AND rule_snapshot->>'studioClearedAt' IS NULL";

    public List<Test> tests(long merchant, long store) {
        return db.query("SELECT o.id,u.id," + NAME + """
            ,o.rule_snapshot->>'studioQuickTest',o.start_at,o.end_at,latest.status,
             COALESCE(latest.authorized_end_at,o.end_at),
             COALESCE(latest.grace,(o.rule_snapshot->>'exitGraceMinutes')::int,0)
            FROM booking_order o JOIN customer_user u ON u.id=o.user_id
            LEFT JOIN LATERAL (
                SELECT v.status,v.authorized_end_at,(last_order.rule_snapshot->>'exitGraceMinutes')::int grace
                FROM visit_session v JOIN booking_order last_order ON last_order.id=v.last_order_id
                JOIN visit_order vo ON vo.visit_id=v.id AND vo.voided_at IS NULL
                JOIN booking_order used ON used.id=vo.order_id
                WHERE v.merchant_id=o.merchant_id AND v.store_id=o.store_id AND v.user_id=o.user_id
                  AND (used.id=o.id OR (used.rule_snapshot->>'studioQuickParent'=o.id::text
                      AND used.slot_id::text=o.rule_snapshot->>'studioRenewalSlot'))
                ORDER BY (v.status='IN_STORE') DESC,v.entry_at DESC,v.id DESC LIMIT 1
            ) latest ON true
            WHERE o.merchant_id=? AND o.store_id=? AND
            """ + UNCLEARED + " ORDER BY o.id DESC", (rs, i) -> new Test(rs.getString(1), rs.getString(2),
                rs.getString(3), rs.getString(4), rs.getObject(5, LocalDateTime.class).atOffset(ZoneOffset.UTC),
                rs.getObject(6, LocalDateTime.class).atOffset(ZoneOffset.UTC), rs.getString(7),
                rs.getObject(8, LocalDateTime.class).atOffset(ZoneOffset.UTC), rs.getInt(9)), merchant, store);
    }

    public record PrivateSlot(long root, long slot, Long renewal, long user, long gate, boolean active) {}

    public List<PrivateSlot> privateSlots(long store) {
        return db.query("""
            SELECT o.id,o.slot_id,(o.rule_snapshot->>'studioRenewalSlot')::bigint,o.user_id,
                   (o.rule_snapshot->>'studioGate')::bigint,
                   o.rule_snapshot->>'studioClearedAt' IS NULL AND EXISTS(
                       SELECT 1 FROM visit_session v JOIN visit_order vo ON vo.visit_id=v.id
                       WHERE vo.order_id=o.id AND v.status='IN_STORE' AND v.last_order_id=o.id)
            FROM booking_order o WHERE o.store_id=? AND o.end_at>LOCALTIMESTAMP(3) AND
            """ + ROOT, (rs, i) -> new PrivateSlot(rs.getLong(1), rs.getLong(2), rs.getObject(3, Long.class),
                rs.getLong(4), rs.getLong(5), rs.getBoolean(6)), store);
    }

    public void seal(long slot, long order) {
        // A test must never produce a no-show penalty or become bookable when cancelled.
        db.update("UPDATE store_slot SET status='CLOSED' WHERE id=?", slot);
        db.update("UPDATE booking_order SET no_show_check_at='infinity' WHERE id=?", order);
    }

    public void openRenewal(long slot) {
        if (db.update("UPDATE store_slot SET status='OPEN' WHERE id=? AND reserved_count=0", slot) != 1)
            throw new BusinessException(ErrorCode.SLOT_UNAVAILABLE);
    }
}
