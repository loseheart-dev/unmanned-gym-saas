package com.hiking.gymsaas.operation.service.impl;

import com.hiking.gymsaas.booking.mapper.BookingMapper;
import com.hiking.gymsaas.common.exception.*;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.idempotency.IdempotencyService.Outcome;
import com.hiking.gymsaas.common.security.*;
import com.hiking.gymsaas.operation.mapper.QueueMapper;
import com.hiking.gymsaas.operation.model.dto.DeskRequests.*;
import com.hiking.gymsaas.operation.model.vo.DeskViews.*;
import com.hiking.gymsaas.operation.service.AuditService;
import java.io.*;
import java.time.*;
import java.util.*;
import javax.imageio.ImageIO;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@Profile("!bootstrap")
@RequiredArgsConstructor
public class ServiceDesk {
    private final JdbcTemplate db;
    private final BookingMapper booking;
    private final QueueMapper history;
    private final QueueService queue;
    private final IdempotencyService requests;
    private final AuditService audit;

    private Map<String,Object> one(String sql,Object... args) {
        return db.queryForList(sql,args).stream().findFirst().orElseThrow(()->new BusinessException(ErrorCode.NOT_FOUND));
    }

    public List<Map<String,Object>> stores(boolean admin) {
        return admin ? db.queryForList("SELECT id,name,service_phone phone FROM store WHERE merchant_id=? AND "+StoreScope.stores("id"),CurrentIdentity.merchantId())
                : db.queryForList("SELECT id,merchant_id \"merchantId\",name,service_phone phone FROM store WHERE status='OPEN' ORDER BY id");
    }

    // 历史反馈允许关联已关闭的原门店，普通求助仍只列出营业门店。
    public List<Map<String,Object>> memberStores(Long order, Long visit) {
        if (order == null && visit == null) return stores(false);
        long user = CurrentIdentity.customer().id();
        return db.queryForList("""
            SELECT s.id,s.merchant_id "merchantId",s.name,s.service_phone phone,s.status FROM store s
            WHERE s.status IN ('OPEN','CLOSED')
            AND (?::bigint IS NULL OR EXISTS (SELECT 1 FROM booking_order o
                WHERE o.id=? AND o.user_id=? AND o.store_id=s.id AND o.merchant_id=s.merchant_id))
            AND (?::bigint IS NULL OR EXISTS (SELECT 1 FROM visit_session v
                WHERE v.id=? AND v.user_id=? AND v.store_id=s.id AND v.merchant_id=s.merchant_id))
            """,order,order,user,visit,visit,user);
    }

    public List<Map<String,Object>> payments(Long payment, Long visit, Long card, int page) {
        if (page < 1) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        return db.queryForList("""
            SELECT p.id,p.payment_no "paymentNo",p.merchant_id "merchantId",p.kind,p.channel,
                   p.amount_cent "amountCent",to_char(p.completed_at,'YYYY-MM-DD"T"HH24:MI:SS.MS"Z"') "completedAt",p.member_card_id "memberCardId",
                   p.order_id "orderId",p.visit_id "visitId",COALESCE(o.store_id,v.store_id) "storeId",
                   s.name "storeName",m.name "merchantName"
            FROM payment_record p JOIN merchant m ON m.id=p.merchant_id
            LEFT JOIN booking_order o ON o.id=p.order_id AND o.user_id=p.user_id AND o.merchant_id=p.merchant_id
            LEFT JOIN visit_session v ON v.id=p.visit_id AND v.user_id=p.user_id AND v.merchant_id=p.merchant_id
            LEFT JOIN store s ON s.id=COALESCE(o.store_id,v.store_id) AND s.merchant_id=p.merchant_id
            WHERE p.user_id=? AND p.status='SUCCEEDED' AND p.amount_cent>0
            AND (o.id IS NOT NULL OR v.id IS NOT NULL OR p.member_card_id IS NOT NULL)
            AND (?::bigint IS NULL OR p.id=?) AND (?::bigint IS NULL OR p.member_card_id=?)
            AND (?::bigint IS NULL OR v.id=? OR EXISTS (SELECT 1 FROM visit_order vo JOIN visit_session vs ON vs.id=vo.visit_id
                WHERE vo.visit_id=? AND vo.order_id=o.id AND vo.voided_at IS NULL AND vs.user_id=p.user_id
                  AND vs.store_id=o.store_id AND vs.merchant_id=p.merchant_id))
            ORDER BY p.completed_at DESC,p.id DESC LIMIT 50 OFFSET ?
            """,CurrentIdentity.customer().id(),payment,payment,card,card,visit,visit,visit,(page-1L)*50);
    }

    public Result contact(long id,Contact input,String key) {
        return requests.execute("storeContact","PUT","/api/v1/admin/support/stores/"+id,key,input,Result.class,()->{
            StoreScope.check(id);
            long m=CurrentIdentity.merchantId();
            if (db.update("UPDATE store SET service_phone=NULLIF(?,'') WHERE merchant_id=? AND id=?",input.phone(),m,id)!=1)
                throw new BusinessException(ErrorCode.NOT_FOUND);
            audit.append(m,"STORE_CONTACT","STORE",id,"更新门店电话",Map.of("summary","更新门店电话"));
            return new Outcome<>(200,new Result(id));
        }).data();
    }

    // 只接受可解码的静态图片，重新编码去除定位等元数据，详情单独鉴权读取。
    private byte[] photo(String raw) {
        if (raw==null || raw.isBlank()) return null;
        try (var stream=ImageIO.createImageInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(raw)))) {
            var readers=ImageIO.getImageReaders(stream);
            if (readers.hasNext()) {
                var reader=readers.next();
                try {
                    reader.setInput(stream);
                    if (Set.of("jpeg","png").contains(reader.getFormatName().toLowerCase(Locale.ROOT))
                            && (long)reader.getWidth(0)*reader.getHeight(0)<=16000000) {
                        var image=reader.read(0);
                        var rgb=new java.awt.image.BufferedImage(image.getWidth(),image.getHeight(),java.awt.image.BufferedImage.TYPE_INT_RGB);
                        var g=rgb.createGraphics();
                        try { g.drawImage(image,0,0,null); } finally { g.dispose(); }
                        var bytes=new ByteArrayOutputStream();
                        ImageIO.write(rgb,"jpeg",bytes);
                        if (bytes.size()>3145728) throw new BusinessException(ErrorCode.FILE_TOO_LARGE);
                        return bytes.toByteArray();
                    }
                } finally { reader.dispose(); }
            }
        } catch (IOException | IllegalArgumentException ex) { throw new BusinessException(ErrorCode.UNSUPPORTED_MEDIA_TYPE); }
        throw new BusinessException(ErrorCode.UNSUPPORTED_MEDIA_TYPE);
    }

    public Result create(Ticket t,String key) {
        long user=CurrentIdentity.customer().id(), store=t.storeId();
        byte[] image=photo(t.photo());
        return requests.execute("createServiceCase","POST","/api/v1/app/support",key,t,Result.class,()->{
            var target=one("SELECT merchant_id,status FROM store WHERE id=? AND status IN ('OPEN','CLOSED')",store);
            long m=(long)target.get("merchant_id");
            if ("APPEAL".equals(t.category()) && t.paymentId()==null)
                throw new BusinessException(ErrorCode.VALIDATION_ERROR);
            booking.lockCustomerUser(user);
            booking.ensureMerchantCustomer(m,user);
            Long order=t.orderId(), visit=t.visitId();
            if (t.paymentId()!=null) {
                var bill=one("""
                    SELECT order_id,visit_id FROM payment_record WHERE id=? AND user_id=? AND merchant_id=?
                    AND status='SUCCEEDED' AND amount_cent>0
                    AND (order_id IS NOT NULL OR visit_id IS NOT NULL OR member_card_id IS NOT NULL)
                    """,t.paymentId(),user,m);
                if ((order!=null && !order.equals(bill.get("order_id"))) || (visit!=null && !visit.equals(bill.get("visit_id"))))
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR);
                order=(Long)bill.get("order_id");
                visit=(Long)bill.get("visit_id");
            }
            if ("CLOSED".equals(target.get("status")) && ("SOS".equals(t.category()) || (visit==null && order==null)))
                throw new BusinessException(ErrorCode.NOT_FOUND);
            if (visit!=null) {
                var v=one("SELECT (SELECT order_id FROM visit_order WHERE visit_id=v.id AND voided_at IS NULL ORDER BY used_from DESC,id DESC LIMIT 1) used_order FROM visit_session v WHERE id=? AND merchant_id=? AND store_id=? AND user_id=?",visit,m,store,user);
                if (order==null) order=(Long)v.get("used_order");
                else if (t.paymentId()==null) one("SELECT id FROM visit_order WHERE visit_id=? AND order_id=? AND voided_at IS NULL",visit,order);
            }
            if (order!=null) one("SELECT id FROM booking_order WHERE id=? AND merchant_id=? AND store_id=? AND user_id=?",order,m,store,user);
            else if (t.paymentId()==null && visit==null) {
                var nearby=db.queryForList("""
                    SELECT id FROM booking_order WHERE user_id=? AND store_id=? AND status IN ('RESERVED','IN_USE')
                    AND LOCALTIMESTAMP(3) BETWEEN start_at - INTERVAL '30 MINUTE' AND end_at
                    ORDER BY status='IN_USE' DESC,start_at LIMIT 1
                    """,Long.class,user,store);
                if (!nearby.isEmpty()) order=nearby.getFirst();
            }
            db.update("""
                INSERT INTO review_task(merchant_id,store_id,user_id,order_id,visit_id,category,business_key,evidence)
                VALUES(?,?,?,?,?,?,?,jsonb_build_object('source','MEMBER'))
                """,m,store,user,order,visit,t.category(),"SERVICE:"+UUID.randomUUID());
            long id=db.queryForObject("SELECT lastval()",Long.class);
            db.update("INSERT INTO service_case(task_id,merchant_id,description,payment_id,photo) VALUES(?,?,?,?,?)",
                    id,m,t.description().strip(),t.paymentId(),image);
            history.history(m,id,null,"已提交","门店已收到请求",true);
            return new Outcome<>(201,new Result(id));
        }).data();
    }

    private String scope(boolean admin) {
        return admin?"t.merchant_id=? AND "+StoreScope.stores("t.store_id"):"t.user_id=?";
    }
    private long actor(boolean admin) { return admin?CurrentIdentity.merchantId():CurrentIdentity.customer().id(); }

    private static final String CASES="""
        SELECT t.id,t.category,t.status,t.store_id "storeId",s.name "storeName",t.user_id "userId",t.order_id "orderId",
        o.order_no "orderNo",o.status "orderStatus",t.visit_id "visitId",to_char(t.created_at,'YYYY-MM-DD"T"HH24:MI:SS.US"Z"') "createdAt",to_char(t.updated_at,'YYYY-MM-DD"T"HH24:MI:SS.US"Z"') "updatedAt",
        t.resolution,t.resolved_at "resolvedAt",c.description,c.photo IS NOT NULL hasPhoto,c.payment_id "paymentId"
        """;
    private static final String LINKS="""
        FROM review_task t JOIN service_case c ON t.id=c.task_id JOIN store s ON s.id=t.store_id
        LEFT JOIN booking_order o ON o.id=t.order_id LEFT JOIN admin_user a ON a.id=t.assignee_admin_id
        """;
    private String cases(boolean admin) {
        return CASES+(admin?",t.assignee_admin_id \"assigneeId\",a.username assignee ":" ")+LINKS+" WHERE "+scope(admin);
    }

    public List<Map<String,Object>> cases(boolean admin,int page) {
        return db.queryForList(cases(admin)+" ORDER BY t.status='RESOLVED', t.category='SOS' DESC,t.status='OPEN' DESC,t.updated_at DESC,t.id DESC LIMIT 50 OFFSET ?",
                actor(admin),Math.max(0L,page-1L)*50);
    }

    public Map<String,Object> detail(long id,boolean admin) {
        var data=one(cases(admin)+" AND t.id=?",actor(admin),id);
        var events=db.queryForList("""
            SELECT h.action_name action,h.content,h.created_at "createdAt"
            """+(admin?",a.username actor ":" ")+"""
            FROM task_history h LEFT JOIN admin_user a ON a.id=h.actor_id WHERE task_id=?
            """+(admin?"":" AND h.visible")+" ORDER BY h.id",id);
        data.put("history",events);
        var image=db.queryForObject("SELECT photo FROM service_case WHERE task_id=?",byte[].class,id);
        if (image!=null) data.put("photo",Base64.getEncoder().encodeToString(image));
        var who=CurrentIdentity.get();
        if (!admin || "ADMIN".equals(who.role()) || who.permissions().contains("FINANCE_READ")) {
            data.put("payments",db.queryForList("""
                SELECT payment_no "paymentNo",order_id "orderId",kind,channel,status,amount_cent "amountCent",completed_at "completedAt"
                FROM payment_record WHERE user_id=? AND (id=? OR order_id=? OR visit_id=? OR order_id IN
                    (SELECT order_id FROM visit_order WHERE visit_id=? AND voided_at IS NULL)) ORDER BY id
                """,data.get("userId"),data.get("paymentId"),data.get("orderId"),data.get("visitId"),data.get("visitId")));
        }
        return data;
    }

    private Map<String,Object> lock(long id,OffsetDateTime version) {
        var row=one("SELECT store_id,assignee_admin_id,status,updated_at FROM review_task WHERE id=? AND merchant_id=? FOR UPDATE",
            id,CurrentIdentity.merchantId());
        StoreScope.check((Long)row.get("store_id"));
        if ("RESOLVED".equals(row.get("status")) || !version.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime().equals(((java.sql.Timestamp)row.get("updated_at")).toLocalDateTime()))
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        return row;
    }

    public List<Map<String,Object>> handlers(Long store) {
        StoreScope.check(store);
        long m=CurrentIdentity.merchantId();
        if (store!=null) one("SELECT id FROM store WHERE merchant_id=? AND id=?",m,store);
        return db.queryForList("""
            SELECT id,username FROM admin_user WHERE merchant_id=? AND status='ACTIVE'
            AND (role='ADMIN' OR permissions @> '["REVIEW_HANDLE"]'::jsonb)
            AND (store_scope IS NULL OR store_scope @> CAST(? AS JSONB)) ORDER BY id
            """,m,Objects.toString(store,"null"));
    }

    public Transfer handoff(long id,Handoff input,String key) {
        long m=CurrentIdentity.merchantId();
        return requests.execute("handoffTask","POST","/api/v1/admin/review-tasks/"+id+"/handoff",key,input,Transfer.class,()->{
            Long target=input.staffId();
            if ("STAFF".equals(input.target())!=(target!=null)) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
            if (target!=null) one("SELECT id FROM admin_user WHERE id=? AND merchant_id=? FOR UPDATE",target,m);
            var task=lock(id,input.expectedUpdatedAt());
            Long before=(Long)task.get("assignee_admin_id");
            if (!"ADMIN".equals(CurrentIdentity.admin().role()) && !Objects.equals(before,CurrentIdentity.admin().id()))
                throw new BusinessException(ErrorCode.FORBIDDEN);
            String name=target==null?"待领取":handlers((Long)task.get("store_id")).stream()
                    .filter(a->target.equals(a.get("id"))).map(a->a.get("username").toString()).findFirst()
                    .orElseThrow(()->new BusinessException(ErrorCode.FORBIDDEN));
            queue.transfer(id,before,target,input.reason().strip(),name);
            var now=db.queryForObject("SELECT updated_at FROM review_task WHERE id=?",LocalDateTime.class,id).atOffset(ZoneOffset.UTC);
            return new Outcome<>(200,new Transfer(id,target==null?"OPEN":"PROCESSING",input.target(),target,now,now));
        }).data();
    }

    public Result reply(long id,Reply input,String key) {
        long m=CurrentIdentity.merchantId(),actor=CurrentIdentity.admin().id();
        return requests.execute("replyCase","POST","/api/v1/admin/support/"+id+"/reply",key,input,Result.class,()->{
            var task=lock(id,input.expectedUpdatedAt());
            one("SELECT task_id FROM service_case WHERE task_id=? AND merchant_id=?",id,m);
            Long owner=(Long)task.get("assignee_admin_id");
            if (input.resolve() && !db.queryForList("""
                SELECT t.id FROM review_task t JOIN booking_order o ON o.id=t.order_id
                WHERE t.id=? AND t.merchant_id=? AND o.status='CANCEL_PENDING' FOR UPDATE
                """,id,m).isEmpty()) throw new BusinessException(ErrorCode.REVIEW_DEPENDENCY);
            if (owner!=null && owner!=actor) throw new BusinessException(ErrorCode.FORBIDDEN);
            db.update("""
                UPDATE review_task SET status=?,assignee_admin_id=?,resolution=?,resolved_by=?,
                resolved_at=CASE WHEN ? THEN LOCALTIMESTAMP(3) ELSE NULL END,updated_at=GREATEST(LOCALTIMESTAMP(3),updated_at+INTERVAL '1 millisecond')
                WHERE id=? AND merchant_id=?
                """,input.resolve()?"RESOLVED":"PROCESSING",actor,input.resolve()?input.content():null,
                input.resolve()?actor:null,input.resolve(),id,m);
            history.history(m,id,actor,input.resolve()?"已办结":"门店回复",input.content(),true);
            audit.append(m,"SERVICE_REPLIED","REVIEW_TASK",id,input.content(),Map.of("summary",input.resolve()?"办结服务请求":"回复会员"));
            return new Outcome<>(200,new Result(id));
        }).data();
    }
}
