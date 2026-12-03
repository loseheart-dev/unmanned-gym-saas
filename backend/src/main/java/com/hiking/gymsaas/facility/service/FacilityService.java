package com.hiking.gymsaas.facility.service;

import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.facility.model.dto.FacilityRequests;
import com.hiking.gymsaas.facility.model.vo.FacilityViews;

/** §13 门店在场/灯控与 §16.4 企业接入就绪状态。 */
public interface FacilityService {
    FacilityViews.Occupancy occupancy(String storeId);

    FacilityViews.Lighting lighting(String storeId);

    IdempotencyService.Outcome<FacilityViews.Lighting> switchMode(String storeId, FacilityRequests.ModeSwitch input,
                                                                  String ifMatch, String key);

    IdempotencyService.Outcome<FacilityViews.Operation> lightCommand(String storeId,
            FacilityRequests.LightCommand input, String key);

    FacilityViews.IntegrationStatus integrationStatus(String accountRef);
}
