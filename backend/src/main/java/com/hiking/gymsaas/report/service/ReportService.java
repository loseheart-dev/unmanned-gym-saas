package com.hiking.gymsaas.report.service;

import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.report.model.dto.ReportRequests;
import com.hiking.gymsaas.report.model.vo.ReportViews;

/** §15.1–§15.6 运营看板、日报、趋势、分时客流、设备健康。 */
public interface ReportService {
    ReportViews.Dashboard dashboard(String storeId);

    ReportViews.Daily daily(String date, String storeId);

    IdempotencyService.Outcome<ReportViews.RefreshResult> refresh(ReportRequests.Refresh input, String key);

    ReportViews.Trends trends(String startDate, String endDate, String storeId);

    ReportViews.Traffic traffic(String date, String storeId);

    ReportViews.DeviceHealth deviceHealth(PageQuery page, String date, String storeId);
}
