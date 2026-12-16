package com.hiking.gymsaas.gap.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.hiking.gymsaas.account.model.entity.Merchant;
import com.hiking.gymsaas.account.service.MerchantRules;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.util.Ids;
import com.hiking.gymsaas.common.web.ConfigurationEtags;
import com.hiking.gymsaas.gap.mapper.GapMapper;
import com.hiking.gymsaas.gap.model.dto.GapRequests;
import com.hiking.gymsaas.gap.model.vo.GapViews;
import com.hiking.gymsaas.gap.service.GapRules;
import com.hiking.gymsaas.gap.service.OccupancySamples;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import com.hiking.gymsaas.gap.service.GapService;
import com.hiking.gymsaas.operation.service.AuditService;
import com.hiking.gymsaas.store.model.entity.Store;
import com.hiking.gymsaas.store.model.entity.StoreSlot;
import com.hiking.gymsaas.store.service.StoreRules;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service
@Profile("!bootstrap")
public class GapServiceImpl implements GapService {
    private static final ZoneId BEIJING = ZoneId.of(GapRules.TIMEZONE);
    private final GapMapper gaps;
    private final IdempotencyService idempotency;
    private final AuditService audit;
    private final ObjectMapper json;

    public GapServiceImpl(GapMapper gaps, IdempotencyService idempotency, AuditService audit, ObjectMapper json) {
        this.gaps = gaps;
        this.idempotency = idempotency;
        this.audit = audit;
        this.json = json;
    }

    // ---------- 20.9 小时容量模板 ----------

    @Override
    public IdempotencyService.Outcome<GapViews.CapacitySchedule> capacitySchedule(String storeId,
            GapRequests.CapacitySchedule input, String ifMatch, String key) {
        long id = Ids.parse(storeId);
        Map<Integer, Integer> normalized = normalize(input.hours());
        var body = Map.of("hours", normalized, "reason", input.reason(),
                "ifMatch", ifMatch == null ? "" : ifMatch);
        return idempotency.execute("putCapacitySchedule", "PUT",
                "/api/v1/admin/stores/" + id + "/capacity-schedule", key, body,
                GapViews.CapacitySchedule.class, () -> {
                    if (ifMatch == null || ifMatch.isBlank()) {
                        throw new BusinessException(ErrorCode.PRECONDITION_REQUIRED);
                    }
                    long merchantId = CurrentIdentity.merchantId();
                    var store = gaps.lockStore(id, merchantId);
                    if (store == null) throw new BusinessException(ErrorCode.NOT_FOUND);
                    if (!StoreRules.etag(store).equals(ifMatch)) {
                        throw new BusinessException(ErrorCode.ETAG_MISMATCH);
                    }
                    LocalDateTime now = gaps.now();
                    int updated = 0;
                    int preserved = 0;
                    List<StoreSlot> slots = gaps.futureSlots(id, now);
                    for (StoreSlot slot : slots) {
                        boolean controlled = slot.getReservedCount() == 0
                                && gaps.ordersForSlot(slot.getId()) == 0
                                && ("OPEN".equals(slot.getStatus())
                                        || Boolean.TRUE.equals(slot.getClosedByRule()));
                        if (!controlled) {
                            preserved++;
                            continue;
                        }
                        int hour = GapRules.beijingHour(slot.getStartAt());
                        Integer target = normalized.get(hour);
                        int defaultCapacity = store.getCapacity() == null ? 0 : store.getCapacity();
                        int capacity = target != null ? target : defaultCapacity;
                        int rows;
                        if (capacity <= 0) {
                            int keep = slot.getCapacity() != null && slot.getCapacity() > 0
                                    ? slot.getCapacity() : Math.max(1, defaultCapacity);
                            rows = gaps.updateSlot(slot.getId(), keep, "CLOSED", 1);
                        } else {
                            rows = gaps.updateSlot(slot.getId(), capacity, "OPEN", 0);
                        }
                        if (rows == 1) updated++;
                    }
                    ArrayNode canonical = GapRules.canonical(json, normalized);
                    if (gaps.updateSchedule(id, merchantId, canonical.toString()) != 1) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    gaps.auditCapacity(merchantId, id, CurrentIdentity.admin().id(), input.reason(),
                            json.valueToTree(Map.of("hours", canonical, "updatedUnsoldSlotCount", updated,
                                    "preservedSlotCount", preserved)).toString(), now);
                    return new IdempotencyService.Outcome<>(200, view(gaps.store(id, merchantId),
                            normalized, updated, preserved));
                });
    }

    // ---------- 20.10 历史逐小时在场 ----------

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public GapViews.Occupancy occupancy(String date, String storeId, Integer startHour,
                                        Integer endHourExclusive, PageQuery query) {
        long merchantId = CurrentIdentity.merchantId();
        LocalDate day;
        try {
            day = LocalDate.parse(date);
        } catch (RuntimeException ex) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        Long store = storeId == null || storeId.isBlank() ? null : Ids.parse(storeId);
        int fromHour = startHour == null ? 0 : startHour;
        int toHour = endHourExclusive == null ? 24 : endHourExclusive;
        if (fromHour < 0 || fromHour > 23 || toHour < 1 || toHour > 24 || fromHour >= toHour) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        LocalDateTime asOf = gaps.now();
        LocalDate today = asOf.atOffset(ZoneOffset.UTC).atZoneSameInstant(BEIJING).toLocalDate();
        if (day.isAfter(today)) throw new BusinessException(ErrorCode.VALIDATION_ERROR);

        var page = query.toPage();
        long total;
        List<Map<String, Object>> stores;
        if (store != null) {
            if (gaps.store(store, merchantId) == null) throw new BusinessException(ErrorCode.NOT_FOUND);
            total = 1;
            stores = List.of(Map.of("id", store, "name", gaps.store(store, merchantId).getName()));
        } else {
            total = gaps.storeCount(merchantId);
            long offset = (Math.max(1, page.getCurrent()) - 1) * page.getSize();
            stores = gaps.stores(merchantId, offset, page.getSize());
        }
        List<GapViews.OccupancyStore> items = new ArrayList<>();
        for (Map<String, Object> row : stores) {
            long sid = ((Number) row.get("id")).longValue();
            String name = String.valueOf(row.get("name"));
            var from = GapRules.beijingHourStartUtc(day, fromHour);
            var to = from.plusHours(toHour - fromHour);
            var buckets = OccupancySamples.hourly(from, toHour - fromHour, asOf,
                    gaps.healthHistory(merchantId, sid, from, to), gaps.visitHistory(merchantId, sid, from, to));
            items.add(new GapViews.OccupancyStore(String.valueOf(sid), name, buckets));
        }
        return new GapViews.Occupancy(day.toString(), GapRules.TIMEZONE, 5, GapRules.at(asOf),
                page.getCurrent(), page.getSize(), total, items);
    }

    // ---------- 20.16 商家关停 ----------

    @Override
    public IdempotencyService.Outcome<GapViews.MerchantStatus> disableMerchant(GapRequests.MerchantDisable input,
                                                                               String ifMatch, String key) {
        var body = Map.of("status", input.status(), "confirmation", input.confirmation(),
                "reason", input.reason(), "ifMatch", ifMatch == null ? "" : ifMatch);
        return idempotency.execute("disableMerchant", "PUT", "/api/v1/admin/merchant/status", key, body,
                GapViews.MerchantStatus.class, () -> {
                    if (ifMatch == null || ifMatch.isBlank()) {
                        throw new BusinessException(ErrorCode.PRECONDITION_REQUIRED);
                    }
                    long merchantId = CurrentIdentity.merchantId();
                    Merchant merchant = gaps.lockMerchant(merchantId);
                    if (merchant == null) throw new BusinessException(ErrorCode.NOT_FOUND);
                    ConfigurationEtags.requireMatch(ifMatch, MerchantRules.etag(merchant));
                    LocalDateTime now = gaps.now();
                    if ("ACTIVE".equals(merchant.getStatus())) {
                        if (gaps.disableMerchant(merchantId) != 1) {
                            throw new BusinessException(ErrorCode.STATE_CONFLICT);
                        }
                        audit.append(merchantId, "MERCHANT_DISABLED", "MERCHANT", merchantId, input.reason(),
                                Map.of("summary", "商家关停", "cleanupStatus", "QUEUED"));
                        String businessKey = "MERCHANT_DISABLE:" + merchantId;
                        if (gaps.cleanupTaskCount(merchantId, businessKey) == 0) {
                            gaps.insertCleanupTask(merchantId, businessKey,
                                    json.valueToTree(Map.of("reason", input.reason(),
                                            "cleanupStatus", "QUEUED")).toString());
                        }
                    }
                    Merchant reloaded = gaps.lockMerchant(merchantId);
                    LocalDateTime disabledAt = reloaded.getUpdatedAt() == null ? now : reloaded.getUpdatedAt();
                    return new IdempotencyService.Outcome<>(202, new GapViews.MerchantStatus(
                            String.valueOf(merchantId), reloaded.getStatus(), GapRules.at(disabledAt),
                            true, "QUEUED", MerchantRules.etag(reloaded)));
                });
    }

    // ---------- 内部 ----------

    private GapViews.CapacitySchedule view(Store store, Map<Integer, Integer> hours, int updated,
                                           int preserved) {
        List<GapViews.CapacityHour> rows = hours.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> new GapViews.CapacityHour(entry.getKey(), entry.getValue()))
                .toList();
        return new GapViews.CapacitySchedule(String.valueOf(store.getId()), GapRules.TIMEZONE, rows,
                updated, preserved, StoreRules.etag(store));
    }

    private Map<Integer, Integer> normalize(List<GapRequests.CapacityHour> hours) {
        JsonNode node = json.valueToTree(hours == null ? List.of() : hours);
        try {
            return GapRules.normalizeHours(json, node);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }
}
