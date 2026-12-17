package com.hiking.gymsaas.report.model.vo;

import java.time.OffsetDateTime;
import java.util.List;

/** §15.1–§15.6 运营看板与报表视图。 */
public final class ReportViews {
    private ReportViews() { }

    public record Dashboard(long storeCount, long confirmedInStoreCount, long unknownOccupancyStoreCount,
                            long openReviewCount, long todayNetReceiptCent, OffsetDateTime asOf) { }

    public record Daily(String date, String timezone, long receiptCent, long refundCent, long netReceiptCent,
                        long bookingReceiptCent, long cardReceiptCent, long overtimeReceiptCent,
                        long createdOrderCount, long payingOrderCount, Long averageOrderReceiptCent,
                        long enteredCustomerCount, long newCustomerCount, long returningCustomerCount,
                        long visitCount, long usedMinutes, long openVisitCount, String provider,
                        OffsetDateTime updatedAt, String paymentChannel, long noShowOrderCount,
                        long overdueVisitCount, long inferredDepartureCount, long suspectedIntrusionCount,
                        Long lowBatteryEventCount, long noShowCustomerCount, long openFailureCount,
                        List<Channel> paymentsByChannel, long offlineCount, long alarmCount) { }

    public record Channel(String channel,long receiptCent,long refundCent,long netReceiptCent) { }

    public record RefreshResult(Daily summary, boolean refreshed) { }

    public record Trends(List<Daily> items) { }

    public record Bucket(OffsetDateTime startAt, OffsetDateTime endAt, long enteredCount, long usedMinutes) { }

    public record Traffic(String date, List<Bucket> buckets, OffsetDateTime updatedAt) { }

    public record DeviceHealth(long page, long pageSize, long total, List<DeviceHealthItem> items) { }

    public record DeviceHealthItem(String date, String deviceId, String onlineRate, String coverageRate,
                                   long offlineCount, long openFailureCount, long unknownOperationCount,
                                   Long alarmCount, String provider) { }
}
