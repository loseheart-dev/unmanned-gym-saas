package com.hiking.gymsaas.facility.service.impl;

import com.hiking.gymsaas.device.service.DeviceGateway;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.util.Ids;
import com.hiking.gymsaas.device.mapper.DeviceOperationMapper;
import com.hiking.gymsaas.device.model.entity.Device;
import com.hiking.gymsaas.device.model.entity.DeviceOperation;
import com.hiking.gymsaas.device.service.DeviceRules;
import com.hiking.gymsaas.facility.mapper.FacilityMapper;
import com.hiking.gymsaas.facility.model.dto.FacilityRequests;
import com.hiking.gymsaas.facility.model.vo.FacilityViews;
import com.hiking.gymsaas.facility.service.FacilityRules;
import com.hiking.gymsaas.facility.service.FacilityService;
import com.hiking.gymsaas.store.model.entity.Store;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * 门店在场与灯控（Q085–Q089）：
 * 在场估计只用于准入观察、不等于硬件计数；灯控模式切换带 ETag 并发控制并递增 generation；
 * 人工灯控命令只允许本店已验证 LIGHT 设备，返回 202 受理而非执行完成。
 */
@Service
@Profile("!bootstrap")
public class FacilityServiceImpl implements FacilityService {
    private final DeviceGateway gateway;
    private final FacilityMapper facilities;
    private final DeviceOperationMapper operations;
    private final IdempotencyService idempotency;
    private final ObjectMapper json;

    public FacilityServiceImpl(FacilityMapper facilities, DeviceOperationMapper operations,
                               IdempotencyService idempotency, ObjectMapper json,
            DeviceGateway gateway) {
        this.gateway = gateway;
        this.facilities = facilities;
        this.operations = operations;
        this.idempotency = idempotency;
        this.json = json;
    }

    @Override
    public FacilityViews.Occupancy occupancy(String storeId) {
        long id = Ids.parse(storeId);
        var store = loadStore(id);
        LocalDateTime now = facilities.lockedNow();
        return new FacilityViews.Occupancy(store.getId().toString(), facilities.inStoreCount(id),
                facilities.onlineEntryDevices(id) > 0, Boolean.TRUE.equals(store.getAdmissionPaused()),
                store.getPauseReason(), facilities.overdueInStoreCount(id),
                facilities.openReviewCount(id), at(now));
    }

    @Override
    public FacilityViews.Lighting lighting(String storeId) {
        return lightingView(loadStore(Ids.parse(storeId)));
    }

    @Override
    public IdempotencyService.Outcome<FacilityViews.Lighting> switchMode(String storeId,
            FacilityRequests.ModeSwitch input, String ifMatch, String key) {
        long id = Ids.parse(storeId);
        String path = "/api/v1/admin/stores/" + id + "/lighting/mode";
        // 幂等指纹包含 If-Match：同键但版本不同属于不同请求，必须冲突而非回放旧结果
        Map<String, Object> fingerprint = new java.util.LinkedHashMap<>();
        fingerprint.put("mode", input.mode());
        fingerprint.put("reason", input.reason());
        fingerprint.put("ifMatch", ifMatch == null ? "" : ifMatch);
        return idempotency.execute("switchLightingMode", "PUT", path, key, fingerprint,
                FacilityViews.Lighting.class, () -> {
                    if (ifMatch == null || ifMatch.isBlank()) {
                        throw new BusinessException(ErrorCode.PRECONDITION_REQUIRED);
                    }
                    long merchantId = CurrentIdentity.merchantId();
                    var store = lockStore(id, merchantId);
                    String currentEtag = etag(store);
                    if (!currentEtag.equals(ifMatch)) {
                        throw new BusinessException(ErrorCode.ETAG_MISMATCH);
                    }
                    int generation = FacilityRules.nextGeneration(
                            store.getLightGeneration() == null ? 0 : store.getLightGeneration().intValue());
                    if (facilities.updateLightMode(id, merchantId, input.mode(), generation) != 1) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    return new IdempotencyService.Outcome<>(200,
                            lightingView(facilities.store(id)));
                });
    }

    @Override
    public IdempotencyService.Outcome<FacilityViews.Operation> lightCommand(String storeId,
            FacilityRequests.LightCommand input, String key) {
        long id = Ids.parse(storeId);
        String path = "/api/v1/admin/stores/" + id + "/lighting/commands";
        var outcome = idempotency.execute("lightCommand", "POST", path, key, input,
                FacilityViews.OperationSnapshot.class, () -> {
            long merchantId = CurrentIdentity.merchantId();
            var store = lockStore(id, merchantId);
            long deviceId = Ids.parse(input.deviceId());
            Device device = facilities.lightDevice(deviceId, id);
            if (device == null || !merchantIdEquals(device.getMerchantId(), merchantId)) {
                throw new BusinessException(ErrorCode.NOT_FOUND);
            }
            if (!"ACTIVE".equals(device.getStatus())) {
                throw new BusinessException(ErrorCode.STATE_CONFLICT);
            }
            if ("LIGHT_OFF".equals(input.action()) && (!"HEALTHY".equals(store.getMessageHealth())
                    || facilities.lockInStoreCount(id) > 0 || facilities.lockOpenReviewCount(id) > 0)) {
                throw new BusinessException(ErrorCode.LIGHT_OFF_UNSAFE);
            }
            int generation = FacilityRules.nextGeneration(store.getLightGeneration() == null
                    ? 0 : store.getLightGeneration().intValue());
            if (facilities.updateLightMode(id, merchantId, "MANUAL", generation) != 1) {
                throw new BusinessException(ErrorCode.STATE_CONFLICT);
            }
            LocalDateTime now = facilities.lockedNow();
            var operation = new DeviceOperation();
            operation.setMerchantId(merchantId);
            operation.setStoreId(id);
            operation.setDeviceId(deviceId);
            operation.setOperationNo(DeviceRules.operationNo(now));
            operation.setAction(input.action());
            operation.setGeneration((long) generation);
            operation.setBusinessKey("LIGHT:" + id + ":" + deviceId + ":" + operation.getGeneration() + ":"
                    + operation.getOperationNo());
            operation.setStatus("PENDING");
            operation.setAttempts(0L);
            operation.setNextAttemptAt(now);
            operation.setRequestSummary(json.valueToTree(Map.of(
                    "provider", device.getProvider(), "mockScenario", device.getMockScenario(),
                    "reason", input.reason())));
            operations.insert(operation);
            gateway.switchLight(device, operation, now);
            return new IdempotencyService.Outcome<>(202,
                    operationSnapshot(operations.selectById(operation.getId()), device.getProvider()));
                });
        return new IdempotencyService.Outcome<>(outcome.status(), operation(outcome.data()));
    }

    @Override
    public FacilityViews.IntegrationStatus integrationStatus(String accountRef) {
        long merchantId = CurrentIdentity.merchantId();
        if (facilities.ezvizAccountDevices(merchantId, accountRef) == 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return new FacilityViews.IntegrationStatus(accountRef, "EZVIZ", false, false, false, null, "UNKNOWN");
    }

    // ---------- 内部 ----------

    private Store loadStore(long id) {
        long merchantId = CurrentIdentity.merchantId();
        var store = facilities.store(id);
        if (store == null || !merchantIdEquals(store.getMerchantId(), merchantId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return store;
    }

    private Store lockStore(long id, long merchantId) {
        var store = facilities.lockStore(id);
        if (store == null || !merchantIdEquals(store.getMerchantId(), merchantId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return store;
    }

    private FacilityViews.Lighting lightingView(Store store) {
        String observed = FacilityRules.observedState(facilities.latestLightAction(store.getId()));
        int generation = store.getLightGeneration() == null ? 0 : store.getLightGeneration().intValue();
        return new FacilityViews.Lighting(store.getId().toString(), store.getLightMode(), generation, observed,
                store.getMessageHealth(), null, at(facilities.latestHumanAlarm(store.getId())),
                FacilityRules.etag(store.getLightMode(), generation, store.getMessageHealth(), observed));
    }

    private String etag(Store store) {
        return lightingView(store).etag();
    }

    private FacilityViews.OperationSnapshot operationSnapshot(DeviceOperation operation, String provider) {
        return new FacilityViews.OperationSnapshot(operation.getId().toString(), operation.getOperationNo(),
                operation.getStoreId().toString(), operation.getDeviceId().toString(),
                string(operation.getUserId()), string(operation.getOrderId()), string(operation.getVisitId()),
                operation.getAction(), operation.getStatus(), operation.getGeneration(), provider,
                at(operation.getAcceptedAt()), at(operation.getExecutedAt()), at(operation.getReceivedAt()),
                operation.getErrorCode(), operation.getErrorMessage(),
                "FAILED".equals(operation.getStatus()));
    }

    private FacilityViews.Operation operation(FacilityViews.OperationSnapshot snapshot) {
        return new FacilityViews.Operation(snapshot.id(), snapshot.operationNo(), snapshot.storeId(),
                snapshot.deviceId(), snapshot.userId(), snapshot.orderId(), snapshot.visitId(), null,
                snapshot.action(), snapshot.status(), snapshot.generation(), snapshot.provider(),
                snapshot.acceptedAt(), snapshot.executedAt(), snapshot.receivedAt(), snapshot.errorCode(),
                snapshot.errorMessage(), snapshot.retryAllowed());
    }

    private FacilityViews.Operation operationView(DeviceOperation operation, String provider) {
        return new FacilityViews.Operation(operation.getId().toString(), operation.getOperationNo(),
                operation.getStoreId().toString(), operation.getDeviceId().toString(),
                string(operation.getUserId()), string(operation.getOrderId()), string(operation.getVisitId()),
                string(operation.getCredentialId()), operation.getAction(), operation.getStatus(),
                operation.getGeneration(), provider, at(operation.getAcceptedAt()),
                at(operation.getExecutedAt()), at(operation.getReceivedAt()), operation.getErrorCode(),
                operation.getErrorMessage(),
                DeviceRules.retryAllowed(operation.getStatus(), null, LocalDateTime.now(ZoneOffset.UTC)));
    }

    private String string(Long value) { return value == null ? null : value.toString(); }

    private boolean merchantIdEquals(Long left, long right) { return left != null && left == right; }

    private OffsetDateTime at(LocalDateTime utc) { return utc == null ? null : utc.atOffset(ZoneOffset.UTC); }
}
