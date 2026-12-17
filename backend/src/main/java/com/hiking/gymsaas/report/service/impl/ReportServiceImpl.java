package com.hiking.gymsaas.report.service.impl;

import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.util.Ids;
import com.hiking.gymsaas.report.mapper.ReportMapper;
import com.hiking.gymsaas.report.model.dto.ReportRequests;
import com.hiking.gymsaas.report.model.vo.ReportViews;
import com.hiking.gymsaas.report.service.ReportRules;
import com.hiking.gymsaas.report.service.ReportService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * 报表实现（Q089–Q104）：按北京时间自然日聚合，现金全部 MOCK；
 * 日报/趋势/分时均从当前业务表实时汇总，15.3 只触发重算，不落不可变报表表。
 */
@Service
@Profile("!bootstrap")
public class ReportServiceImpl implements ReportService {
    private static final String TIMEZONE = "Asia/Shanghai";

    private final ReportMapper reports;
    private final IdempotencyService idempotency;

    public ReportServiceImpl(ReportMapper reports, IdempotencyService idempotency) {
        this.reports = reports;
        this.idempotency = idempotency;
    }

    @Override
    public ReportViews.Dashboard dashboard(String storeId) {
        long merchantId = CurrentIdentity.merchantId();
        Long store = parseStore(storeId);
        requireStore(merchantId, store);
        LocalDate today = ReportRules.today();
        LocalDateTime from = ReportRules.dayStartUtc(today);
        LocalDateTime to = ReportRules.dayEndUtc(today);
        Map<String, Object> pay = paymentSummary(merchantId, store, from, to);
        long net = num(pay, "receipt") - num(pay, "refund");
        return new ReportViews.Dashboard(reports.storeCount(merchantId, store),
                reports.inStoreCount(merchantId, store), reports.unknownOccupancyStoreCount(merchantId, store),
                reports.openReviewCount(merchantId, store), net, at(LocalDateTime.now(ZoneOffset.UTC)));
    }

    @Override
    public ReportViews.Daily daily(String date, String storeId) {
        long merchantId = CurrentIdentity.merchantId();
        Long store = parseStore(storeId);
        requireStore(merchantId, store);
        LocalDate day = ReportRules.parseDate(date);
        if (!ReportRules.notFuture(day)) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        return daily(merchantId, day, store);
    }

    @Override
    public IdempotencyService.Outcome<ReportViews.RefreshResult> refresh(ReportRequests.Refresh input,
                                                                         String key) {
        long merchantId = CurrentIdentity.merchantId();
        Long store = parseStore(input.storeId());
        requireStore(merchantId, store);
        LocalDate day = ReportRules.parseDate(input.date());
        if (!ReportRules.notFuture(day)) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        return idempotency.execute("refreshDailyReport", "POST", "/api/v1/admin/reports/daily/refresh", key,
                input, ReportViews.RefreshResult.class, () -> new IdempotencyService.Outcome<>(200,
                        new ReportViews.RefreshResult(daily(merchantId, day, store), true)));
    }

    @Override
    public ReportViews.Trends trends(String startDate, String endDate, String storeId) {
        long merchantId = CurrentIdentity.merchantId();
        Long store = parseStore(storeId);
        requireStore(merchantId, store);
        LocalDate start = ReportRules.parseDate(startDate);
        LocalDate end = ReportRules.parseDate(endDate);
        long days;
        try {
            days = ReportRules.trendDays(start, end);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        if (!ReportRules.notFuture(start) || !ReportRules.notFuture(end)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        List<ReportViews.Daily> items = new ArrayList<>();
        for (long i = 0; i < days; i++) items.add(daily(merchantId, start.plusDays(i), store));
        return new ReportViews.Trends(items);
    }

    @Override
    public ReportViews.Traffic traffic(String date, String storeId) {
        long merchantId = CurrentIdentity.merchantId();
        Long store = parseStore(storeId);
        if (store == null) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        requireStore(merchantId, store);
        LocalDate day = ReportRules.parseDate(date);
        LocalDateTime from = ReportRules.dayStartUtc(day);
        LocalDateTime to = ReportRules.dayEndUtc(day);
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        List<Map<String, Object>> visits = reports.trafficVisits(merchantId, store, from, to);
        List<ReportViews.Bucket> buckets = new ArrayList<>(24);
        for (int hour = 0; hour < 24; hour++) {
            LocalDateTime bucketStart = from.plusHours(hour);
            LocalDateTime bucketEnd = bucketStart.plusHours(1);
            long entered = 0;
            long minutes = 0;
            for (var visit : visits) {
                LocalDateTime entry = local(visit.get("entry_at"));
                LocalDateTime exit = local(visit.get("exit_at"));
                if (entry == null) continue;
                if (!entry.isBefore(bucketStart) && entry.isBefore(bucketEnd)) entered++;
                LocalDateTime effectiveExit = exit == null ? (now.isBefore(bucketEnd) ? now : bucketEnd) : exit;
                LocalDateTime overlapStart = entry.isAfter(bucketStart) ? entry : bucketStart;
                LocalDateTime overlapEnd = effectiveExit.isBefore(bucketEnd) ? effectiveExit : bucketEnd;
                if (overlapEnd.isAfter(overlapStart)) {
                    minutes += Duration.between(overlapStart, overlapEnd).toMinutes();
                }
            }
            buckets.add(new ReportViews.Bucket(at(bucketStart), at(bucketEnd), entered, minutes));
        }
        return new ReportViews.Traffic(day.toString(), buckets, at(now));
    }

    @Override
    public ReportViews.DeviceHealth deviceHealth(PageQuery page, String date, String storeId) {
        long merchantId = CurrentIdentity.merchantId();
        Long store = parseStore(storeId);
        requireStore(merchantId, store);
        LocalDate day = ReportRules.parseDate(date);
        if (!ReportRules.notFuture(day)) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        LocalDateTime from = ReportRules.dayStartUtc(day);
        LocalDateTime to = ReportRules.dayEndUtc(day);
        List<Map<String, Object>> devices = reports.devices(merchantId, store);
        List<ReportViews.DeviceHealthItem> all = new ArrayList<>();
        for (var device : devices) {
            long deviceId = ((Number) device.get("id")).longValue();
            String provider = String.valueOf(device.get("provider"));
            long offline = reports.deviceEventCount(deviceId, "OFFLINE", from, to);
            LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
            LocalDateTime until = now.isBefore(to) ? now : to;
            var spans = reports.healthSeconds(deviceId,from,until);
            long observed = num(spans,"observed");
            String onlineRate = ratio(num(spans,"online"),observed);
            String coverage = ratio(observed,Duration.between(from,until).toSeconds());
            all.add(new ReportViews.DeviceHealthItem(day.toString(), String.valueOf(deviceId), onlineRate, coverage,
                    offline, reports.deviceOperationCount(deviceId, "FAILED", from, to),
                    reports.deviceOperationCount(deviceId, "UNKNOWN", from, to),
                    reports.deviceEventCount(deviceId, "HUMAN_ALARM", from, to), provider));
        }
        int fromIndex = (int) Math.min(all.size(), (page.getPage() - 1) * page.getPageSize());
        int toIndex = (int) Math.min(all.size(), fromIndex + page.getPageSize());
        return new ReportViews.DeviceHealth(page.getPage(), page.getPageSize(), all.size(),
                all.subList(fromIndex, toIndex));
    }

    // ---------- 内部 ----------

    private ReportViews.Daily daily(long merchantId, LocalDate day, Long store) {
        LocalDateTime from = ReportRules.dayStartUtc(day);
        LocalDateTime to = ReportRules.dayEndUtc(day);
        Map<String, Object> pay = paymentSummary(merchantId, store, from, to);
        long receipt = num(pay, "receipt");
        long refund = num(pay, "refund");
        long paying = reports.payingOrderUnion(merchantId, store, from, to)
                + (store == null ? reports.payingCards(merchantId, from, to) : 0);
        Map<String, Object> visit = reports.visitStats(merchantId, store, from, to);
        long entered = num(visit, "entered");
        long newCustomers = reports.newCustomerCount(merchantId, store, from, to);
        var totals=reports.eventTotals(merchantId,store,from,to);
        return new ReportViews.Daily(day.toString(), TIMEZONE, receipt, refund, receipt - refund,
                num(pay, "booking_receipt"), num(pay, "card_receipt"), num(pay, "overtime_receipt"),
                reports.createdOrderCount(merchantId, store, from, to), paying,
                ReportRules.averageReceipt(receipt, paying), entered, newCustomers,
                Math.max(0, entered - newCustomers), num(visit, "visits"), num(visit, "used_minutes"),
                num(visit, "open_visits"), "MOCK", at(LocalDateTime.now(ZoneOffset.UTC)), (String)pay.get("channels"),
                reports.noShowCount(merchantId, store, from, to),
                reports.overdueVisitCount(merchantId, store, from, to),
                reports.resolvedCategoryCount(merchantId, store, "INFERRED_DEPARTURE", from, to),
                reports.createdCategoryCount(merchantId, store, "SUSPECTED_INTRUSION", from, to),
                reports.lowBatteryCount(merchantId, store, from, to),
                reports.noShowCustomers(merchantId,store,from,to),reports.failedOpens(merchantId,store,from,to),
                reports.channels(merchantId,store,from,to),num(totals,"offline"),num(totals,"alarms"));
    }

    private Map<String, Object> paymentSummary(long merchantId, Long store, LocalDateTime from,
                                               LocalDateTime to) {
        return store == null ? reports.paymentSummaryAll(merchantId, from, to)
                : reports.paymentSummaryStore(merchantId, store, from, to);
    }

    private Long parseStore(String storeId) {
        return storeId == null || storeId.isBlank() ? null : Ids.parse(storeId);
    }

    private void requireStore(long merchantId, Long storeId) {
        if (storeId != null && reports.storeExists(merchantId, storeId) == 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
    }

    private String ratio(long amount,long total) {
        return total <= 0 ? null : BigDecimal.valueOf(amount).divide(BigDecimal.valueOf(total),4,RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString();
    }

    private long num(Map<String, Object> row, String key) {
        Object value = row == null ? null : row.get(key);
        if (value == null) {
            Object upper = row == null ? null : row.get(key.toUpperCase());
            value = upper;
        }
        return value instanceof Number number ? number.longValue() : 0;
    }

    private LocalDateTime local(Object value) {
        if (value instanceof LocalDateTime localDateTime) return localDateTime;
        if (value instanceof Timestamp timestamp) return timestamp.toLocalDateTime();
        if (value instanceof OffsetDateTime offsetDateTime) {
            return offsetDateTime.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
        }
        return null;
    }

    private OffsetDateTime at(LocalDateTime utc) { return utc == null ? null : utc.atOffset(ZoneOffset.UTC); }
}
