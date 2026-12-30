package com.hiking.gymsaas.maintenance.service.impl;

import com.fasterxml.jackson.databind.*;
import com.hiking.gymsaas.common.exception.*;
import com.hiking.gymsaas.common.security.Identity;
import com.hiking.gymsaas.common.util.*;
import com.hiking.gymsaas.maintenance.mapper.DemoDataRepository;
import com.hiking.gymsaas.maintenance.model.dto.Generate;
import com.hiking.gymsaas.maintenance.model.vo.Generation;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("!bootstrap")
public class GenerationService {
    private final DemoDataService access;
    private final DemoDataRepository batches;
    private final HistoryPlanner planner;
    private final HistoryWriter writer;
    private final JdbcTemplate db;
    private final ObjectMapper json;

    public GenerationService(DemoDataService access, DemoDataRepository batches, HistoryPlanner planner,
            HistoryWriter writer, JdbcTemplate db,ObjectMapper mapper) {
        this.access=access; this.batches=batches; this.planner=planner; this.writer=writer; this.db=db;
        this.json=mapper.copy().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    record Ticket(String kind,String requestKey,Generate input,LocalDateTime cutoff,String digest,Generation preview) {}
    record Stored(Ticket ticket,boolean applied,boolean expired) {}

    private String encode(Object object) {
        try {return json.writeValueAsString(object);}
        catch(java.io.IOException e){throw new IllegalStateException(e);}
    }
    private Stored decode(String value,boolean applied,boolean expired) {
        try {return new Stored(json.readValue(value,Ticket.class),applied,expired);}
        catch(java.io.IOException e){throw new IllegalStateException(e);}
    }
    private Stored find(Identity actor,UUID id,boolean lock) {
        var rows=db.query("""
            SELECT changes::text, applied_at IS NOT NULL,created_at < clock_timestamp()-interval '15 minutes'
            FROM mono_import_batch WHERE batch_id=? AND merchant_id=? AND admin_id=? AND changes->>'kind'='generate-v1'
            """+(lock?" FOR UPDATE":""),(r,i)->decode(r.getString(1),r.getBoolean(2),r.getBoolean(3)),
                id,actor.merchantId(),actor.id());
        if(rows.isEmpty()) throw new BusinessException(ErrorCode.NOT_FOUND);
        return rows.getFirst();
    }
    private Generation result(Stored batch) {
        var p=batch.ticket().preview();
        if(!batch.applied() && batch.expired()) throw new BusinessException(ErrorCode.PREVIEW_STALE);
        return new Generation(p.batchId(),batch.applied(),p.storeId(),p.days());
    }

    @Transactional(readOnly=true)
    public Generation status(UUID id) {return result(find(access.owner(),id,false));}

    @Transactional
    public Generation preview(Generate g) {
        var a=access.owner();
        var now=Instant.now();
        long days=ChronoUnit.DAYS.between(g.startDate(),g.endDate());
        if(days<0 || days>=90 || g.endDate().isAfter(UtcTimes.businessDate(now)))
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        String key=Hashes.sha256(encode(g));
        var done=db.query("""
            SELECT changes::text FROM mono_import_batch WHERE merchant_id=? AND admin_id=? AND applied_at IS NOT NULL
             AND changes->>'kind'='generate-v1' AND changes->>'requestKey'=? LIMIT 1
            """,(r,i)->decode(r.getString(1),true,false),a.merchantId(),a.id(),key);
        if(!done.isEmpty()) return result(done.getFirst());
        var cutoff=LocalDateTime.ofInstant(now,ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS);
        var plan=planner.plan(a.merchantId(),g,cutoff,false);
        var preview=new Generation(UUID.randomUUID(),false,g.storeId(),plan.days());
        var ticket=new Ticket("generate-v1",key,g,cutoff,Hashes.sha256(encode(plan)),preview);
        batches.stage(a,preview.batchId(),encode(ticket));
        return preview;
    }

    @Transactional
    public Generation apply(UUID id) {
        var actor=access.owner();
        var stored=find(actor,id,true);
        var preview=result(stored);
        if(stored.applied()) return preview;
        var ticket=stored.ticket();
        var plan=planner.plan(actor.merchantId(),ticket.input(),ticket.cutoff(),true);
        if(!Hashes.sha256(encode(plan)).equals(ticket.digest()) || find(actor,id,false).expired())
            throw new BusinessException(ErrorCode.PREVIEW_STALE);
        writer.write(actor.merchantId(),preview.storeId(),id,plan);
        db.update("INSERT INTO mono_demo_history(merchant_id,batch) VALUES(?,?)",actor.merchantId(),"SIM-"+id);
        batches.finish(actor,id);
        return new Generation(id,true,preview.storeId(),preview.days());
    }
}
