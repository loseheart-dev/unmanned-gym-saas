package com.hiking.gymsaas.maintenance.service.impl;

import com.hiking.gymsaas.common.util.UtcTimes;
import com.hiking.gymsaas.maintenance.model.dto.Generate;
import java.time.*;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

// Only a newly installed classroom fixture carries this opt-in. No tenant is selected by request data.
@Component
@Profile("mock-demo & !prod & !production & !real & !bootstrap")
public class CampusHistory {
    private static final LocalDate FIRST=LocalDate.of(2026,9,30);
    private static final Instant CUTOFF=Instant.parse("2026-12-28T12:31:00Z");
    private final JdbcTemplate db;
    private final HistoryPlanner planner;
    private final HistoryWriter writer;
    private final TransactionTemplate tx;


    CampusHistory(JdbcTemplate db,HistoryPlanner planner,HistoryWriter writer,TransactionTemplate tx) {
        this.db=db;this.planner=planner;this.writer=writer;this.tx=tx;
    }
    record Site(long merchant,long store,int target) {}

    // One bounded import on installation, never a rolling simulation. A restart only checks the markers.
    public void installOnce() {
        var now=Instant.now();
        if(now.isAfter(CUTOFF)) now=CUTOFF;
        var sites=db.query("""
            SELECT s.merchant_id,s.id,CASE s.name WHEN '湖畔店' THEN 18 WHEN '大学城店' THEN 20 ELSE 22 END
            FROM mono_demo_history h JOIN store s ON h.merchant_id=s.merchant_id
            JOIN mono_data_owner a ON a.merchant_id=h.merchant_id
            WHERE h.batch='campus-2026-12-28' AND s.name IN ('湖畔店','大学城店','江南店') AND s.status='OPEN'
              AND EXISTS(SELECT FROM device d WHERE d.store_id=s.id AND d.merchant_id=s.merchant_id
                          AND d.provider='MOCK' AND d.provider_account_ref IN ('mono-campus-fixture-v1','mono-campus-fixture-v2'))
            ORDER BY s.id
            """,(r,i)->new Site(r.getLong(1),r.getLong(2),r.getInt(3)));

        var today=UtcTimes.businessDate(now);
        var cutoff=LocalDateTime.ofInstant(now,ZoneOffset.UTC);
        if(!today.isBefore(FIRST)) for(var site:sites) fill(site,FIRST,today,cutoff);
    }

    private void fill(Site site,LocalDate first,LocalDate last,LocalDateTime cutoff) {
        String marker="initial-history:"+site.store()+":"+first+":"+last+":"+site.target();
        tx.executeWithoutResult(status->{
            if(db.update("INSERT INTO mono_demo_history(merchant_id,batch) VALUES(?,?) ON CONFLICT DO NOTHING",
                    site.merchant(),marker)==0) return;
            var g=new Generate(first,last,site.store(),site.target(),20261228L);
            var plan=planner.plan(site.merchant(),g,cutoff,true);
            UUID batch=UUID.randomUUID();
            writer.write(site.merchant(),site.store(),batch,plan);
            db.update("INSERT INTO mono_demo_history(merchant_id,batch) VALUES(?,?)",site.merchant(),"SIM-"+batch);
        });
    }
}
