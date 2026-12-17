package com.hiking.gymsaas.operation.service.impl;

import com.hiking.gymsaas.common.exception.*;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.security.*;
import com.hiking.gymsaas.operation.model.dto.DeskRequests.Message;
import com.hiking.gymsaas.operation.model.vo.DeskViews.Result;
import com.hiking.gymsaas.operation.service.AuditService;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@Profile("!bootstrap")
@RequiredArgsConstructor
public class InboxService {
    private final JdbcTemplate db;
    private final AuditService audit;
    private final IdempotencyService requests;

    // 从已提交的业务事实生成稳定消息编号，异步退款、撤权完成后也只出现一次。
    private static final String EVENTS="""
        SELECT CONCAT('m',id) mid,user_id uid,title,content,created_at stamp,NULL::bigint "taskId" FROM member_message WHERE user_id=?
        UNION ALL
        SELECT CONCAT('b',o.id),o.user_id,'预约成功',CONCAT(s.name,' · ',to_char(o.start_at + INTERVAL '8 hours','MM月DD日 HH24:MI'),
            ' – ',to_char(o.end_at + INTERVAL '8 hours','HH24:MI')),o.confirmed_at,NULL
            FROM booking_order o JOIN store s ON s.id=o.store_id WHERE o.user_id=? AND o.confirmed_at IS NOT NULL
        UNION ALL
        SELECT CONCAT('c',id),user_id,'预约已取消',CONCAT('预约单 ',order_no,' 已取消'),cancelled_at,NULL
            FROM booking_order WHERE user_id=? AND cancelled_at IS NOT NULL
        UNION ALL
        SELECT CONCAT('r',id),user_id,'退款成功',CONCAT('已退回 ¥',to_char(amount_cent/100.0,'FM999999999999990.00'),' · ',payment_no),completed_at,NULL
            FROM payment_record WHERE user_id=? AND kind='REFUND' AND status='SUCCEEDED'
        UNION ALL
        SELECT CONCAT('t',t.id),user_id,'处理结果',resolution,resolved_at,t.id FROM review_task t JOIN service_case c
            ON c.task_id=t.id WHERE user_id=? AND t.status='RESOLVED'
        UNION ALL
        SELECT CONCAT('h',h.id),t.user_id,h.action_name,h.content,h.created_at,t.id FROM task_history h JOIN review_task t
            ON t.id=h.task_id WHERE t.user_id=? AND h.visible AND h.action_name='门店回复'
        """;

    public List<Map<String,Object>> inbox(int page) {
        long u=CurrentIdentity.customer().id();
        return db.queryForList("SELECT e.*,r.user_id IS NULL unread FROM ("+EVENTS+
            ") e LEFT JOIN message_read r ON r.user_id=e.uid AND r.message_key=e.mid ORDER BY stamp DESC,mid DESC LIMIT 50 OFFSET ?",
            u,u,u,u,u,u,Math.max(0L,page-1L)*50);
    }

    public int read(String mid) {
        long u=CurrentIdentity.customer().id();
        return db.update("INSERT INTO message_read(user_id,message_key) SELECT uid,mid FROM ("+EVENTS+
            ") e WHERE mid=? OR ?='all' ON CONFLICT DO NOTHING",u,u,u,u,u,u,mid,mid);
    }

    public List<Map<String,Object>> sent(int page) {
        return db.queryForList("""
            SELECT m.id,m.title,m.content,m.created_at "createdAt",s.name "storeName",m.user_id "userId",
            a.username author,r.user_id IS NOT NULL seen
            FROM member_message m JOIN store s ON m.store_id=s.id JOIN admin_user a ON a.id=m.author_id
            LEFT JOIN message_read r ON r.user_id=m.user_id AND r.message_key=CONCAT('m',m.id)
            WHERE m.merchant_id=? AND
            """+StoreScope.stores("m.store_id")+" ORDER BY m.id DESC LIMIT 50 OFFSET ?",CurrentIdentity.merchantId(),Math.max(0L,page-1L)*50);
    }

    public Result send(Message msg,String key) {
        StoreScope.check(msg.storeId());
        long m=CurrentIdentity.merchantId(),actor=CurrentIdentity.admin().id();
        return requests.execute("sendMessage","POST","/api/v1/admin/messages",key,msg,Result.class,()->{
            int count=db.update("""
                INSERT INTO member_message(merchant_id,store_id,user_id,author_id,title,content)
                SELECT DISTINCT merchant_id,store_id,user_id,?,?,? FROM booking_order
                WHERE merchant_id=? AND store_id=? AND (CAST(? AS text) IS NULL OR user_id=?)
                """,actor,msg.title(),msg.content(),m,msg.storeId(),msg.userId(),msg.userId());
            if (count==0) throw new BusinessException(ErrorCode.NOT_FOUND);
            audit.append(m,"STORE_MESSAGE","STORE",msg.storeId(),msg.title(),Map.of("summary","发布门店通知","count",count));
            return new IdempotencyService.Outcome<>(200,new Result(count));
        }).data();
    }
}
