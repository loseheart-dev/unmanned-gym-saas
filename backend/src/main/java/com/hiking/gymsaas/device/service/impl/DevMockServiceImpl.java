package com.hiking.gymsaas.device.service.impl;

import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.util.Ids;
import com.hiking.gymsaas.device.mapper.AccessMapper;
import com.hiking.gymsaas.device.model.dto.AccessRequests;
import com.hiking.gymsaas.device.model.vo.AccessViews;
import com.hiking.gymsaas.device.service.DevMockService;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/** 场景只影响后续命令，不修改历史订单/资金；仅本商家 ADMIN + dev key + MOCK 设备。 */
@Service
@Profile("!bootstrap")
public class DevMockServiceImpl implements DevMockService {
    private final AccessMapper mapper;
    private final IdempotencyService idempotency;

    public DevMockServiceImpl(AccessMapper mapper, IdempotencyService idempotency) {
        this.mapper = mapper;
        this.idempotency = idempotency;
    }

    @Override
    @PreAuthorize("hasRole('ADMIN')")
    public IdempotencyService.Outcome<AccessViews.DevScenarioResult> setScenario(String deviceId,
            AccessRequests.DevScenario input, String key) {
        long id = Ids.parse(deviceId);
        long merchantId = CurrentIdentity.merchantId();
        return idempotency.execute("setMockScenario", "PUT",
                "/api/v1/dev/mock/devices/" + id + "/scenario", key, input,
                AccessViews.DevScenarioResult.class, () -> {
                    var device = mapper.device(id);
                    if (device == null || !device.getMerchantId().equals(merchantId)
                            || !"MOCK".equals(device.getProvider())) {
                        throw new BusinessException(ErrorCode.NOT_FOUND);
                    }
                    if (mapper.updateMockScenario(id, merchantId, input.scenario()) != 1) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    return new IdempotencyService.Outcome<>(200,
                            new AccessViews.DevScenarioResult(deviceId, input.scenario()));
                });
    }
}
