package com.hiking.gymsaas.maintenance.mapper;

import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.security.Identity;
import com.hiking.gymsaas.maintenance.model.dto.Edit;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@Profile("!bootstrap")
public class DemoDataRepository {
    private final JdbcTemplate db;
    public DemoDataRepository(JdbcTemplate db) { this.db = db; }


    public boolean isOwner(Identity a) {
        return Boolean.TRUE.equals(db.queryForObject("""
            SELECT EXISTS (SELECT FROM mono_data_owner o JOIN admin_user a
              ON a.id=o.admin_id AND a.merchant_id=o.merchant_id
              WHERE o.admin_id=? AND o.merchant_id=? AND a.status='ACTIVE'
              AND a.removed_at IS NULL AND a.store_scope IS NULL AND a.token_version=?)
            """,Boolean.class,a.id(),a.merchantId(),a.tokenVersion()));
    }

    // This fixed catalogue is the only source of SQL identifiers and casts.
    private record Table(String title, String pk, String scope, Map<String,String> types) {}
    private static final Map<String,Table> TABLES=new LinkedHashMap<>();
    private static void table(String name,String title,String pk,String scope,String definition) {
        var types=new LinkedHashMap<String,String>();
        for (var col:definition.split(" ")) {
            var pair=col.split(":");
            types.put(pair[0],pair[1]);
        }
        TABLES.put(name,new Table(title,pk,scope,types));
    }
    static {
        table("store","门店","id","t.merchant_id=?","name:varchar address:varchar latitude:numeric longitude:numeric description:text images:jsonb open_time:time close_time:time is_24h:bool ends_next_day:bool capacity:int4 slot_price_cent:int8 overtime_price_cent:int8 overtime_cap_cent:int8 capacity_schedule:jsonb status:varchar admission_paused:bool pause_reason:varchar light_mode:varchar light_generation:int8 message_health:varchar last_human_alarm_at:timestamp last_message_observed_at:timestamp observation_since:timestamp created_at:timestamp service_phone:varchar");
        table("store_slot","营业时段","id","t.merchant_id=?","start_at:timestamp end_at:timestamp capacity:int4 reserved_count:int4 price_cent:int8 status:varchar closed_by_rule:bool created_at:timestamp");
        table("customer_user","会员资料","id","(select array_agg(c.merchant_id) from merchant_customer c where c.user_id=t.id)=ARRAY[?]::bigint[]","nickname:varchar profile_skipped:bool status:varchar created_at:timestamp");
        table("merchant_customer","会员关系","id","t.merchant_id=?","blocked:bool block_reason:varchar credit_score:int4 booking_restricted_until:timestamp created_at:timestamp");
        table("card_product","卡种","id","t.merchant_id=?","name:varchar card_type:varchar total_count:int4 price_cent:int8 status:varchar created_at:timestamp");
        table("member_card","会员卡","id","t.merchant_id=?","purchase_no:varchar card_type:varchar product_snapshot:jsonb purchase_amount_cent:int8 total_count:int4 remaining_count:int4 valid_from:timestamp valid_to:timestamp status:varchar refund_requested_at:timestamp freeze_reason:varchar created_at:timestamp");
        table("card_ledger","卡权益流水","id","t.merchant_id=?","business_key:varchar kind:varchar count_delta:int4 reason:varchar created_at:timestamp");
        table("booking_order","预约订单","id","t.merchant_id=?","order_no:varchar benefit_type:varchar start_at:timestamp end_at:timestamp pay_deadline:timestamp base_amount_cent:int8 overtime_price_cent:int8 overtime_cap_cent:int8 rule_snapshot:jsonb status:varchar capacity_held:bool confirmed_at:timestamp cancel_stage:varchar cancel_requested_at:timestamp cancelled_at:timestamp cancel_reason:varchar no_show_check_at:timestamp review_required:bool created_at:timestamp manual_cancel:bool");
        table("visit_session","入场记录","id","t.merchant_id=?","visit_no:varchar entry_at:timestamp exit_at:timestamp entry_source:varchar exit_source:varchar authorized_end_at:timestamp status:varchar review_required:bool created_at:timestamp");
        table("visit_order","到店订单","id","t.merchant_id=?","used_from:timestamp used_to:timestamp voided_at:timestamp created_at:timestamp");
        table("visit_settlement","结算","id","t.merchant_id=?","version:int8 status:varchar overtime_minutes:int4 overtime_amount_cent:int8 adjustment_cent:int8 paid_cent:int8 calculation_snapshot:jsonb created_at:timestamp");
        table("settlement_revision","结算修订","id","t.merchant_id=?","version:int8 total_due_cent:int8 calculation_snapshot:jsonb reason:varchar created_at:timestamp");
        table("payment_record","支付与退款","id","t.merchant_id=?","payment_no:varchar business_key:varchar kind:varchar channel:varchar amount_cent:int8 status:varchar completed_at:timestamp failure_reason:varchar created_at:timestamp");
        table("wallet_account","钱包余额","user_id","(select array_agg(c.merchant_id) from merchant_customer c where c.user_id=t.user_id)=ARRAY[?]::bigint[]","balance_cent:int8 created_at:timestamp");
        table("wallet_ledger","钱包流水","id","(select array_agg(c.merchant_id) from merchant_customer c where c.user_id=t.user_id)=ARRAY[?]::bigint[]","kind:varchar delta_cent:int8 balance_after_cent:int8 business_key:varchar created_at:timestamp");
        table("credit_event","会员信用","id","t.merchant_id=?","business_key:varchar score_delta:int4 reason:varchar occurred_at:timestamp created_at:timestamp");
        table("merchant_credit_event","商家信用","id","t.merchant_id=?","business_key:varchar type:varchar score_delta:int4 reason:varchar occurred_at:timestamp");
        table("member_message","会员消息","id","t.merchant_id=?","title:varchar content:varchar created_at:timestamp");
        table("review_task","审核工单","id","t.merchant_id=?","category:varchar business_key:varchar status:varchar evidence:jsonb resolution:varchar resolved_at:timestamp created_at:timestamp");
        table("task_history","工单记录","id","t.merchant_id=?","action_name:varchar content:varchar visible:bool created_at:timestamp");
        table("service_case","客服反馈","task_id","t.merchant_id=?","description:varchar");
        table("device","设备","id","t.merchant_id=?","name:varchar device_type:varchar direction:varchar model:varchar channel_no:int4 status:varchar online_status:varchar battery_percent:int4 observed_at:timestamp mock_scenario:varchar created_at:timestamp");
        table("device_event","设备事件","id","t.merchant_id=?","dedup_key:varchar event_type:varchar occurred_at:timestamp received_at:timestamp processed_at:timestamp error_message:varchar created_at:timestamp");
        table("device_operation","设备操作记录","id","t.merchant_id=?","operation_no:varchar business_key:varchar accepted_at:timestamp executed_at:timestamp received_at:timestamp error_code:varchar error_message:varchar created_at:timestamp");
        table("merchant","商家","id","t.id=?","name:varchar status:varchar created_at:timestamp");
        table("simulator_pass","模拟通行记录","id","exists(select from device d where d.id=t.device_id and d.merchant_id=?)","state:varchar used_at:timestamp");
        table("simulator_delivery","模拟投递记录","id","exists(select from device d where d.id=t.device_id and d.merchant_id=?)","dedup_key:varchar created_at:timestamptz");

    }
    public Map<String,String> catalog() {
        var result=new LinkedHashMap<String,String>();
        TABLES.forEach((k,t)->result.put(k,t.title()));
        return result;
    }
    private Table lookup(String name) {
        var t=TABLES.get(name);
        if(t==null) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        return t;
    }

    public List<Edit> rows(long merchant,String name,long after,Long id) {
        var table=lookup(name);
        String cols=String.join(",",table.types().keySet().stream().map(c->"t."+c+"::text").toList());
        String query="SELECT t."+table.pk()+","+cols+" FROM "+name+" t WHERE "+table.scope()
                +" AND t."+table.pk()+(id==null?">? ORDER BY t."+table.pk()+" LIMIT 10":"=?");
        return db.query(query,rs->{
            var out=new ArrayList<Edit>();
            while(rs.next()) {
                int index=2;
                for(String field:table.types().keySet()) {
                    String v=rs.getString(index++);
                    out.add(new Edit(name+"."+field,rs.getLong(1),v,v));
                }
            }
            return out;
        },merchant,id==null?after:id);
    }

    public void validateField(Edit e) {
        int dot=e.field().indexOf('.');
        if(dot<1) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        var table=lookup(e.field().substring(0,dot));
        if(!table.types().containsKey(e.field().substring(dot+1))) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }

    public void apply(long merchant,List<Edit> edits) {
        var groups=new TreeMap<String,List<Edit>>();
        for (var e:edits) {
            validateField(e);
            int dot=e.field().indexOf('.');
            groups.computeIfAbsent(e.field().substring(0,dot)+":"+e.id(),key->new ArrayList<>()).add(e);
        }
        for (var group:groups.values()) {
            Edit first=group.getFirst();
            String name=first.field().substring(0,first.field().indexOf('.'));
            Table t=lookup(name);
            var args=new ArrayList<Object>();
            var sets=new StringJoiner(",");
            var condition=new StringBuilder(t.scope()+" AND t."+t.pk()+"=?");
            for (Edit e:group) {
                String col=e.field().substring(name.length()+1);
                sets.add(col+"=CAST(? AS "+t.types().get(col)+")");
                args.add(e.value());
            }
            args.add(merchant); args.add(first.id());
            for (Edit e:group) {
                String col=e.field().substring(name.length()+1);
                condition.append(" AND t.").append(col).append("::text IS NOT DISTINCT FROM ?::text");
                args.add(e.original());
            }
            int n=db.update("UPDATE "+name+" t SET "+sets+" WHERE "+condition,args.toArray());
            if(n!=1) throw new BusinessException(ErrorCode.PREVIEW_STALE);
        }
    }

    public void stage(Identity a, UUID id, String changes) {
        db.update("DELETE FROM mono_import_batch WHERE merchant_id=? AND admin_id=? AND applied_at IS NULL AND created_at < now()-interval '15 minutes'",a.merchantId(),a.id());
        db.update("INSERT INTO mono_import_batch(batch_id,merchant_id,admin_id,changes) VALUES (?,?,?,?::jsonb)",id,a.merchantId(),a.id(),changes);
    }

    public record Batch(String json, boolean applied, boolean expired) {}
    public Batch lock(Identity a, UUID id) {
        var rows=db.query("""
            SELECT changes::text, applied_at IS NOT NULL, created_at < now()-interval '15 minutes'
            FROM mono_import_batch WHERE batch_id=? AND merchant_id=? AND admin_id=? AND jsonb_typeof(changes)='array' FOR UPDATE
            """,(r,i)->new Batch(r.getString(1),r.getBoolean(2),r.getBoolean(3)),id,a.merchantId(),a.id());
        if (rows.isEmpty()) throw new BusinessException(ErrorCode.NOT_FOUND);
        return rows.getFirst();
    }

    public void finish(Identity a, UUID id) {
        db.update("UPDATE mono_import_batch SET applied_at=now() WHERE batch_id=? AND merchant_id=? AND admin_id=?",id,a.merchantId(),a.id());
    }
}
