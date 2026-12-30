package com.hiking.gymsaas.device.service.impl;

import com.hiking.gymsaas.config.SchemaBootstrap;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.security.AuthRateLimiter;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.device.mapper.AccessMapper;
import com.hiking.gymsaas.device.model.entity.Device;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Local classroom simulator. Body fields prefixed with mono are correlation data, not vendor fields. */
@Service
@Profile("(mock-demo | local) & !prod & !production & !real & !bootstrap")
@ConditionalOnProperty(name="app.studio.protocol",havingValue="true")
@RequiredArgsConstructor
public class StudioGateway {
    private final SchemaBootstrap schema;
    private final com.hiking.gymsaas.common.security.DevAccess dev;
    private final com.hiking.gymsaas.operation.service.AuditService audit;
    private final StudioProtocol protocol;
    private final AccessMapper access;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final AuthRateLimiter limiter;
    private final DevEventServiceImpl events;
    private String pinKey;

    @Value("${app.studio.pin-key:}")
    void configurePinKey(String value) {
        if (value.isBlank() || value.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("APP_STUDIO_PIN_KEY must contain at least 32 bytes");
        }
        pinKey = value;
    }
    private static final String OPEN="smartlock/remote/door";
    private static final String ADD="smartlock/tmppwd/add";
    private static final String DELETE="smartlock/tmppwd/delete";
    private static final DateTimeFormatter TIME=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public void open(long device,long operation) {
        db.update("""
            INSERT INTO simulator_delivery(device_id,kind,reference_id,dedup_key)
            VALUES(?,'OPEN',?,?) ON CONFLICT DO NOTHING
            """,device,operation,"OPEN:"+operation);
    }

    public void grant(long device,long order) {
        db.update("""
            INSERT INTO simulator_pass(device_id,order_id)
            SELECT d.id,o.id FROM device d JOIN booking_order o ON o.store_id=d.store_id
            WHERE d.id=? AND o.id=? AND d.device_type='LOCK' AND d.provider='MOCK'
            ON CONFLICT DO NOTHING
            """,device,order);
    }

    public void activity(long camera) {
        push(camera,"HUMAN_ALARM","CAM:"+Instant.now().getEpochSecond()/10,10005,Map.of());
    }

    private void push(long device,String event,String key,int type,Map<String,?> data) {
        var body=json.valueToTree(data);
        db.update("""
            INSERT INTO simulator_delivery(device_id,kind,dedup_key,msg_type,body)
            SELECT id,'PUSH',?,?,?::jsonb || jsonb_build_object('deviceSerial',provider_device_id,
                    'monoDevice',id,'monoEvent',?::text,'monoKey',?::text,'monoAt',LOCALTIMESTAMP(3))
            FROM device WHERE id=? AND provider='MOCK'
            ON CONFLICT DO NOTHING
            """,key,type,body.toString(),event,key,device);
    }

    // Release a slot when the order ends, is cancelled, or the single use is consumed.
    void revokeOrder(Long order) {
        db.update("""
            WITH expired AS (
              UPDATE simulator_pass p SET state='REMOVING' FROM booking_order o
              WHERE o.id=p.order_id AND (?::bigint IS NULL OR o.id=?) AND p.state IN ('QUEUED','ISSUED','ACTIVE')
                AND (p.used_at IS NOT NULL OR o.status<>'RESERVED' OR o.end_at<=LOCALTIMESTAMP(3))
              RETURNING p.id,p.device_id)
            INSERT INTO simulator_delivery(device_id,kind,reference_id,dedup_key)
            SELECT device_id,'REVOKE',id,'REVOKE:'||id FROM expired ON CONFLICT DO NOTHING
            """, order, order);
    }

    private void reconcile() {
        revokeOrder(null);
        db.update("""
            INSERT INTO simulator_delivery(device_id,kind,reference_id,dedup_key)
            SELECT p.device_id,'GRANT',p.id,'GRANT:'||p.id FROM simulator_pass p
            JOIN booking_order o ON o.id=p.order_id JOIN device d ON d.id=p.device_id
            WHERE p.state='QUEUED' AND o.status='RESERVED' AND o.start_at<=LOCALTIMESTAMP(3)+INTERVAL '30 minutes'
              AND o.end_at>LOCALTIMESTAMP(3) AND d.online_status='ONLINE' AND d.status='ACTIVE'
            ORDER BY o.start_at,p.id ON CONFLICT DO NOTHING
            """);
    }

    private record Delivery(long id,long device,String kind,long ref,int type,String body,int attempt) {}

    // A lease is acquired in a short, committed statement. Never hold a row lock over HTTP.
    @Scheduled(fixedDelayString="${app.studio.dispatch-ms:400}",initialDelayString="${app.studio.initial-ms:1200}")
    public void dispatch() {
        if (!schema.isReady() || !protocol.ready()) return;
        reconcile();
        autoRecover();
        for (int i=0;i<24;i++) {
            var jobs=db.query("""
                WITH next AS (SELECT id FROM simulator_delivery WHERE state IN ('WAITING','RUNNING')
                  AND due_at<=clock_timestamp() ORDER BY due_at,id LIMIT 1 FOR UPDATE SKIP LOCKED)
                UPDATE simulator_delivery j SET state='RUNNING',due_at=clock_timestamp()+INTERVAL '120 seconds',
                  attempts=attempts+1 FROM next WHERE j.id=next.id
                RETURNING j.id,j.device_id,j.kind,j.reference_id,j.msg_type,j.body,j.attempts
                """,(r,n)->new Delivery(r.getLong(1),r.getLong(2),r.getString(3),r.getLong(4),r.getInt(5),r.getString(6),r.getInt(7)));
            if (jobs.isEmpty()) break;
            var job=jobs.getFirst();
            var log=org.slf4j.LoggerFactory.getLogger(getClass());
            String phase="connect";
            long start=System.currentTimeMillis();
            try {
                protocol.connect();
                phase="deliver";
                deliver(job);
                finish(job,"SENT");
            } catch (Exception ex) {
                long elapsed=System.currentTimeMillis()-start;
                log.warn("模拟设备任务 {} 第 {} 次未送达 [{}] 耗时 {}ms 关联 {}:{} 原因 {}",
                        job.id,job.attempt,phase,elapsed,job.kind,job.ref,ex.getClass().getSimpleName());
                tx.executeWithoutResult(t->finish(job,job.attempt>=3?"FAILED":"WAITING"));
                if (ex instanceof InterruptedException) { Thread.currentThread().interrupt(); return; }
                break;
            }
        }
    }

    // Filter before limiting so revoked history cannot starve current passes.
    // Claim and reset in one statement. A GRANT or receipt can only advance its own generation.
    private void autoRecover() {
        db.update("""
            WITH retry AS (
              SELECT j.id
            """ + PASS_CONTEXT + """
              JOIN simulator_delivery j ON j.device_id=p.device_id AND (
                (j.kind='GRANT' AND j.reference_id=p.id AND p.state='QUEUED'
                  AND j.dedup_key='GRANT:'||p.id)
                OR (j.kind='PUSH' AND p.state='ISSUED' AND j.msg_type=10007
                  AND j.dedup_key='SYNC:'||p.id AND j.body->>'monoEvent'='PASS_ISSUED'
                  AND j.body->>'monoPass'=p.id::text AND j.body->>'monoDevice'=p.device_id::text
                  AND j.body->>'result'='SUCCEEDED'))
              WHERE j.state='FAILED' AND j.due_at<=clock_timestamp()-INTERVAL '60 seconds'
                AND NOT EXISTS(SELECT 1 FROM simulator_pass child WHERE child.replaces_id=p.id)
                AND NOT EXISTS(SELECT 1 FROM simulator_delivery r WHERE r.kind='REVOKE'
                         AND r.device_id=p.device_id AND r.reference_id=p.id)
                AND
            """ + ELIGIBLE + """
              ORDER BY j.due_at,j.id LIMIT 8 FOR UPDATE OF j SKIP LOCKED
            )
            UPDATE simulator_delivery x SET state='WAITING',attempts=0,due_at=clock_timestamp()
            FROM retry WHERE x.id=retry.id AND x.state='FAILED'
            """);
    }

    private void finish(Delivery job,String state) {
        // A lease can outlive cleanup. A transport error must not resurrect the cancelled OPEN.
        if (!"SENT".equals(state) && ("OPEN".equals(job.kind) || "PUSH".equals(job.kind) && job.type==10004)) {
            var ids=db.queryForList("""
                SELECT CASE WHEN kind='OPEN' THEN reference_id ELSE (body->>'operationId')::bigint END
                FROM simulator_delivery WHERE id=? AND (kind='OPEN' OR body->>'monoEvent'='OPEN_RESULT')
                """,Long.class,job.id);
            if (!ids.isEmpty()) {
                var op=access.operation(ids.getFirst());
                if (op!=null && op.getDeviceId()==job.device && "OPEN".equals(op.getAction())
                        && access.clearedStudioOrder(op.getOrderId(),op.getUserId(),job.device)) state="SENT";
            }
        }
        int changed=db.update("""
            UPDATE simulator_delivery SET state=?,due_at=clock_timestamp()+INTERVAL '2 seconds'
            WHERE id=? AND state='RUNNING' AND attempts=?
            """,state,job.id,job.attempt);
        if (changed==0 || !"FAILED".equals(state)) return;
        db.update("""
            INSERT INTO review_task(merchant_id,store_id,category,business_key,evidence)
            SELECT merchant_id,store_id,'OTHER',?,jsonb_build_object('deviceId',id,'deliveryId',?::bigint,
              'reason','模拟设备消息未送达') FROM device WHERE id=? ON CONFLICT DO NOTHING
            ""","DELIVERY:"+job.id,job.id,job.device);
        db.update("""
            UPDATE device_operation SET status='UNKNOWN',error_code='OPERATION_UNCERTAIN',received_at=LOCALTIMESTAMP(3)
            WHERE device_id=? AND action='OPEN' AND status='PENDING' AND id=(
              SELECT CASE WHEN kind='OPEN' THEN reference_id ELSE (body->>'operationId')::bigint END
              FROM simulator_delivery WHERE id=?)
            """,job.device,job.id);
    }

    private void deliver(Delivery job) throws Exception {
        if ("PUSH".equals(job.kind)) {
            protocol.push(job.type,json.readTree(job.body));
            return;
        }
        var device=access.device(job.device);
        String serial=device.getProviderDeviceId();
        if ("OPEN".equals(job.kind)) {
            protocol.call(OPEN,Map.of("deviceSerial",serial,"cmd","open"),job.id);
        } else if ("REVOKE".equals(job.kind)) {
            protocol.call(DELETE,Map.of("deviceSerial",serial,"tmpPwdIndex",Long.toString(job.ref)),job.id);
        } else {
            var pass=pass(job.ref,job.device);
            if (!"QUEUED".equals(pass.state)) return;
            var result=protocol.call(ADD,pass.form(serial,pin(pass.id)),job.id);
            if (result.path("waiting").asBoolean()) {
                // Pool full or temporarily offline. This is not a failed callback.
                db.update("""
                    UPDATE simulator_delivery SET state='WAITING',attempts=0,due_at=clock_timestamp()+INTERVAL '5 seconds'
                    WHERE id=? AND state='RUNNING' AND attempts=?
                    """,job.id,job.attempt);
            }
        }
    }

    private record Pass(long id,long order,long user,String state,LocalDateTime start,LocalDateTime end) {
        Map<String,String> form(String serial,String pwd) {
            return Map.of("deviceSerial",serial,"tmpPwdEnable","1","userName","order-"+order,
                    "beginTime",TIME.format(start.plusHours(8)),"endTime",TIME.format(end.plusHours(8)),
                    "tmpPwd",pwd,"tmpPwdNum","1");
        }
    }

    private Pass pass(long id,long device) {
        return db.queryForObject("""
            SELECT p.id,o.id,o.user_id,p.state,mono_entry_start(o.start_at,o.rule_snapshot),
                mono_exit_deadline(o.end_at,o.rule_snapshot) FROM simulator_pass p JOIN booking_order o
            ON o.id=p.order_id WHERE p.id=? AND p.device_id=?
            """,(r,n)->new Pass(r.getLong(1),r.getLong(2),r.getLong(3),r.getString(4),
                r.getObject(5,LocalDateTime.class),r.getObject(6,LocalDateTime.class)),id,device);
    }

    // Domain-separated demo PINs are derived on demand. Never store PINs in logs, events or idempotency snapshots.
    private String pin(long id) {
        try {
            var mac=Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(pinKey.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));
            int n=ByteBuffer.wrap(mac.doFinal(("mono:studio:pin:"+id).getBytes(StandardCharsets.UTF_8))).getInt();
            return String.format(Locale.ROOT,"%06d",Math.floorMod(n,1000000));
        } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }

    @Transactional
    public Map<String,?> execute(String path,Map<String,String> form,long ref) {
        var command=db.queryForMap("""
            SELECT j.device_id,j.kind,j.reference_id FROM simulator_delivery j JOIN device d ON d.id=j.device_id
            WHERE j.id=? AND j.state='RUNNING' AND d.provider='MOCK' AND d.provider_device_id=?
            FOR UPDATE OF j,d
            """,ref,form.get("deviceSerial"));
        long d=(long)command.get("device_id"), id=(long)command.get("reference_id");
        var device=access.device(d);
        boolean online="ONLINE".equals(device.getOnlineStatus()) && "ACTIVE".equals(device.getStatus());
        if (OPEN.equals(path) && "OPEN".equals(command.get("kind")) && "open".equals(form.get("cmd"))) {
            var op=access.operation(id);
            if (op==null || op.getDeviceId()!=d || !"OPEN".equals(op.getAction())) throw new IllegalArgumentException();
            var order=access.lockOrder(op.getOrderId(),op.getUserId());
            if ("CANCELLED".equals(order.getStatus()) && access.clearedStudioOrder(order.getId(),op.getUserId(),d))
                return Map.of();
            var now=access.lockedNow();
            boolean allowed=online && "PENDING".equals(op.getStatus()) && now.isBefore(op.getAcceptedAt().plusMinutes(2))
                    && com.hiking.gymsaas.device.service.DeviceRules.openWindow(now, order)
                    && "RESERVED".equals(order.getStatus()) && "OPEN".equals(access.store(order.getStoreId()).getStatus())
                    && !Boolean.TRUE.equals(access.store(order.getStoreId()).getAdmissionPaused())
                    && "ACTIVE".equals(access.merchant(order.getMerchantId()).getStatus())
                    && !Boolean.TRUE.equals(access.blockedCustomer(order.getMerchantId(),order.getUserId()))
                    && access.validReceipt(op,now)
                    && !"FAILURE".equals(device.getMockScenario());
            push(d,"OPEN_RESULT","RESULT:"+id,10004,Map.of("operationId",Long.toString(id),
                    "result",allowed?"SUCCEEDED":"FAILED","eventType",51539));
            return Map.of();
        }
        var p=pass(id,d);
        if (ADD.equals(path) && "GRANT".equals(command.get("kind"))) {
            if (!form.entrySet().containsAll(p.form(device.getProviderDeviceId(),pin(id)).entrySet()))
                throw new IllegalArgumentException();
            if ("QUEUED".equals(p.state)) {
                if (!online || !eligible(id,d) || db.queryForObject("""
                    SELECT COUNT(*) FROM simulator_pass WHERE device_id=? AND state IN ('ISSUED','ACTIVE','REMOVING')
                    """,Integer.class,d)>=5) return Map.of("waiting",true);
                if (db.update("""
                    UPDATE simulator_pass SET state='ISSUED' WHERE id=? AND state='QUEUED'
                      AND EXISTS(SELECT 1 FROM booking_order o WHERE o.id=order_id AND o.status='RESERVED' AND o.end_at>LOCALTIMESTAMP(3))
                    """,id)==1) push(d,"PASS_ISSUED","SYNC:"+id,10007,Map.of("monoPass",id,"result","SUCCEEDED"));
            }
            return Map.of("tmpPwdIndex",Long.toString(id));
        }
        if (DELETE.equals(path) && "REVOKE".equals(command.get("kind")) && Long.toString(id).equals(form.get("tmpPwdIndex"))) {
            if (!online) throw new IllegalStateException("Offline");
            push(d,"PASS_REMOVED","REMOVED:"+id,10007,Map.of("monoPass",id,"result","SUCCEEDED"));
            return Map.of();
        }
        throw new IllegalArgumentException();
    }

    public void receive(int type,JsonNode alerts) {
        // Commit the whole batch before acknowledging it. An identical retry can never grant entry twice.
        var ids=tx.execute(status->{
            var accepted=new ArrayList<Long>();
            for (var alert:alerts) {
                JsonNode b=alert.required("body");
                long device=b.required("monoDevice").asLong();
                String key=b.required("monoKey").asText(), event=b.required("monoEvent").asText();
                boolean sync=type==10007;
                int expected=switch(event) {
                    case "ENTRY","OPEN_RESULT" -> 10004;
                    case "HUMAN_ALARM","LOW_BATTERY","DOOR_LEFT_OPEN" -> 10005;
                    case "ONLINE","OFFLINE" -> 10006;
                    case "PASS_ISSUED","PASS_REMOVED" -> 10007;
                    default -> throw new IllegalArgumentException();
                };
                if (expected!=type) throw new IllegalArgumentException();
                var rows=db.queryForList("""
                    INSERT INTO device_event(merchant_id,store_id,device_id,dedup_key,event_type,occurred_at,received_at,
                        identity_reliable,payload_summary,processing_status,processed_at)
                    SELECT d.merchant_id,d.store_id,d.id,'EPS:'||j.dedup_key,?::text,(j.body->>'monoAt')::timestamp,
                        LOCALTIMESTAMP(3),?,j.body||'{"mock":true}'::jsonb,?::text,CASE WHEN ? THEN LOCALTIMESTAMP(3) END
                    FROM simulator_delivery j JOIN device d ON d.id=j.device_id AND d.provider='MOCK'
                    WHERE j.device_id=? AND j.dedup_key=? AND j.kind='PUSH' AND j.msg_type=? AND j.body=?::jsonb
                        AND d.provider_device_id=j.body->>'deviceSerial'
                    ON CONFLICT DO NOTHING RETURNING id
                    """,Long.class,event,"ENTRY".equals(event),sync?"PROCESSED":"PENDING",sync,device,key,type,b.toString());
                if (rows.isEmpty()) {
                    if (!Boolean.TRUE.equals(db.queryForObject("""
                        SELECT EXISTS(SELECT 1 FROM device_event WHERE device_id=? AND dedup_key=?
                          AND payload_summary=(?::jsonb||'{"mock":true}'::jsonb))
                        """,Boolean.class,device,"EPS:"+key,b.toString()))) throw new IllegalArgumentException();
                } else if (sync) {
                    boolean grant="PASS_ISSUED".equals(event);
                    long passId=b.required("monoPass").asLong();
                    if (grant && "ISSUED".equals(pass(passId,device).state) && !eligible(passId,device)) {
                        throw new IllegalStateException("Grant eligibility changed before acknowledgement");
                    }
                    db.update("UPDATE simulator_pass SET state=? WHERE id=? AND device_id=? AND state=?",
                        grant?"ACTIVE":"REVOKED",passId,device,grant?"ISSUED":"REMOVING");
                } else accepted.add(rows.getFirst());
            }
            return accepted;
        });
        ids.forEach(events::consume);
    }

    private Device gate(long store,long id) {
        if (!dev.studio()) throw new BusinessException(ErrorCode.NOT_FOUND);
        com.hiking.gymsaas.common.security.StoreScope.check(store);
        var d=access.device(id);
        if (d==null || d.getMerchantId()!=CurrentIdentity.merchantId() || d.getStoreId()!=store
                || !"MOCK".equals(d.getProvider()) || !"ACTIVE".equals(d.getStatus()) || !"ENTRY".equals(d.getDirection()))
            throw new BusinessException(ErrorCode.NOT_FOUND);
        return d;
    }

    private static final String PASS_CONTEXT="""
        FROM simulator_pass p JOIN booking_order o ON o.id=p.order_id
        JOIN device d ON d.id=p.device_id AND d.store_id=o.store_id AND d.merchant_id=o.merchant_id
        JOIN store s ON s.id=d.store_id JOIN merchant m ON m.id=s.merchant_id
        JOIN merchant_customer c ON c.merchant_id=m.id AND c.user_id=o.user_id
        JOIN customer_user u ON u.id=c.user_id
        """;
    private static final String ELIGIBLE="""
        p.used_at IS NULL AND d.provider='MOCK' AND d.status='ACTIVE' AND d.device_type='LOCK'
        AND d.direction='ENTRY' AND d.scan_code IS NOT NULL AND d.capabilities @> '{"remoteOpen":true}'
        AND d.mock_scenario='SUCCESS' AND d.online_status='ONLINE'
        AND m.status='ACTIVE' AND s.status='OPEN' AND NOT s.admission_paused AND NOT c.blocked
        AND u.status='ACTIVE' AND o.status='RESERVED' AND o.capacity_held AND o.end_at>clock_timestamp()::timestamp
        AND EXISTS (SELECT 1 FROM access_credential a JOIN credential_window w ON w.credential_id=a.id
          AND w.generation=a.generation AND w.basis_order_ids @> jsonb_build_array(o.id::text)
          WHERE a.device_id=d.id AND a.user_id=u.id AND a.credential_type='QR'
            AND a.observed_status='ACTIVE' AND a.observed_generation=a.generation
            AND w.valid_to>clock_timestamp()::timestamp
            AND w.valid_from<=GREATEST(clock_timestamp()::timestamp,mono_entry_start(o.start_at,o.rule_snapshot)))
        """;
    private static final String REISSUABLE="""
        p.state='REVOKED' AND EXISTS (SELECT 1 FROM simulator_delivery j
          WHERE j.device_id=p.device_id AND j.reference_id=p.id AND j.kind='REVOKE'
            AND j.dedup_key='ADMIN_REVOKE:'||p.id)
        """;
    private boolean eligible(long pass,long device) {
        return Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS (SELECT 1 "+PASS_CONTEXT+
            " WHERE p.id=? AND p.device_id=? AND "+ELIGIBLE+")",Boolean.class,pass,device));
    }

    @Transactional
    public Map<String,String> reissue(long store,long device,long pass) {
        gate(store,device);
        long merchant=CurrentIdentity.merchantId();
        var owners=db.queryForList("SELECT o.user_id "+PASS_CONTEXT+
                " WHERE p.id=? AND p.device_id=? AND o.merchant_id=? AND o.store_id=?",
                Long.class,pass,device,merchant,store);
        if (owners.isEmpty()) throw new BusinessException(ErrorCode.NOT_FOUND);
        access.lockCustomer(owners.getFirst());
        var orders=db.queryForList("SELECT o.id "+PASS_CONTEXT+
                " WHERE p.id=? AND p.device_id=? AND o.merchant_id=? AND o.store_id=? AND "+REISSUABLE+
                " AND "+ELIGIBLE+" FOR UPDATE OF p,o FOR SHARE OF d,s,m,c,u",Long.class,pass,device,merchant,store);
        if (orders.isEmpty()) throw new BusinessException(ErrorCode.STATE_CONFLICT);
        long order=orders.getFirst();
        // The revoked pass itself is the idempotency key. A late retry never advances a later generation.
        var existing=db.queryForList("SELECT id FROM simulator_pass WHERE replaces_id=?",Long.class,pass);
        if (!existing.isEmpty()) return Map.of("passId",existing.getFirst().toString());
        var previous=db.queryForList("SELECT id FROM simulator_pass WHERE device_id=? AND order_id=?",Long.class,device,order);
        var forbidden=new HashSet<String>();
        previous.forEach(id->forbidden.add(pin(id)));
        long next;
        do {
            next=db.queryForObject("SELECT nextval(pg_get_serial_sequence('simulator_pass','id'))",Long.class);
        } while (forbidden.contains(pin(next)));
        db.update("INSERT INTO simulator_pass(id,device_id,order_id,replaces_id) VALUES(?,?,?,?)",next,device,order,pass);
        audit.append(merchant,"STUDIO_PASS_REISSUED","DEVICE",device,"重新下发模拟门锁通行权限",
                Map.of("storeId",store,"orderId",order,"previousPassId",pass,"passId",next));
        return Map.of("passId",Long.toString(next));
    }

    public Map<String,?> status(long store,long id) {
        var d=gate(store,id);
        var data=db.queryForMap("""
            SELECT COUNT(*) FILTER(WHERE state='ACTIVE' AND used_at IS NULL) AS active,
                COUNT(*) FILTER(WHERE state IN ('QUEUED','ISSUED')) AS waiting,
                COUNT(*) FILTER(WHERE state='REVOKED') AS revoked,
                (SELECT COUNT(*) FROM simulator_delivery WHERE device_id=? AND state='FAILED') AS failed
            FROM simulator_pass WHERE device_id=?
            """,id,id);
        data.put("online", "ONLINE".equals(d.getOnlineStatus()));
        data.put("battery", d.getBatteryPercent());
        data.put("lock", "LOCK".equals(d.getDeviceType()));
        data.put("passes",db.queryForList("""
            SELECT p.id::text AS id,p.state,o.order_no "orderNo",to_char(mono_entry_start(o.start_at,o.rule_snapshot),'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"') "validFrom",
                   to_char(o.end_at,'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"') "validTo"
            , (""" + REISSUABLE + " AND " + ELIGIBLE + ") AS \"canReissue\" " + PASS_CONTEXT + """
            WHERE p.device_id=? AND o.store_id=? AND o.merchant_id=? AND o.status='RESERVED'
              AND NOT EXISTS (SELECT 1 FROM simulator_pass child WHERE child.replaces_id=p.id)
              AND p.used_at IS NULL AND o.end_at>LOCALTIMESTAMP(3)
            ORDER BY o.start_at,p.id
            """,id,store,CurrentIdentity.merchantId()));
        return data;
    }

    @Transactional
    public void revoke(long store,long device,long pass) {
        gate(store,device);
        long merchant=CurrentIdentity.merchantId();
        var owner=db.queryForList("""
            SELECT o.user_id FROM simulator_pass p JOIN booking_order o ON o.id=p.order_id
            WHERE p.id=? AND p.device_id=? AND o.merchant_id=? AND o.store_id=?
            """,Long.class,pass,device,merchant,store);
        if (owner.isEmpty()) throw new BusinessException(ErrorCode.NOT_FOUND);
        access.lockCustomer(owner.getFirst());
        access.lockOrder(pass(pass,device).order,owner.getFirst());
        // 在设备回执到达前也阻止该订单从这把锁扫码。其他订单可能共享同一个通行时间窗。
        if (db.update("""
            WITH revoked AS (
              UPDATE simulator_pass p SET state='REMOVING' FROM booking_order o
              WHERE p.id=? AND p.device_id=? AND p.order_id=o.id AND o.status='RESERVED'
                AND p.state IN ('QUEUED','ISSUED','ACTIVE') AND p.used_at IS NULL AND o.end_at>LOCALTIMESTAMP(3)
              RETURNING p.id,p.device_id)
            INSERT INTO simulator_delivery(device_id,kind,reference_id,dedup_key)
            SELECT device_id,'REVOKE',id,'ADMIN_REVOKE:'||id FROM revoked
            """,pass,device)!=1) throw new BusinessException(ErrorCode.STATE_CONFLICT);
        audit.append(merchant,"STUDIO_PASS_REVOKED","DEVICE",device,"撤销模拟门锁通行权限",Map.of("passId",pass));
    }

    @Transactional
    public void control(long store,long id,String event,String code) {
        var d=gate(store,id);
        limiter.check("studio-control",String.valueOf(CurrentIdentity.admin().id()),30,60);
        if (event==null) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        String key="DEMO:"+UUID.randomUUID();
        switch(event) {
            case "ONLINE","OFFLINE" -> push(id,event,key,10006,Map.of("onlineStatus","ONLINE".equals(event)?1:0));
            case "LOW_BATTERY" -> push(id,event,key,10005,Map.of("batteryPercent",9,"eventType",12388));
            case "DOOR_LEFT_OPEN" -> push(id,event,key,10005,Map.of());
            case "HUMAN_ALARM" -> {
                var cameras=db.queryForList("""
                    SELECT id FROM device WHERE store_id=? AND merchant_id=? AND device_type='CAMERA'
                      AND provider='MOCK' AND status='ACTIVE' AND online_status='ONLINE' ORDER BY id LIMIT 1
                    """,Long.class,store,CurrentIdentity.merchantId());
                if (cameras.isEmpty()) throw new BusinessException(ErrorCode.NOT_FOUND);
                push(cameras.getFirst(),event,key,10005,Map.of());
            }
            case "PIN" -> {
                limiter.check("studio-pin",Long.toString(id),5,60);
                if (!"ONLINE".equals(d.getOnlineStatus()) || code==null || !code.matches("67#[0-9]{6}"))
                    throw new BusinessException(ErrorCode.STATE_CONFLICT);
                var matches=validPasses(id,null,null).stream().filter(p->code.equals("67#"+pin(p))).toList();
                if (matches.size()!=1) throw new BusinessException(ErrorCode.STATE_CONFLICT);
                var pass=pass(matches.getFirst(),id);
                access.lockCustomer(pass.user);
                Integer capacity=access.lockOpenStore(store);
                var order=access.lockOrder(pass.order,pass.user);
                if (capacity==null || order==null || !"RESERVED".equals(order.getStatus())
                        || access.otherActiveStore(pass.user,store)!=null || access.otherPendingEntry(pass.user,store)!=null
                        || access.occupancy(store).size()+access.pendingOpen(store,pass.order).size()>=capacity
                        || !eligible(pass.id,id) || access.entryRestriction(pass.user,store,pass.order,capacity)!=null
                        || access.activeGrant(store,pass.user,pass.order,id,access.lockedNow())==null
                        || db.update("UPDATE simulator_pass SET used_at=LOCALTIMESTAMP(3) WHERE id=? AND state='ACTIVE' AND used_at IS NULL",pass.id)!=1)
                    throw new BusinessException(ErrorCode.STATE_CONFLICT);
                push(id,"ENTRY","PIN:"+pass.id,10004,Map.of("userId",Long.toString(pass.user),
                        "orderId",Long.toString(pass.order),"eventType",51543));
            }
            case "RETRY" -> db.update("""
                UPDATE simulator_delivery SET attempts=0,state='WAITING',due_at=clock_timestamp()
                WHERE device_id=? AND state='FAILED' AND kind IN ('PUSH','REVOKE','GRANT')
                """,id);
            default -> throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    private List<Long> validPasses(Long device,Long order,Long user) {
        return db.queryForList("SELECT p.id "+PASS_CONTEXT+" WHERE "+ELIGIBLE+"""
              AND p.state='ACTIVE' AND mono_entry_start(o.start_at,o.rule_snapshot)<=clock_timestamp()::timestamp
              AND p.device_id=COALESCE(?::bigint,p.device_id) AND o.id=COALESCE(?::bigint,o.id)
              AND o.user_id=COALESCE(?::bigint,o.user_id) ORDER BY p.id
            """,Long.class,device,order,user);
    }

    public boolean hasPassword(long order, long user) {
        return !validPasses(null,order,user).isEmpty();
    }

    public Map<String,?> password(long order) {
        long user=CurrentIdentity.customer().id();
        limiter.check("studio-secret",String.valueOf(user),10,60);
        var active=validPasses(null,order,user);
        if (active.isEmpty()) throw new BusinessException(ErrorCode.NOT_FOUND);
        var booking=access.orderForRead(order);
        var store=access.store(booking.getStoreId());
        if (access.entryRestriction(user,store.getId(),order,store.getCapacity())!=null)
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        return Map.of("password",pin(active.getFirst()),"validTo",booking.getEndAt().atOffset(ZoneOffset.UTC));
    }

    public Map<String,?> page(String path,Map<String,String> form) {
        int number=Math.max(1,Integer.parseInt(form.getOrDefault("pageNo","1")));
        int size=Math.clamp(Integer.parseInt(form.getOrDefault("pageSize","10")),1,100);
        boolean locks=path.equals("smartlock/list/page");
        String sql=locks?"""
            SELECT provider_device_id AS "deviceSerial",name AS "deviceName",model AS "deviceModel",
                CASE WHEN online_status='ONLINE' THEN '1' ELSE '0' END AS "onlineStatus",battery_percent::text AS battery
            FROM device WHERE provider='MOCK' AND device_type='LOCK' AND provider_device_id=COALESCE(?::text,provider_device_id)
            """:"""
            SELECT id,msg_type AS "msgType",created_at AS "createTime",attempts FROM simulator_delivery
            WHERE kind='PUSH' AND state='FAILED' AND msg_type=COALESCE(?::int,msg_type)
            """;
        String filter=form.get(locks?"deviceSerial":"msgType");
        var rows=db.queryForList(sql+" ORDER BY id LIMIT ? OFFSET ?",filter,size,(long)(number-1)*size);
        var total=db.queryForObject("SELECT COUNT(*) FROM ("+sql+") r",Long.class,filter);
        return Map.of("code","200","msg","success","data",rows,"page",Map.of("page",number,"size",size,"total",total));
    }
}
