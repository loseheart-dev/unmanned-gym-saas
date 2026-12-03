package com.hiking.gymsaas.device.service;

import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.device.model.dto.AccessRequests;
import com.hiking.gymsaas.device.model.vo.AccessViews;

/** §16.3 注入 Mock 设备事件：入库去重，再走与真实事件相同的业务处理。 */
public interface DevEventService {
    IdempotencyService.Outcome<AccessViews.EventResult> inject(String deviceId, AccessRequests.DevEvent input,
                                                               String key);
}
