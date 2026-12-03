package com.hiking.gymsaas.device.service;

import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.device.model.dto.AccessRequests;
import com.hiking.gymsaas.device.model.vo.AccessViews;

/** 门禁：入口解析、扫码开门、开门结果、订单通行状态（§8.1–§8.3、§8.10）。 */
public interface DeviceAccessService {
    AccessViews.AccessPoint resolve(String scanCode);

    IdempotencyService.Outcome<AccessViews.Operation> requestOpen(String orderId,
                                                                 AccessRequests.OpenRequest input, String key);

    AccessViews.Operation operation(String operationId);

    AccessViews.OrderAccess orderAccess(String orderId);
}
