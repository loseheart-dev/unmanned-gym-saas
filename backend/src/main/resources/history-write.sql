-- Per-transaction working set. Allocate identities once so every dependent row refers to the same business object.
CREATE TEMP TABLE sim_order ON COMMIT DROP AS
SELECT m,s,tag,rules,seq,member,nickname,booked,deadline,state,base,card,arrival,departure,billed,refund,minutes,overtime,
       (slot->>'start')::timestamp AS t,(slot->>'price')::bigint price,(slot->>'capacity')::int cap,
       nextval(pg_get_serial_sequence('booking_order','id')) oid_sim,
       CASE WHEN arrival IS NOT NULL THEN nextval(pg_get_serial_sequence('visit_session','id')) END vid,
       CASE WHEN base>0 THEN nextval(pg_get_serial_sequence('payment_record','id')) END pid
FROM pg_temp.mono_input, jsonb_to_recordset(orders) r(seq int,member int,nickname text,slot jsonb,booked timestamp,
     deadline timestamp,state text,base bigint,card boolean,arrival timestamp,departure timestamp,billed bigint,
     refund bigint,minutes int,overtime bigint);

CREATE TEMP TABLE sim_user ON COMMIT DROP AS
SELECT m,tag,member,nickname,min(booked)-interval '3 minutes' joined,
       100-10*count(*) FILTER (WHERE state='NO_SHOW') score,
       nextval(pg_get_serial_sequence('customer_user','id')) uid
FROM pg_temp.sim_order GROUP BY m,tag,member,nickname;
CREATE UNIQUE INDEX ON sim_user(member);

INSERT INTO customer_user(id,wx_app_id,openid,nickname,created_at,updated_at)
SELECT uid,'mono-sim-v3',tag||member,nickname,joined,joined FROM pg_temp.sim_user;
INSERT INTO merchant_customer(merchant_id,user_id,credit_score,created_at,updated_at)
SELECT m,uid,score,joined,joined FROM pg_temp.sim_user;
INSERT INTO wallet_account(user_id,created_at,updated_at)
SELECT uid,joined,joined FROM pg_temp.sim_user;

CREATE TEMP TABLE sim_card ON COMMIT DROP AS
SELECT r.*,nextval(pg_get_serial_sequence('member_card','id')) cid
FROM pg_temp.mono_input,jsonb_to_recordset(sales) r(member int,product bigint,type text,count int,days int,amount bigint,
       bought timestamp,snapshot jsonb);
CREATE UNIQUE INDEX ON sim_card(member);

INSERT INTO member_card(id,merchant_id,user_id,product_id,purchase_no,card_type,product_snapshot,purchase_amount_cent,
     total_count,remaining_count,valid_from,valid_to,status,created_at,updated_at)
SELECT cid,m,uid,product,tag||'C'||member,type,snapshot,amount,c.count,c.count-d.used,bought,bought+days*interval '1 day',
       'ACTIVE',bought,d.last_used
FROM pg_temp.sim_card c JOIN pg_temp.sim_user USING(member)
JOIN (SELECT member,count(*) used,max(booked) last_used FROM pg_temp.sim_order WHERE card GROUP BY member) d USING(member);
INSERT INTO payment_record(merchant_id,user_id,payment_no,member_card_id,business_key,kind,channel,amount_cent,status,completed_at,created_at,updated_at)
SELECT m,uid,tag||'C'||member,cid,tag||'C'||member,'RECEIPT','MOCK',amount,'SUCCEEDED',bought,bought,bought
FROM pg_temp.sim_card JOIN pg_temp.sim_user USING(member);

INSERT INTO store_slot(merchant_id,store_id,start_at,end_at,capacity,price_cent,created_at,updated_at)
SELECT DISTINCT m,s,t,t+interval '1 hour',cap,price,t-interval '1 day',t-interval '1 day'
FROM pg_temp.sim_order ON CONFLICT(store_id,start_at,end_at) DO NOTHING;

CREATE TEMP TABLE sim_booking ON COMMIT DROP AS
SELECT o.*,u.uid,sl.id slot_id,CASE WHEN card THEN c.cid END cid,
       CASE WHEN card THEN c.type ELSE 'TIME_FEE' END benefit,
       CASE WHEN state='CANCELLED' THEN booked+interval '4 minutes'
            WHEN state='NO_SHOW' THEN t+interval '65 minutes' ELSE departure END completed
FROM pg_temp.sim_order o JOIN pg_temp.sim_user u ON u.member=o.member
LEFT JOIN pg_temp.sim_card c ON c.member=o.member
JOIN store_slot sl ON sl.merchant_id=o.m AND sl.store_id=o.s AND sl.start_at=o.t AND sl.end_at=o.t+interval '1 hour'
  AND sl.status='OPEN' AND NOT sl.closed_by_rule AND sl.price_cent=o.price AND sl.capacity=o.cap;

INSERT INTO booking_order(id,merchant_id,store_id,user_id,slot_id,order_no,benefit_type,member_card_id,start_at,end_at,
 pay_deadline,base_amount_cent,overtime_price_cent,overtime_cap_cent,rule_snapshot,status,capacity_held,confirmed_at,
 cancel_stage,cancel_requested_at,cancelled_at,cancel_reason,no_show_check_at,created_at,updated_at)
SELECT oid_sim,m,s,uid,slot_id,tag||'O'||seq,benefit,cid,t,t+interval '1 hour',deadline,base,
 (rules->>'overtimePriceCent')::bigint,(rules->>'overtimeCapCent')::bigint,rules,state,false,booked+interval '30 seconds',
 CASE WHEN state='CANCELLED' THEN 'COMPLETED' ELSE 'NONE' END,
 CASE WHEN state='CANCELLED' THEN completed END,CASE WHEN state='CANCELLED' THEN completed END,
 CASE WHEN state='CANCELLED' THEN '行程调整' END,CASE WHEN state='NO_SHOW' THEN completed END,booked,completed
FROM pg_temp.sim_booking;

INSERT INTO business_event(merchant_id,event_type,target_type,target_id,user_id,actor_type,detail,occurred_at,created_at)
SELECT m,'SIMULATED_ORDER','ORDER',oid_sim,uid,'SYSTEM',jsonb_build_object('batch',tag,'status',state),completed,completed
FROM pg_temp.sim_booking;
INSERT INTO credit_event(merchant_id,user_id,order_id,business_key,score_delta,reason,occurred_at,created_at)
SELECT m,uid,oid_sim,'NO_SHOW:'||oid_sim,-10,'预约结束五分钟后仍无入场记录',completed,completed
FROM pg_temp.sim_booking WHERE state='NO_SHOW';
INSERT INTO card_ledger(merchant_id,user_id,member_card_id,order_id,business_key,kind,count_delta,reason,created_at)
SELECT m,uid,cid,oid_sim,tag||'D'||seq,CASE WHEN benefit='COUNT_CARD' THEN 'DEBIT' ELSE 'COVER' END,
 CASE WHEN benefit='COUNT_CARD' THEN -1 ELSE 0 END,'预约使用会员卡',booked+interval '30 seconds'
FROM pg_temp.sim_booking WHERE card;
INSERT INTO payment_record(id,merchant_id,user_id,payment_no,order_id,business_key,kind,channel,amount_cent,status,completed_at,created_at,updated_at)
SELECT pid,m,uid,tag||'P'||seq,oid_sim,tag||'P'||seq,'RECEIPT','MOCK',base,'SUCCEEDED',
 booked+interval '30 seconds',booked,booked+interval '30 seconds' FROM pg_temp.sim_booking WHERE base>0;
INSERT INTO payment_record(merchant_id,user_id,payment_no,order_id,refund_of_id,business_key,kind,channel,amount_cent,status,completed_at,created_at,updated_at)
SELECT m,uid,tag||'R'||seq,oid_sim,pid,tag||'R'||seq,'REFUND','MOCK',refund,'SUCCEEDED',completed,completed,completed
FROM pg_temp.sim_booking WHERE refund>0;

INSERT INTO visit_session(id,merchant_id,store_id,user_id,visit_no,entry_at,exit_at,entry_source,exit_source,authorized_end_at,last_order_id,status,created_at,updated_at)
SELECT vid,m,s,uid,tag||'V'||seq,arrival,departure,'OPEN_CONFIRMED','SELF_CONFIRM',t+interval '1 hour',oid_sim,'LEFT',arrival,departure
FROM pg_temp.sim_booking WHERE vid IS NOT NULL;
INSERT INTO visit_order(merchant_id,store_id,user_id,visit_id,order_id,used_from,used_to,created_at,updated_at)
SELECT m,s,uid,vid,oid_sim,arrival,least(departure,t+interval '1 hour'),arrival,departure FROM pg_temp.sim_booking WHERE vid IS NOT NULL;
INSERT INTO payment_record(merchant_id,user_id,payment_no,visit_id,business_key,kind,channel,amount_cent,status,completed_at,created_at,updated_at)
SELECT m,uid,tag||'T'||seq,vid,tag||'T'||seq,'RECEIPT','MOCK',overtime,'SUCCEEDED',departure,departure,departure
FROM pg_temp.sim_booking WHERE overtime>0;

WITH paid AS (
 INSERT INTO visit_settlement(merchant_id,store_id,user_id,visit_id,status,overtime_minutes,overtime_amount_cent,paid_cent,calculation_snapshot,created_at,updated_at)
 SELECT m,s,uid,vid,'SETTLED',minutes,overtime,overtime,
 jsonb_build_object('entryAt',arrival,'exitAt',departure,'authorizedEndAt',t+interval '1 hour','lastOrderId',oid_sim,
 'overtimePriceCent',rules->'overtimePriceCent','overtimeCapCent',rules->'overtimeCapCent','overtimeMinutes',minutes,
 'overtimeAmountCent',overtime,'rounding','CEIL_MINUTE','source','SELF_CONFIRM','status','SETTLED','lastOrderRule',rules,
 'basePricingMode',CASE WHEN card THEN 'CARD_ONLY' ELSE 'ACTUAL_MINUTE_V1' END,'baseQuoteAt',to_char(departure,'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
 'baseOrderCharges',CASE WHEN card THEN '[]'::jsonb ELSE jsonb_build_array(jsonb_build_object('orderId',oid_sim,
 'elapsedMs',billed*60000,'billedMinutes',billed,'prepaidCent',base,'usageCent',base-refund,'refundCent',refund)) END,
 'baseBilledMinutes',billed,'baseUsageCent',base-refund,'refundCent',refund,'baseRefundedCent',refund,
 'baseRefundStatus',CASE WHEN refund>0 THEN 'REFUNDED' ELSE 'NOT_APPLICABLE' END),departure,departure
 FROM pg_temp.sim_booking WHERE vid IS NOT NULL RETURNING *
)
INSERT INTO settlement_revision(merchant_id,store_id,user_id,settlement_id,version,total_due_cent,calculation_snapshot,reason,created_at)
SELECT merchant_id,store_id,user_id,id,version,overtime_amount_cent,calculation_snapshot,'结束锻炼自动结算',created_at FROM paid;
