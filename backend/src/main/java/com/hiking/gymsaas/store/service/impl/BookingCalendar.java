package com.hiking.gymsaas.store.service.impl;

import com.hiking.gymsaas.store.model.entity.Store;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Refill the rolling booking window. Manual closures and per-slot prices always win. */
@Service
@Profile("!bootstrap")
@RequiredArgsConstructor
public class BookingCalendar {
    private final JdbcTemplate db;
    private final TransactionTemplate transactions;

    public void refill() {
        var ids=db.queryForList("""
            SELECT s.id FROM store s JOIN merchant m ON s.merchant_id=m.id
            WHERE s.status='OPEN' AND m.status='ACTIVE' ORDER BY s.id
            """,Long.class);
        for (long id:ids) transactions.executeWithoutResult(tx->fill(id));
    }

    private void fill(long id) {
        var rows=db.query("""
            SELECT s.merchant_id,s.id,s.open_time,s.close_time,s.is_24h,s.ends_next_day,s.slot_minutes,s.capacity,s.slot_price_cent
            FROM store s JOIN merchant m ON m.id=s.merchant_id
            WHERE s.id=? AND s.status='OPEN' AND m.status='ACTIVE' FOR SHARE OF s
            """,(rs,i)->{
                var store=new Store();
                store.setMerchantId(rs.getLong(1));store.setId(rs.getLong(2));
                store.setOpenTime(rs.getObject(3,LocalTime.class));store.setCloseTime(rs.getObject(4,LocalTime.class));
                store.setIs24h(rs.getBoolean(5));store.setEndsNextDay(rs.getBoolean(6));
                store.setSlotMinutes(rs.getInt(7));store.setCapacity(rs.getInt(8));store.setSlotPriceCent(rs.getLong(9));
                return store;
            },id);
        if (rows.isEmpty()) return;
        var store=rows.getFirst();
        var now=LocalDateTime.now(ZoneOffset.UTC);
        var existing=new java.util.HashSet<>(db.query("""
            SELECT start_at,end_at FROM store_slot WHERE merchant_id=? AND store_id=?
            AND start_at>? AND start_at<=?::timestamp+INTERVAL '7 days'
            """,(rs,i)->new SlotGenerationService.Window(rs.getObject(1,LocalDateTime.class),
                rs.getObject(2,LocalDateTime.class)),store.getMerchantId(),id,now,now));
        List<Object[]> missing=SlotGenerationService.future(store,now).stream().filter(slot->!existing.contains(slot))
                .map(slot->new Object[]{store.getMerchantId(),id,slot.start(),slot.end(),store.getCapacity(),store.getSlotPriceCent()})
                .toList();
        if (!missing.isEmpty()) db.batchUpdate("""
            INSERT INTO store_slot(merchant_id,store_id,start_at,end_at,capacity,price_cent)
            VALUES(?,?,?,?,?,?) ON CONFLICT (store_id,start_at,end_at) DO NOTHING
            """,missing);
    }
}
