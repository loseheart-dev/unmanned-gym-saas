package com.hiking.gymsaas.deviceadmin.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hiking.gymsaas.booking.mapper.BookingOrderMapper;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.util.Ids;
import com.hiking.gymsaas.device.mapper.AccessMapper;
import com.hiking.gymsaas.device.mapper.DeviceOperationMapper;
import com.hiking.gymsaas.device.model.entity.AccessCredential;
import com.hiking.gymsaas.device.model.entity.Device;
import com.hiking.gymsaas.device.model.entity.DeviceEvent;
import com.hiking.gymsaas.device.model.entity.DeviceOperation;
import com.hiking.gymsaas.device.model.entity.DevicePerson;
import com.hiking.gymsaas.device.service.DeviceRules;
import com.hiking.gymsaas.deviceadmin.mapper.CredentialEntityMapper;
import com.hiking.gymsaas.deviceadmin.mapper.DeviceAdminMapper;
import com.hiking.gymsaas.deviceadmin.mapper.DeviceEntityMapper;
import com.hiking.gymsaas.deviceadmin.mapper.DeviceEventEntityMapper;
import com.hiking.gymsaas.deviceadmin.mapper.DeviceOperationEntityMapper;
import com.hiking.gymsaas.deviceadmin.mapper.DevicePersonEntityMapper;
import com.hiking.gymsaas.deviceadmin.model.dto.DeviceAdminRequests;
import com.hiking.gymsaas.deviceadmin.model.vo.DeviceAdminViews;
import com.hiking.gymsaas.deviceadmin.service.DeviceAdminRules;
import com.hiking.gymsaas.deviceadmin.service.DeviceAdminService;
import com.hiking.gymsaas.review.service.ReviewRules;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * 设备管理（Q085–Q089）：扫码码只做定位、不等于授权；配置修改/启停带 ETag 并发控制；
 * 未知状态不按在线；重试仅针对确定未执行的失败命令并保留旧命令历史；
 * 对账/重试等写操作返回的幂等快照不含 credentialId。
 */
@Service
@Profile("!bootstrap")
public class DeviceAdminServiceImpl implements DeviceAdminService {
    private final com.hiking.gymsaas.common.security.DevAccess dev;
    private final DeviceAdminMapper admin;
    private final DeviceEntityMapper devices;
    private final DeviceOperationEntityMapper operations;
    private final DeviceEventEntityMapper events;
    private final DevicePersonEntityMapper persons;
    private final CredentialEntityMapper credentials;
    private final DeviceOperationMapper operationWriter;
    private final AccessMapper access;
    private final BookingOrderMapper orders;
    private final IdempotencyService idempotency;
    private final ObjectMapper json;

    public DeviceAdminServiceImpl(com.hiking.gymsaas.common.security.DevAccess dev, DeviceAdminMapper admin, DeviceEntityMapper devices,
                                  DeviceOperationEntityMapper operations, DeviceEventEntityMapper events,
                                  DevicePersonEntityMapper persons, CredentialEntityMapper credentials,
                                  DeviceOperationMapper operationWriter, AccessMapper access,
                                  BookingOrderMapper orders, IdempotencyService idempotency, ObjectMapper json) {
        this.dev = dev;
        this.admin = admin;
        this.devices = devices;
        this.operations = operations;
        this.events = events;
        this.persons = persons;
        this.credentials = credentials;
        this.operationWriter = operationWriter;
        this.access = access;
        this.orders = orders;
        this.idempotency = idempotency;
        this.json = json;
    }

    // ---------- 10.1/10.2 设备读取 ----------

    @Override
    public PageResult<DeviceAdminViews.Device> devices(PageQuery query, String storeId, String deviceType,
                                                        String onlineStatus) {
        long merchantId = CurrentIdentity.merchantId();
        Long store = parseNullable(storeId);
        requireStore(merchantId, store);
        var page = devices.selectPage(query.toPage(), new LambdaQueryWrapper<Device>()
                .eq(Device::getMerchantId, merchantId)
                .eq(store != null, Device::getStoreId, store)
                .eq(deviceType != null && !deviceType.isBlank(), Device::getDeviceType, deviceType)
                .eq(onlineStatus != null && !onlineStatus.isBlank(), Device::getOnlineStatus, onlineStatus)
                .orderByDesc(Device::getId));
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                page.getRecords().stream().map(this::deviceView).toList());
    }

    @Override
    public DeviceAdminViews.Device device(String deviceId) {
        return deviceView(loadDevice(deviceId));
    }

    // ---------- 10.3–10.5 登记/修改/启停 ----------

    @Override
    public IdempotencyService.Outcome<DeviceAdminViews.Device> create(DeviceAdminRequests.Create input,
                                                                       String key) {
        long merchantId = CurrentIdentity.merchantId();
        if ("MOCK".equals(input.provider()) && !dev.studio()) throw new BusinessException(ErrorCode.FORBIDDEN);
        long storeId = Ids.parse(input.storeId());
        return idempotency.execute("createDevice", "POST", "/api/v1/admin/devices", key, input,
                DeviceAdminViews.Device.class, () -> {
                    requireStore(merchantId, storeId);
                    if (admin.providerDeviceTaken(input.providerAccountRef(), input.providerDeviceId(),
                            merchantId) > 0) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    var device = new Device();
                    device.setMerchantId(merchantId);
                    device.setStoreId(storeId);
                    device.setName(input.name());
                    device.setDeviceType(input.deviceType());
                    device.setDirection(input.direction());
                    device.setProvider(input.provider());
                    device.setProviderAccountRef(input.providerAccountRef());
                    device.setProviderDeviceId(input.providerDeviceId());
                    device.setModel(input.model());
                    device.setChannelNo(input.channelNo() == null ? null : input.channelNo().intValue());
                    device.setCapabilities(defaultCapabilities(input.deviceType()));
                    device.setStatus("ACTIVE");
                    device.setOnlineStatus("UNKNOWN");
                    device.setMockScenario("SUCCESS");
                    if (DeviceAdminRules.needsScanCode(input.deviceType(), input.direction())) {
                        device.setScanCode(uniqueScanCode());
                    }
                    devices.insert(device);
                    return new IdempotencyService.Outcome<>(201, deviceView(device));
                });
    }

    @Override
    public IdempotencyService.Outcome<DeviceAdminViews.Device> update(String deviceId,
            DeviceAdminRequests.Update input, String ifMatch, String key) {
        long id = Ids.parse(deviceId);
        return idempotency.execute("updateDevice", "PATCH", "/api/v1/admin/devices/" + id, key, input,
                DeviceAdminViews.Device.class, () -> {
                    requireIfMatch(ifMatch);
                    var device = lockDevice(id);
                    if (!DeviceAdminRules.etag(device).equals(ifMatch)) {
                        throw new BusinessException(ErrorCode.ETAG_MISMATCH);
                    }
                    device.setName(input.name());
                    device.setModel(input.model());
                    devices.updateById(device);
                    return new IdempotencyService.Outcome<>(200, deviceView(loadDevice(deviceId)));
                });
    }

    @Override
    public IdempotencyService.Outcome<DeviceAdminViews.Device> status(String deviceId,
            DeviceAdminRequests.Status input, String ifMatch, String key) {
        long id = Ids.parse(deviceId);
        return idempotency.execute("updateDeviceStatus", "PUT",
                "/api/v1/admin/devices/" + id + "/status", key, input, DeviceAdminViews.Device.class, () -> {
                    requireIfMatch(ifMatch);
                    var device = lockDevice(id);
                    if (!DeviceAdminRules.etag(device).equals(ifMatch)) {
                        throw new BusinessException(ErrorCode.ETAG_MISMATCH);
                    }
                    device.setStatus(input.status());
                    devices.updateById(device);
                    return new IdempotencyService.Outcome<>(200, deviceView(loadDevice(deviceId)));
                });
    }

    // ---------- 10.6/10.7 状态刷新与扫码码 ----------

    @Override
    public IdempotencyService.Outcome<DeviceAdminViews.Device> refresh(String deviceId,
            DeviceAdminRequests.Reason input, String key) {
        long id = Ids.parse(deviceId);
        return idempotency.execute("refreshDeviceStatus", "POST",
                "/api/v1/admin/devices/" + id + "/status-refresh", key, input, DeviceAdminViews.Device.class,
                () -> {
                    var device = lockDevice(id);
                    LocalDateTime now = admin.lockedNow();
                    if ("MOCK".equals(device.getProvider())) {
                        device.setOnlineStatus("OFFLINE_RECOVERY".equals(device.getMockScenario())
                                ? "OFFLINE" : "ONLINE");
                    } else {
                        // 真实厂商未联调：刷新只记录观察时间，不伪造在线
                        device.setOnlineStatus("UNKNOWN");
                    }
                    device.setObservedAt(now);
                    devices.updateById(device);
                    return new IdempotencyService.Outcome<>(200, deviceView(loadDevice(deviceId)));
                });
    }

    @Override
    public IdempotencyService.Outcome<DeviceAdminViews.ScanCodeRotation> rotate(String deviceId,
            DeviceAdminRequests.Reason input, String key) {
        long id = Ids.parse(deviceId);
        return idempotency.execute("rotateDeviceScanCode", "POST",
                "/api/v1/admin/devices/" + id + "/scan-code-rotation", key, input,
                DeviceAdminViews.ScanCodeRotation.class, () -> {
                    var device = lockDevice(id);
                    if (!DeviceAdminRules.needsScanCode(device.getDeviceType(), device.getDirection())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    String scanCode = uniqueScanCode();
                    device.setScanCode(scanCode);
                    devices.updateById(device);
                    return new IdempotencyService.Outcome<>(200,
                            new DeviceAdminViews.ScanCodeRotation(device.getId().toString(), scanCode,
                                    device.getStoreId().toString()));
                });
    }

    // ---------- 10.8 商家开门 ----------

    @Override
    public IdempotencyService.Outcome<DeviceAdminViews.Operation> open(String deviceId,
            DeviceAdminRequests.Open input, String key) {
        long id = Ids.parse(deviceId);
        var outcome = idempotency.execute("adminOpen", "POST",
                "/api/v1/admin/devices/" + id + "/open-requests", key, input,
                DeviceAdminViews.OperationSnapshot.class, () -> {
                    var device = lockDevice(id);
                    if (!("ACCESS".equals(device.getDeviceType()) || "LOCK".equals(device.getDeviceType()))
                            || !"ENTRY".equals(device.getDirection())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    long orderId = Ids.parse(input.orderId());
                    var order = orders.selectById(orderId);
                    if (order == null || !order.getMerchantId().equals(device.getMerchantId())
                            || !order.getStoreId().equals(device.getStoreId())) {
                        throw new BusinessException(ErrorCode.NOT_FOUND);
                    }
                    if (!List.of("RESERVED", "IN_USE").contains(order.getStatus())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    LocalDateTime now = admin.lockedNow();
                    var operation = newOperation(device, order, now);
                    operationWriter.insert(operation);
                    applyMockScenario(operation, device, now);
                    return new IdempotencyService.Outcome<>(202,
                            operationSnapshot(operationWriter.selectById(operation.getId()),
                                    device.getProvider()));
                });
        return new IdempotencyService.Outcome<>(outcome.status(), operation(outcome.data()));
    }

    // ---------- 10.9/10.10 命令读取 ----------

    @Override
    public PageResult<DeviceAdminViews.Operation> operations(PageQuery query, String storeId, String deviceId,
                                                             String status) {
        long merchantId = CurrentIdentity.merchantId();
        var page = operations.selectPage(query.toPage(), new LambdaQueryWrapper<DeviceOperation>()
                .eq(DeviceOperation::getMerchantId, merchantId)
                .eq(storeId != null && !storeId.isBlank(), DeviceOperation::getStoreId,
                        storeId == null || storeId.isBlank() ? null : Ids.parse(storeId))
                .eq(deviceId != null && !deviceId.isBlank(), DeviceOperation::getDeviceId,
                        deviceId == null || deviceId.isBlank() ? null : Ids.parse(deviceId))
                .eq(status != null && !status.isBlank(), DeviceOperation::getStatus, status)
                .orderByDesc(DeviceOperation::getCreatedAt, DeviceOperation::getId));
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                page.getRecords().stream().map(this::operationView).toList());
    }

    @Override
    public DeviceAdminViews.Operation operation(String operationId) {
        return operationView(loadOperation(operationId));
    }

    // ---------- 10.11/10.12 对账与重试 ----------

    @Override
    public IdempotencyService.Outcome<DeviceAdminViews.Operation> reconcile(String operationId,
            DeviceAdminRequests.Reason input, String key) {
        long id = Ids.parse(operationId);
        var outcome = idempotency.execute("reconcileDeviceOperation", "POST",
                "/api/v1/admin/device-operations/" + id + "/reconciliation", key, input,
                DeviceAdminViews.OperationSnapshot.class, () -> {
                    var operation = loadOperation(operationId);
                    if (!List.of("PENDING", "RUNNING", "UNKNOWN", "FAILED").contains(operation.getStatus())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    var device = admin.deviceForMerchant(operation.getDeviceId(), operation.getMerchantId());
                    if (device == null) throw new BusinessException(ErrorCode.NOT_FOUND);
                    LocalDateTime now = admin.lockedNow();
                    if ("MOCK".equals(device.getProvider())) {
                        String mapped = DeviceAdminRules.reconciliedStatusMock(device.getMockScenario());
                        if ("SUCCEEDED".equals(mapped)) {
                            operation.setStatus("SUCCEEDED");
                            operation.setExecutedAt(now);
                            operation.setReceivedAt(now);
                            operation.setErrorCode(null);
                            operation.setErrorMessage(null);
                        } else if ("FAILED".equals(mapped)) {
                            operation.setStatus("FAILED");
                            operation.setReceivedAt(now);
                            operation.setErrorCode("MOCK_FAILURE");
                            operation.setErrorMessage("模拟设备执行失败");
                        } else {
                            operation.setStatus("UNKNOWN");
                            operation.setErrorMessage("执行结果未知");
                        }
                    } else {
                        operation.setStatus("UNKNOWN");
                        operation.setErrorMessage("厂商协议待企业联调");
                    }
                    operationWriter.updateById(operation);
                    var reloaded = operationWriter.selectById(operation.getId());
                    return new IdempotencyService.Outcome<>(200, operationSnapshot(reloaded, device.getProvider()));
                });
        return new IdempotencyService.Outcome<>(outcome.status(), operation(outcome.data()));
    }

    @Override
    public IdempotencyService.Outcome<DeviceAdminViews.Operation> retry(String operationId,
            DeviceAdminRequests.Reason input, String key) {
        long id = Ids.parse(operationId);
        var outcome = idempotency.execute("retryDeviceOperation", "POST",
                "/api/v1/admin/device-operations/" + id + "/retry", key, input,
                DeviceAdminViews.OperationSnapshot.class, () -> {
                    var old = loadOperation(operationId);
                    if (!"FAILED".equals(old.getStatus())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    var device = admin.lockDevice(old.getDeviceId(), old.getMerchantId());
                    if (device == null) throw new BusinessException(ErrorCode.NOT_FOUND);
                    LocalDateTime now = admin.lockedNow();
                    if (!"ACTIVE".equals(device.getStatus()) || !retryTargetCurrent(old, device, now)) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    // P1：先以条件更新抢占旧命令（并发重试单一赢家），再创建新命令；两写同事务
                    if (operations.supersede(old.getId()) != 1) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    var operation = new DeviceOperation();
                    operation.setMerchantId(old.getMerchantId());
                    operation.setStoreId(old.getStoreId());
                    operation.setDeviceId(old.getDeviceId());
                    operation.setUserId(old.getUserId());
                    operation.setOrderId(old.getOrderId());
                    operation.setVisitId(old.getVisitId());
                    operation.setCredentialId(old.getCredentialId());
                    operation.setAction(old.getAction());
                    operation.setGeneration(old.getGeneration());
                    operation.setOperationNo(DeviceRules.operationNo(now));
                    operation.setBusinessKey("RETRY:" + old.getId() + ":" + operation.getOperationNo());
                    operation.setStatus("PENDING");
                    operation.setAttempts(0L);
                    operation.setNextAttemptAt(now);
                    operation.setRequestSummary(json.valueToTree(Map.of("source", "ADMIN_RETRY",
                            "provider", device.getProvider(), "originalOperationId", old.getId())));
                    operationWriter.insert(operation);
                    applyMockScenario(operation, device, now);
                    return new IdempotencyService.Outcome<>(202,
                            operationSnapshot(operationWriter.selectById(operation.getId()),
                                    device.getProvider()));
                });
        return new IdempotencyService.Outcome<>(outcome.status(), operation(outcome.data()));
    }

    // ---------- 10.13/10.14 设备事件 ----------

    @Override
    public PageResult<DeviceAdminViews.Event> events(PageQuery query, String storeId, String deviceId,
                                                     String processingStatus, String from, String to) {
        long merchantId = CurrentIdentity.merchantId();
        var filter = new LambdaQueryWrapper<DeviceEvent>()
                .eq(DeviceEvent::getMerchantId, merchantId)
                .eq(storeId != null && !storeId.isBlank(), DeviceEvent::getStoreId,
                        storeId == null || storeId.isBlank() ? null : Ids.parse(storeId))
                .eq(deviceId != null && !deviceId.isBlank(), DeviceEvent::getDeviceId,
                        deviceId == null || deviceId.isBlank() ? null : Ids.parse(deviceId))
                .eq(processingStatus != null && !processingStatus.isBlank(), DeviceEvent::getProcessingStatus,
                        processingStatus)
                .ge(from != null && !from.isBlank(), DeviceEvent::getOccurredAt, utcOrNull(from))
                .lt(to != null && !to.isBlank(), DeviceEvent::getOccurredAt, utcOrNull(to))
                .orderByDesc(DeviceEvent::getOccurredAt, DeviceEvent::getId);
        var page = events.selectPage(query.toPage(), filter);
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                page.getRecords().stream().map(this::eventView).toList());
    }

    @Override
    public DeviceAdminViews.Event event(String eventId) {
        var event = loadEvent(eventId);
        return eventView(event);
    }

    // ---------- 10.15 设备人员映射 ----------

    @Override
    public PageResult<DeviceAdminViews.Person> persons(String deviceId, PageQuery query) {
        long merchantId = CurrentIdentity.merchantId();
        long id = Ids.parse(deviceId);
        var device = admin.deviceForMerchant(id, merchantId);
        if (device == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        var page = persons.selectPage(query.toPage(), new LambdaQueryWrapper<DevicePerson>()
                .eq(DevicePerson::getMerchantId, merchantId)
                .eq(DevicePerson::getDeviceId, id)
                .orderByDesc(DevicePerson::getId));
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                page.getRecords().stream().map(person -> new DeviceAdminViews.Person(
                        person.getId().toString(), person.getDeviceId().toString(),
                        person.getUserId().toString(), person.getProviderPersonId(),
                        at(person.getCreatedAt()))).toList());
    }

    // ---------- 10.16–10.18 通行凭证 ----------

    @Override
    public PageResult<DeviceAdminViews.Credential> credentials(PageQuery query, String deviceId, String userId,
                                                               String observedStatus) {
        long merchantId = CurrentIdentity.merchantId();
        var page = credentials.selectPage(query.toPage(), new LambdaQueryWrapper<AccessCredential>()
                .eq(AccessCredential::getMerchantId, merchantId)
                .eq(deviceId != null && !deviceId.isBlank(), AccessCredential::getDeviceId,
                        deviceId == null || deviceId.isBlank() ? null : Ids.parse(deviceId))
                .eq(userId != null && !userId.isBlank(), AccessCredential::getUserId,
                        userId == null || userId.isBlank() ? null : Ids.parse(userId))
                .eq(observedStatus != null && !observedStatus.isBlank(), AccessCredential::getObservedStatus,
                        observedStatus)
                .orderByDesc(AccessCredential::getId));
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                page.getRecords().stream().map(this::credentialView).toList());
    }

    @Override
    public DeviceAdminViews.Credential credential(String credentialId) {
        return credentialView(loadCredential(credentialId));
    }

    @Override
    public IdempotencyService.Outcome<DeviceAdminViews.Credential> reconcileCredential(String credentialId,
            DeviceAdminRequests.Reason input, String key) {
        long id = Ids.parse(credentialId);
        var outcome = idempotency.execute("reconcileAccessCredential", "POST",
                "/api/v1/admin/access-credentials/" + id + "/reconciliation", key, input,
                DeviceAdminViews.CredentialSnapshot.class, () -> {
                    var credential = loadCredential(credentialId);
                    String provider = admin.provider(credential.getDeviceId());
                    if ("MOCK".equals(provider)) {
                        credential.setObservedGeneration(credential.getGeneration());
                        credential.setObservedStatus("ACTIVE");
                        credential.setLastError(null);
                    } else {
                        credential.setLastError("厂商协议待企业联调");
                    }
                    credentials.updateById(credential);
                    return new IdempotencyService.Outcome<>(202,
                            credentialSnapshot(credentials.selectById(credential.getId())));
                });
        return new IdempotencyService.Outcome<>(outcome.status(), credential(outcome.data()));
    }

    // ---------- 内部 ----------

    private Device loadDevice(String deviceId) {
        long merchantId = CurrentIdentity.merchantId();
        var device = admin.deviceForMerchant(Ids.parse(deviceId), merchantId);
        if (device == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        return device;
    }

    private boolean retryTargetCurrent(DeviceOperation old, Device device, LocalDateTime now) {
        return switch (old.getAction()) {
            case "OPEN" -> DeviceAdminRules.needsScanCode(device.getDeviceType(), device.getDirection())
                    && device.getCapabilities() != null && device.getCapabilities().path("remoteOpen").booleanValue()
                    && admin.eligibleOpen(old, now) == 1;
            case "SYNC_CREDENTIAL" -> admin.currentCredential(old) == 1;
            case "LIGHT_ON", "LIGHT_OFF" -> "LIGHT".equals(device.getDeviceType()) && admin.currentLight(old) == 1;
            default -> false;
        };
    }

    private Device lockDevice(long id) {
        long merchantId = CurrentIdentity.merchantId();
        var device = admin.lockDevice(id, merchantId);
        if (device == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        return device;
    }

    private DeviceOperation loadOperation(String operationId) {
        long merchantId = CurrentIdentity.merchantId();
        var operation = operationWriter.selectById(Ids.parse(operationId));
        if (operation == null || !operation.getMerchantId().equals(merchantId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return operation;
    }

    private DeviceEvent loadEvent(String eventId) {
        long merchantId = CurrentIdentity.merchantId();
        var event = events.selectById(Ids.parse(eventId));
        if (event == null || !event.getMerchantId().equals(merchantId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return event;
    }

    private AccessCredential loadCredential(String credentialId) {
        long merchantId = CurrentIdentity.merchantId();
        var credential = credentials.selectById(Ids.parse(credentialId));
        if (credential == null || !credential.getMerchantId().equals(merchantId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return credential;
    }

    private DeviceOperation newOperation(Device device, com.hiking.gymsaas.booking.model.entity.BookingOrder order,
                                         LocalDateTime now) {
        var operation = new DeviceOperation();
        operation.setMerchantId(device.getMerchantId());
        operation.setStoreId(device.getStoreId());
        operation.setDeviceId(device.getId());
        operation.setUserId(order.getUserId());
        operation.setOrderId(order.getId());
        operation.setAction("OPEN");
        operation.setOperationNo(DeviceRules.operationNo(now));
        operation.setBusinessKey("ADMIN_OPEN:" + device.getId() + ":" + order.getId() + ":"
                + operation.getOperationNo());
        operation.setStatus("PENDING");
        operation.setAttempts(0L);
        operation.setNextAttemptAt(now);
        operation.setRequestSummary(json.valueToTree(Map.of("source", "ADMIN", "provider", device.getProvider())));
        return operation;
    }

    private void applyMockScenario(DeviceOperation operation, Device device, LocalDateTime now) {
        if (!"MOCK".equals(device.getProvider())) return;
        String mock = device.getMockScenario() == null ? "SUCCESS" : device.getMockScenario();
        if ("SUCCESS".equals(mock)) {
            operationWriter.markSucceeded(operation.getId(), now, now, "{\"mock\":\"SUCCESS\"}");
        } else if ("FAILURE".equals(mock)) {
            operationWriter.markFailed(operation.getId(), now, "MOCK_FAILURE", "模拟设备执行失败",
                    "{\"mock\":\"FAILURE\"}");
        }
    }

    private void requireStore(long merchantId, Long storeId) {
        if (storeId != null && admin.storeExists(merchantId, storeId) == 0) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
    }

    private void requireIfMatch(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) throw new BusinessException(ErrorCode.PRECONDITION_REQUIRED);
    }

    private String uniqueScanCode() {
        for (int i = 0; i < 10; i++) {
            String code = DeviceAdminRules.scanCode();
            if (admin.scanCodeExists(code) == 0) return code;
        }
        throw new BusinessException(ErrorCode.STATE_CONFLICT);
    }

    private ObjectNode defaultCapabilities(String deviceType) {
        ObjectNode node = json.createObjectNode();
        node.put("source", "REGISTERED");
        if ("ACCESS".equals(deviceType) || "LOCK".equals(deviceType)) node.put("remoteOpen", true);
        if ("LIGHT".equals(deviceType)) node.put("switch", true);
        return node;
    }

    private DeviceAdminViews.Device deviceView(Device device) {
        return new DeviceAdminViews.Device(device.getId().toString(), device.getStoreId().toString(),
                device.getName(), device.getDeviceType(), device.getDirection(), device.getProvider(),
                device.getModel(), device.getStatus(), device.getOnlineStatus(), device.getBatteryPercent(),
                at(device.getObservedAt()), device.getScanCode(), device.getCapabilities(),
                DeviceAdminRules.etag(device), "EZVIZ".equals(device.getProvider()) ? device.getProviderAccountRef() : null);
    }

    private DeviceAdminViews.Operation operationView(DeviceOperation operation) {
        String provider = admin.provider(operation.getDeviceId());
        return operation(operationSnapshot(operation, provider));
    }

    private DeviceAdminViews.OperationSnapshot operationSnapshot(DeviceOperation operation, String provider) {
        return new DeviceAdminViews.OperationSnapshot(operation.getId().toString(), operation.getOperationNo(),
                operation.getStoreId().toString(), operation.getDeviceId().toString(),
                string(operation.getUserId()), string(operation.getOrderId()), string(operation.getVisitId()),
                operation.getAction(), operation.getStatus(), operation.getGeneration(), provider,
                at(operation.getAcceptedAt()), at(operation.getExecutedAt()), at(operation.getReceivedAt()),
                operation.getErrorCode(), operation.getErrorMessage(), "FAILED".equals(operation.getStatus()));
    }

    private DeviceAdminViews.Operation operation(DeviceAdminViews.OperationSnapshot snapshot) {
        return new DeviceAdminViews.Operation(snapshot.id(), snapshot.operationNo(), snapshot.storeId(),
                snapshot.deviceId(), snapshot.userId(), snapshot.orderId(), snapshot.visitId(), null,
                snapshot.action(), snapshot.status(), snapshot.generation(), snapshot.provider(),
                snapshot.acceptedAt(), snapshot.executedAt(), snapshot.receivedAt(), snapshot.errorCode(),
                snapshot.errorMessage(), snapshot.retryAllowed());
    }

    private DeviceAdminViews.Event eventView(DeviceEvent event) {
        return new DeviceAdminViews.Event(event.getId().toString(), event.getDeviceId().toString(),
                event.getEventType(), at(event.getOccurredAt()), at(event.getReceivedAt()),
                Boolean.TRUE.equals(event.getIdentityReliable()), string(event.getMatchedUserId()),
                string(event.getMatchedOrderId()), string(event.getOperationId()), event.getProcessingStatus(),
                ReviewRules.summarizeEvidence(event.getPayloadSummary(), 300),
                admin.provider(event.getDeviceId()));
    }

    private DeviceAdminViews.CredentialSnapshot credentialSnapshot(AccessCredential credential) {
        var view = credentialView(credential);
        return new DeviceAdminViews.CredentialSnapshot(view.id(), view.deviceId(), view.userId(),
                view.credentialType(), view.generation(), view.observedGeneration(), view.observedStatus(),
                view.windows(), view.lastError(), view.provider());
    }

    private DeviceAdminViews.Credential credential(DeviceAdminViews.CredentialSnapshot snapshot) {
        return new DeviceAdminViews.Credential(snapshot.id(), snapshot.deviceId(), snapshot.userId(),
                snapshot.type(), snapshot.generation(), snapshot.observedGeneration(), snapshot.observedStatus(),
                snapshot.windows(), snapshot.lastError(), snapshot.provider());
    }

    private LocalDateTime utcOrNull(String value) {
        return value == null || value.isBlank() ? null : utc(value);
    }

    private DeviceAdminViews.Credential credentialView(AccessCredential credential) {
        List<DeviceAdminViews.CredentialWindow> windows = access.windows(credential.getId()).stream()
                .map(window -> new DeviceAdminViews.CredentialWindow(at(window.getValidFrom()),
                        at(window.getValidTo()), window.getBasisOrderIds()))
                .toList();
        return new DeviceAdminViews.Credential(credential.getId().toString(),
                credential.getDeviceId().toString(), credential.getUserId().toString(),
                credential.getCredentialType(), credential.getGeneration() == null ? 0 : credential.getGeneration(),
                credential.getObservedGeneration(), credential.getObservedStatus(), windows,
                credential.getLastError(), admin.provider(credential.getDeviceId()));
    }

    private Long parseNullable(String value) {
        return value == null || value.isBlank() ? null : Ids.parse(value);
    }

    private LocalDateTime utc(String value) {
        try {
            return OffsetDateTime.parse(value).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
        } catch (DateTimeParseException ex) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    private String string(Long value) { return value == null ? null : value.toString(); }

    private OffsetDateTime at(LocalDateTime utc) { return utc == null ? null : utc.atOffset(ZoneOffset.UTC); }
}
