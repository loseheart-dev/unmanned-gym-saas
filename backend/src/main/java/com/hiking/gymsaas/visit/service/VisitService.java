package com.hiking.gymsaas.visit.service;

import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.visit.model.dto.VisitRequests;
import com.hiking.gymsaas.visit.model.vo.VisitViews;
import java.time.LocalDateTime;

/** 到店与结束锻炼（§8.4–§8.9、§8.12）；设备事件可复用内部确认/结束方法。 */
public interface VisitService {
    IdempotencyService.Outcome<VisitViews.Visit> confirmEntry(VisitRequests.ConfirmEntry input, String key);

    PageResult<VisitViews.Visit> listMine(PageQuery query);

    VisitViews.CurrentVisit current(String storeId);

    VisitViews.Visit detail(String visitId);

    IdempotencyService.Outcome<VisitViews.FinishResult> finish(String visitId, String key);

    PageResult<VisitViews.Visit> adminList(PageQuery query, String storeId, String status);

    VisitViews.Visit adminDetail(String visitId);

    /** 16.3 ENTRY 事件自动入场（Q049）：明确关联用户/订单/入口方向才创建到店。 */
    VisitViews.Visit confirmDeviceEntry(long userId, long orderId, long deviceId, long eventId, LocalDateTime occurredAt);

    /** 查询某用户在某店的当前到店（16.3 EXIT 事件匹配用，不校验调用者身份）。 */
    VisitViews.Visit findActive(long userId, long storeId);

    /** 14.5 人工补记历史入场（MERCHANT_REVIEW）；exitAt 非空时同时确认离场，返回到店 ID。 */
    long manualEntry(long userId, long orderId, LocalDateTime entryAt, LocalDateTime exitAtOrNull);

    /** 14.4 人工确认/修正离场时间（MERCHANT_REVIEW），返回受影响结算版本。 */
    long confirmDeparture(long visitId, long merchantId, LocalDateTime exitAt);

    /** A trusted last activity can stop timekeeping. Monetary changes await merchant confirmation. */
    void inferDeparture(long visitId);

    boolean consumeOpenReceipt(long operationId, Long eventId);

    /** 16.3 EXIT 事件自动离场（Q052）：与结束按钮并发只结束一次。 */
    VisitViews.FinishResult finishDeviceVisit(long visitId,long orderId,LocalDateTime exitAt);
}
