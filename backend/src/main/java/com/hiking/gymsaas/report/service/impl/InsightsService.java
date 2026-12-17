package com.hiking.gymsaas.report.service.impl;

import com.hiking.gymsaas.common.exception.*;
import com.hiking.gymsaas.common.page.*;
import com.hiking.gymsaas.common.security.*;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("!bootstrap")
@Transactional(readOnly=true)
@RequiredArgsConstructor
public class InsightsService {
    private final JdbcTemplate db;

    public Map<String,Object> credit() {
        long m=CurrentIdentity.merchantId();
        int score=db.queryForObject("SELECT GREATEST(0,LEAST(100,100+COALESCE(SUM(score_delta),0))) FROM merchant_credit_event WHERE merchant_id=?",Integer.class,m);
        return Map.of("merchantId",m,"score",score,"maxScore",100,"grade",score>=90?"GOOD":score>=70?"FAIR":"POOR",
                "policyVersion","merchant-credit-v1","asOf",OffsetDateTime.now(ZoneOffset.UTC));
    }

    public PageResult<?> events(PageQuery page,String type) {
        long m=CurrentIdentity.merchantId();
        if (type!=null && !Set.of("MERCHANT_CANCELLATION","REVERSAL").contains(type))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        long total=db.queryForObject("SELECT COUNT(*) FROM merchant_credit_event WHERE merchant_id=? AND (CAST(? AS text) IS NULL OR type=?)",Long.class,m,type,type);
        var rows=db.queryForList("""
            SELECT e.id,e.type,e.score_delta "scoreDelta",e.order_id "orderId",o.order_no "orderNo",e.reason,
            e.reversal_of_id "reversalOfId",to_char(e.occurred_at,'YYYY-MM-DD"T"HH24:MI:SS.US"Z"') "occurredAt"
            FROM merchant_credit_event e JOIN booking_order o ON e.order_id=o.id AND o.merchant_id=e.merchant_id
            WHERE e.merchant_id=? AND (CAST(? AS text) IS NULL OR e.type=?) ORDER BY e.occurred_at DESC,e.id DESC LIMIT ? OFFSET ?
            """,m,type,type,page.getPageSize(),(page.getPage()-1L)*page.getPageSize());
        return new PageResult<>(page.getPage(),page.getPageSize(),total,rows);
    }

    private LocalDateTime start(LocalDate day) { return day.atStartOfDay().minusHours(8); }

    public Map<String,Object> insights(LocalDate from,LocalDate to,Long store,boolean ledger) {
        if (from.isAfter(to) || to.isAfter(from.plusDays(365))) throw new BusinessException(ErrorCode.INVALID_TIME_RANGE);
        if (store!=null) StoreScope.check(store);
        long m=CurrentIdentity.merchantId();
        var begin=start(from);
        var end=start(to.plusDays(1));
        var previous=begin.minusDays(to.toEpochDay()-from.toEpochDay()+1);
        var shops=db.queryForList("SELECT id,name FROM store WHERE merchant_id=? AND "+StoreScope.stores("id")+" ORDER BY id",m);
        if (store!=null && shops.stream().noneMatch(s->store.equals(s.get("id")))) throw new BusinessException(ErrorCode.NOT_FOUND);
        boolean all=store==null && CurrentIdentity.admin().storeIds()==null;
        String filter=store==null?StoreScope.stores("s.id"):"s.id="+store;
        String paymentJoins="""
            FROM payment_record p LEFT JOIN booking_order o ON p.order_id=o.id
            LEFT JOIN visit_session v ON v.id=p.visit_id LEFT JOIN member_card c ON c.id=p.member_card_id
            LEFT JOIN store s ON s.id=COALESCE(o.store_id,v.store_id)
            WHERE p.merchant_id=? AND p.completed_at>=? AND p.completed_at<? AND p.status='SUCCEEDED' AND
            """+filter;
        if (ledger) {
            var items=db.queryForList("""
                SELECT p.payment_no "paymentNo",COALESCE(o.order_no,v.visit_no,c.purchase_no) "referenceNo",
                p.kind,p.channel,p.amount_cent "amountCent",p.completed_at "completedAt",COALESCE(s.name,'全店通用') "storeName",
                CASE WHEN p.member_card_id IS NOT NULL THEN '会员卡' WHEN p.visit_id IS NOT NULL THEN '超时补缴' ELSE '预约' END category,
                (SELECT r.payment_no FROM payment_record r WHERE r.merchant_id=p.merchant_id AND r.id=p.refund_of_id) "originalNo"
                """+paymentJoins+" ORDER BY p.completed_at DESC,p.id DESC",m,begin,end);
            return Map.of("stores",shops,"items",items);
        }
        var comparison=db.queryForList("""
            SELECT s.id,s.name,COALESCE(i.used,0) reserved,COALESCE(i.places,0) capacity,
            COALESCE(vis.visits,0) visits,COALESCE(vis.people,0) people
            FROM store s LEFT JOIN (
                SELECT store_id,SUM(reserved_count) used,SUM(capacity) places FROM store_slot
                WHERE merchant_id=? AND start_at>=? AND start_at<? AND status='OPEN' GROUP BY store_id
            ) i ON i.store_id=s.id LEFT JOIN (
                SELECT store_id,COUNT(*) visits,COUNT(DISTINCT user_id) people FROM visit_session
                WHERE merchant_id=? AND entry_at>=? AND entry_at<? GROUP BY store_id
            ) vis ON vis.store_id=s.id WHERE s.merchant_id=? AND
            """+filter+" ORDER BY visits DESC,s.id",m,begin,end,m,begin,end,m);
        var money=db.queryForList("SELECT s.id,SUM(CASE WHEN p.kind='REFUND' THEN -p.amount_cent ELSE p.amount_cent END) \"netCent\" "+
                paymentJoins+" GROUP BY s.id",m,begin,end);
        for (var row:comparison) {
            row.put("netCent",money.stream().filter(v->row.get("id").equals(v.get("id"))).map(v->v.get("netCent")).findFirst().orElse(0));
        }
        var hours=db.queryForList("""
            SELECT s.id "storeId",EXTRACT(HOUR FROM v.entry_at+INTERVAL '8 hours') "hourOfDay",COUNT(*) visits
            FROM visit_session v JOIN store s ON v.store_id=s.id WHERE v.merchant_id=? AND v.entry_at>=? AND v.entry_at<? AND
            """+filter+" GROUP BY s.id,2 ORDER BY visits DESC,2",m,begin,end);
        var cohort=db.queryForMap("""
            SELECT COUNT(CASE WHEN prior>0 THEN 1 ELSE NULL END) previous,COUNT(CASE WHEN prior>0 AND recent>0 THEN 1 ELSE NULL END) retained,
            COUNT(CASE WHEN recent>0 THEN 1 ELSE NULL END) active,COUNT(CASE WHEN recent>1 THEN 1 ELSE NULL END) "repeatVisits" FROM (
                SELECT v.user_id,SUM((v.entry_at<?)::int) prior,SUM((v.entry_at>=?)::int) recent
                FROM visit_session v JOIN store s ON s.id=v.store_id WHERE v.merchant_id=? AND v.entry_at>=? AND v.entry_at<? AND
            """+filter+" GROUP BY v.user_id) sessions",begin,begin,m,previous,end);
        var repeat=db.queryForMap("""
            SELECT COUNT(*) buyers,COUNT(CASE WHEN purchases>1 THEN 1 ELSE NULL END) "repeatBuyers" FROM (
                SELECT p.user_id,COUNT(DISTINCT CASE WHEN p.order_id IS NULL THEN CONCAT('c',p.member_card_id) ELSE CONCAT('o',p.order_id) END) purchases
                """+paymentJoins+" "+"""
                AND p.kind='RECEIPT' AND (p.order_id IS NOT NULL OR p.member_card_id IS NOT NULL)
                AND p.amount_cent>(SELECT COALESCE(SUM(r.amount_cent),0) FROM payment_record r
                    WHERE r.refund_of_id=p.id AND r.status='SUCCEEDED' AND r.completed_at<?)
                GROUP BY p.user_id) buyers
                """,m,begin,end,end);
        var cards=all?db.queryForList("""
            SELECT cp.id,cp.name,COUNT(CASE WHEN p.kind='RECEIPT' THEN 1 ELSE NULL END) sales,COUNT(CASE WHEN p.kind='REFUND' THEN 1 ELSE NULL END) refunds,
            SUM(CASE WHEN p.kind='REFUND' THEN -p.amount_cent ELSE p.amount_cent END) "netCent"
            FROM payment_record p JOIN member_card c ON p.member_card_id=c.id JOIN card_product cp ON cp.id=c.product_id
            WHERE p.merchant_id=? AND p.completed_at>=? AND p.completed_at<? AND p.status='SUCCEEDED'
            GROUP BY cp.id,cp.name ORDER BY "netCent" DESC
            """,m,begin,end):List.of();
        return Map.of("stores",shops,"comparison",comparison,"hours",hours,"cohort",cohort,"repeat",repeat,"cards",cards,"showCards",all);
    }
}
