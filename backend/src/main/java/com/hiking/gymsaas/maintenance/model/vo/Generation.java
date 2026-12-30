package com.hiking.gymsaas.maintenance.model.vo;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record Generation(UUID batchId, boolean applied, long storeId, List<Day> days) {
    // Card sales are merchant revenue only, as in ReportMapper.
    public record Day(LocalDate date, int target, int existing, int added, int skipped, int shortfall,
                      int newMembers, int visits, int cancelled, int noShows, int overtime,
                      int cardsSold, int cardOrders, int payments, long receiptCent, long refundCent,
                      long netReceiptCent, long cardReceiptCent, long storeNetReceiptCent) {}
}
