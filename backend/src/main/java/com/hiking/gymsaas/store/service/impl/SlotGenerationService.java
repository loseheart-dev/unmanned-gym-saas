package com.hiking.gymsaas.store.service.impl;

import com.hiking.gymsaas.store.mapper.StoreSlotMapper;
import com.hiking.gymsaas.store.model.entity.Store;
import com.hiking.gymsaas.store.service.StoreRulePlanner;
import com.hiking.gymsaas.store.service.StoreRules;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * 时段生成（§4.14，并与 §4.10 规则应用共用）。
 *
 * 按北京时间营业窗口生成未来七个自然日的完整时段，保留已有手工覆盖。
 */
@Service
@Profile("!bootstrap")
public class SlotGenerationService {
    private final StoreSlotMapper slots;

    public SlotGenerationService(StoreSlotMapper slots) { this.slots = slots; }

    public int generate(Store store, LocalDateTime nowUtc) {
        int capacity = store.getCapacity() == null ? 0 : store.getCapacity();
        long price = store.getSlotPriceCent() == null ? 0 : store.getSlotPriceCent();
        int inserted = 0;
        for (var slot : future(store, nowUtc)) {
            inserted += slots.insertIgnore(store.getMerchantId(), store.getId(), slot.start(), slot.end(), capacity, price);
        }
        return inserted;
    }

    record Window(LocalDateTime start, LocalDateTime end) {}

    static java.util.List<Window> future(Store store, LocalDateTime nowUtc) {
        boolean is24h = Boolean.TRUE.equals(store.getIs24h());
        boolean endsNextDay = Boolean.TRUE.equals(store.getEndsNextDay());
        int minutes = store.getSlotMinutes() == null ? StoreRules.SLOT_MINUTES : store.getSlotMinutes();
        LocalDate today = StoreRulePlanner.business(nowUtc).toLocalDate();
        var plan = new java.util.ArrayList<Window>();
        for (int offset = endsNextDay ? -1 : 0; offset < StoreRules.BOOKING_DAYS; offset++) {
            LocalDate date = today.plusDays(offset);
            for (LocalDateTime businessStart : StoreRulePlanner.starts(store.getOpenTime(), store.getCloseTime(),
                    is24h, endsNextDay, date, minutes)) {
                if (!businessStart.toLocalDate().isBefore(today.plusDays(StoreRules.BOOKING_DAYS))) continue;
                LocalDateTime startUtc = businessStart.atZone(com.hiking.gymsaas.common.util.UtcTimes.BUSINESS_ZONE)
                        .withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
                LocalDateTime endUtc = businessStart.plusMinutes(minutes)
                        .atZone(com.hiking.gymsaas.common.util.UtcTimes.BUSINESS_ZONE)
                        .withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
                if (!startUtc.isAfter(nowUtc)) continue;
                plan.add(new Window(startUtc,endUtc));
            }
        }
        return plan;
    }
}
