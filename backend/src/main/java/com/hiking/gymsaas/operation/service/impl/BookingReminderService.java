package com.hiking.gymsaas.operation.service.impl;

import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.config.SchemaBootstrap;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("!bootstrap")
@RequiredArgsConstructor
public class BookingReminderService {
    private final JdbcTemplate db;
    private final SchemaBootstrap schema;
    private final WechatReminderClient client;
    private final AtomicBoolean running=new AtomicBoolean();

    public record Options(Map<String,String> templates,List<String> subscribed) {}
    public record Setup(String customerId, Map<String,String> templates) {}

    // 用户点击确认预约时要同步调起微信授权，此时订单可能尚未创建。
    public Setup setup(long user) {
        var ids=new LinkedHashMap<String,String>();
        if (client.enabled() && Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM customer_user WHERE id=? AND wx_app_id=? AND status='ACTIVE')
                """,Boolean.class,user,client.appId))) {
            for (var kind : List.of("ENTRY","END")) {
                String id=client.templateId(kind);
                if (id!=null) ids.put(kind,id);
            }
        }
        return new Setup(Long.toString(user),ids);
    }

    @Transactional
    public Options options(long user, long order, List<String> accepted) {
        if (!client.enabled()) return new Options(Map.of(),List.of());
        var available=db.query("""
            SELECT o.status,o.start_at>LOCALTIMESTAMP(3)+interval '30 minutes' AS upcoming,
                o.end_at>LOCALTIMESTAMP(3) AS active,o.review_required
            FROM booking_order o JOIN customer_user u ON u.id=o.user_id
            WHERE o.id=? AND o.user_id=? AND u.wx_app_id=? AND u.status='ACTIVE'
            FOR UPDATE OF o
            """,(rs,i)->{
                Map<String,String> ids=new LinkedHashMap<>();
                if (!rs.getBoolean("active") || rs.getBoolean("review_required")) return ids;
                String status=rs.getString("status");
                if (status.equals("RESERVED") && rs.getBoolean("upcoming") && client.templateId("ENTRY")!=null)
                    ids.put("ENTRY",client.templateId("ENTRY"));
                if ((status.equals("RESERVED") || status.equals("IN_USE")) && client.templateId("END")!=null)
                    ids.put("END",client.templateId("END"));
                return ids;
            },order,user,client.appId);
        if (available.isEmpty()) throw new BusinessException(ErrorCode.NOT_FOUND);
        var ids=available.getFirst();
        for (var entry:ids.entrySet()) {
            if (!accepted.contains(entry.getValue())) continue;
            db.update("""
                INSERT INTO booking_reminder(order_id,kind,template_id) VALUES(?,?,?)
                ON CONFLICT(order_id,kind) DO UPDATE SET template_id=EXCLUDED.template_id,
                    state='PENDING',created_at=LOCALTIMESTAMP(3),attempted_at=NULL,visit_id=NULL,event_at=NULL,error_code=NULL
                WHERE booking_reminder.state='FAILED' OR
                   (booking_reminder.state='PENDING' AND booking_reminder.template_id<>EXCLUDED.template_id)
                """,order,entry.getKey(),entry.getValue());
        }
        var subscribed=db.query("""
            SELECT kind,template_id,state FROM booking_reminder WHERE order_id=? AND state<>'FAILED'
            """,rs->{
                List<String> saved=new ArrayList<>();
                while (rs.next()) {
                    String id=ids.get(rs.getString("kind"));
                    if (id==null) continue;
                    if ("UNKNOWN".equals(rs.getString("state"))) ids.remove(rs.getString("kind"));
                    else if (id.equals(rs.getString("template_id")) || !"PENDING".equals(rs.getString("state"))) saved.add(id);
                }
                return saved;
            },order);
        return new Options(ids,subscribed);
    }

    @Scheduled(fixedDelay=30000,initialDelay=15000)
    public void scan() {
        if (!client.enabled() || !schema.isReady() || !running.compareAndSet(false,true)) return;
        // 网络等待不能阻塞共用调度线程上的门禁事件和离场检查。
        Thread.startVirtualThread(()->{
            try { dispatch(); }
            finally { running.set(false); }
        });
    }

    // 按实际在场时间窗判断续时。连续预约只为同一次到店、同一结束时刻发送一次。
    private static final String CLAIM="""
        WITH candidate AS (
          SELECT r.order_id,r.kind,u.openid,s.name,
            CASE WHEN r.kind='END' THEN v.id END AS visit_id,
            CASE WHEN r.kind='END' THEN v.authorized_end_at ELSE o.start_at END AS event_at
          FROM booking_reminder r JOIN booking_order o ON o.id=r.order_id
          JOIN customer_user u ON u.id=o.user_id JOIN store s ON s.id=o.store_id
          LEFT JOIN visit_session v ON v.user_id=o.user_id AND v.store_id=o.store_id
             AND v.status='IN_STORE' AND v.entry_at<o.end_at AND v.authorized_end_at>=o.end_at
          WHERE r.state='PENDING' AND (r.attempted_at IS NULL OR r.attempted_at<LOCALTIMESTAMP(3)-interval '1 minute')
            AND u.wx_app_id=? AND u.status='ACTIVE' AND NOT o.review_required
            AND ((r.kind='ENTRY' AND r.template_id=? AND o.status='RESERVED' AND v.id IS NULL
                     AND o.start_at>LOCALTIMESTAMP(3) AND o.start_at<=LOCALTIMESTAMP(3)+interval '30 minutes')
              OR (r.kind='END' AND r.template_id=? AND o.status IN ('RESERVED','IN_USE')
                     AND NOT v.review_required AND v.authorized_end_at>LOCALTIMESTAMP(3)
                     AND v.authorized_end_at<=LOCALTIMESTAMP(3)+interval '10 minutes'
                     AND NOT EXISTS (SELECT 1 FROM booking_reminder sent
                         WHERE sent.visit_id=v.id AND sent.event_at=v.authorized_end_at
                           AND sent.order_id<>r.order_id)))
          ORDER BY event_at,r.order_id LIMIT 1 FOR UPDATE OF r SKIP LOCKED
        )
        UPDATE booking_reminder r SET state='SENDING',attempted_at=LOCALTIMESTAMP(3),
          visit_id=c.visit_id,event_at=c.event_at FROM candidate c
        WHERE r.order_id=c.order_id AND r.kind=c.kind
        RETURNING r.order_id,r.kind,c.openid,c.name,c.event_at,COALESCE(c.visit_id,c.order_id) AS target
        """;

    void dispatch() {
        record Delivery(long order,String kind,String openid,String store,LocalDateTime time,long target) {}
        for (int i=0;i<100;i++) {
            var jobs=db.query(CLAIM,(rs,n)->new Delivery(rs.getLong(1),rs.getString(2),rs.getString(3),
                    rs.getString(4),rs.getObject(5,LocalDateTime.class),rs.getLong(6)),
                    client.appId,client.templateId("ENTRY"),client.templateId("END"));
            if (jobs.isEmpty()) return;
            var job=jobs.getFirst();
            var outcome=client.send(job.kind,job.openid,job.store,job.time,job.target);
            boolean retry=outcome.result()==WechatReminderClient.Result.RETRY;
            db.update("""
                UPDATE booking_reminder SET state=?,error_code=? WHERE order_id=? AND kind=? AND state='SENDING'
                """,retry?"PENDING":outcome.result().name(),outcome.code(),job.order,job.kind);
            if (retry) return;
        }
    }
}
