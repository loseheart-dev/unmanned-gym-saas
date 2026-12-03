package com.hiking.gymsaas.device.service;

import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.device.model.dto.AccessRequests;
import com.hiking.gymsaas.device.model.vo.AccessViews;

/** §16.2 Mock 设备场景设置（受控开发环境，只有 MOCK 设备可用）。 */
public interface DevMockService {
    IdempotencyService.Outcome<AccessViews.DevScenarioResult> setScenario(String deviceId,
            AccessRequests.DevScenario input, String key);
}
