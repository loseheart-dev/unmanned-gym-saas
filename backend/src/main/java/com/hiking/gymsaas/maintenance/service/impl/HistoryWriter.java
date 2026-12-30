package com.hiking.gymsaas.maintenance.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hiking.gymsaas.common.exception.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Profile("!bootstrap")
class HistoryWriter {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final String sql;
    HistoryWriter(JdbcTemplate db, ObjectMapper mapper) throws java.io.IOException {
        this.db=db;
        json=mapper.copy().disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        sql=new ClassPathResource("history-write.sql").getContentAsString(StandardCharsets.UTF_8);
    }

    void write(long merchant,long store,UUID id,HistoryPlanner.Plan plan) {
        if(plan.rows().isEmpty()) return;
        String tag="SIM-"+id+"-";
        // Only static SQL is executed. All batch data travels as bound parameters.
        db.execute("""
            CREATE TEMP TABLE mono_input ON COMMIT DROP AS
            SELECT 0::bigint m,0::bigint s,''::text tag,'{}'::jsonb rules,'[]'::jsonb orders,'[]'::jsonb sales
            WITH NO DATA
            """);
        try {
            db.update("INSERT INTO pg_temp.mono_input VALUES(?,?,?,?::jsonb,?::jsonb,?::jsonb)",merchant,store,tag,
                json.writeValueAsString(plan.rules()),json.writeValueAsString(plan.rows()),json.writeValueAsString(plan.sales()));
        } catch (java.io.IOException e) {throw new IllegalStateException(e);}
        db.execute(sql);
        var summary=db.queryForMap("""
            SELECT count(*) n,coalesce(sum(amount_cent) FILTER (WHERE kind='RECEIPT'),0) receipts,
                   coalesce(sum(amount_cent) FILTER (WHERE kind='REFUND'),0) refunds
            FROM payment_record WHERE merchant_id=? AND payment_no LIKE ?
            """,merchant,tag+"%");
        if(db.queryForObject("SELECT count(*) FROM booking_order WHERE merchant_id=? AND store_id=? AND order_no LIKE ?",
                Integer.class,merchant,store,tag+"%")!=plan.rows().size()
            || ((Number)summary.get("n")).longValue()!=plan.days().stream().mapToLong(d->d.payments()).sum()
            || ((Number)summary.get("receipts")).longValue()!=plan.days().stream().mapToLong(d->d.receiptCent()).sum()
            || ((Number)summary.get("refunds")).longValue()!=plan.days().stream().mapToLong(d->d.refundCent()).sum())
            throw new BusinessException(ErrorCode.PREVIEW_STALE);
    }
}
