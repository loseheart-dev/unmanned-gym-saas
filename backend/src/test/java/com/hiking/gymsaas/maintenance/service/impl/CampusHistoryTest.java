package com.hiking.gymsaas.maintenance.service.impl;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;

@EnabledIfEnvironmentVariable(named="MONO_TEST_PORT", matches="[0-9]{1,5}")
class CampusHistoryTest {
    @Test void freshInstallationCompletesThreeMonthsWithoutDuplicatingOrAdvancingTime() throws Exception {
        var ds=new DriverManagerDataSource("jdbc:postgresql://127.0.0.1:"+System.getenv("MONO_TEST_PORT")+
            "/mono_schedule?stringtype=unspecified","foundation_app",System.getenv("FOUNDATION_DB_PASSWORD"));
        var db=new JdbcTemplate(ds);
        var job=new CampusHistory(db,new HistoryPlanner(db),new HistoryWriter(db,new ObjectMapper().findAndRegisterModules()),
            new TransactionTemplate(new DataSourceTransactionManager(ds)));
        assertEquals(1788,n(db,"select count(*) from booking_order"));
        job.installOnce();
        int count=n(db,"select count(*) from booking_order");
        assertTrue(count>4800);
        assertEquals(0,n(db,"select count(*) from visit_session where exit_at>timestamp '2026-12-28 12:31:00'"));
        assertEquals(0,n(db,"select count(*) from payment_record where completed_at>timestamp '2026-12-28 12:31:00'"));
        job.installOnce();
        assertEquals(count,n(db,"select count(*) from booking_order"));
        assertEquals(90*3,n(db,"select count(distinct(store_id,(created_at+interval '8 hours')::date)) from booking_order"));
        assertEquals(0,n(db,"select count(*) from booking_order where created_at>timestamp '2026-12-28 12:31:00'"));
        assertEquals(0,n(db,"select count(*) from booking_order o join store_slot s on o.slot_id=s.id where o.order_no like 'SIM-%' and (o.capacity_held or o.created_at<s.created_at)"));
        assertEquals(0,n(db,"select count(*) from visit_session v left join visit_settlement s on s.visit_id=v.id where v.visit_no like 'SIM-%' and (s.id is null or s.status<>'SETTLED' or v.exit_at<v.entry_at)"));
        assertEquals(0,n(db,"select count(*) from member_card c where purchase_no like 'SIM-%' and remaining_count<>total_count+(select sum(count_delta) from card_ledger l where l.member_card_id=c.id)"));
        assertEquals(0,n(db,"select count(*) from simulator_delivery"));
        System.out.println("Verified order count through Dec 28: "+count);
    }
    private int n(JdbcTemplate db,String sql) { return db.queryForObject(sql,Integer.class); }
}
