package com.hiking.gymsaas.device.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hiking.gymsaas.account.model.entity.Merchant;
import com.hiking.gymsaas.booking.model.entity.BookingOrder;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.util.Ids;
import com.hiking.gymsaas.device.mapper.AccessMapper;
import com.hiking.gymsaas.device.mapper.DeviceOperationMapper;
import com.hiking.gymsaas.device.model.dto.AccessRequests;
import com.hiking.gymsaas.device.model.entity.AccessCredential;
import com.hiking.gymsaas.device.model.entity.Device;
import com.hiking.gymsaas.device.model.entity.DeviceOperation;
import com.hiking.gymsaas.device.model.vo.AccessViews;
import com.hiking.gymsaas.device.service.DeviceAccessService;
import com.hiking.gymsaas.device.service.DeviceRules;
import com.hiking.gymsaas.store.model.entity.Store;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import com.hiking.gymsaas.device.service.DeviceGateway;
import java.util.Optional;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 门禁实现（§8.1–§8.3、§8.10）。
 *
 * <p>扫码只定位入口设备，不等于授权；开门任务落库后返回 202，不直接创建到店。
 * 同一订单已有未决/成功可消费 OPEN 任务时返回原任务（Q059），换幂等键也不会重复开门。
 * 本人确认入场必须"可靠执行成功 + 订单仍有效 + 门店允许入场 + 成功 5 分钟内"（Q049–Q051）。
 */
@Service
@Profile("!bootstrap")
public class DeviceAccessServiceImpl implements DeviceAccessService {
    private final Optional<DeviceGateway> gateway;
    private final AccessMapper mapper;
    private final DeviceOperationMapper operations;
    private final IdempotencyService idempotency;
    private final ObjectMapper json;
    private final com.hiking.gymsaas.visit.service.VisitService visits;

    public DeviceAccessServiceImpl(AccessMapper mapper, DeviceOperationMapper operations,
                                   IdempotencyService idempotency, ObjectMapper json,
                                   com.hiking.gymsaas.visit.service.VisitService visits, Optional<DeviceGateway> gateway) {
        this.gateway = gateway;
        this.visits = visits;
        this.mapper = mapper;
        this.operations = operations;
        this.idempotency = idempotency;
        this.json = json;
    }

    @Override
    public AccessViews.AccessPoint resolve(String scanCode) {
        long user = CurrentIdentity.customer().id();
        var device = entryDevice(scanCode);
        var store = mapper.store(device.getStoreId());
        var merchant = mapper.merchant(device.getMerchantId());
        if (store == null || merchant == null || !"ACTIVE".equals(merchant.getStatus())
                || "DISABLED".equals(store.getStatus()) || !device.getMerchantId().equals(store.getMerchantId())) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        // 入口只定位设备。按本人、商家、门店及该设备当前的授权窗口匹配，开门时仍需锁内复核。
        String orderId = null;
        var now = mapper.lockedNow();
        boolean supported = DeviceRules.supportsRemoteOpen(device.getCapabilities());
        if (supported && "ONLINE".equals(device.getOnlineStatus())) {
            for (var order : mapper.activePaidOrders(user, store.getId())) {
                if ("RESERVED".equals(order.getStatus()) && store.getMerchantId().equals(order.getMerchantId())
                        && DeviceRules.openWindow(now, order.getStartAt(), order.getEndAt())
                        && admissionAllowed(order, store, merchant)
                        && mapper.entryRestriction(user,store.getId(),order.getId(),store.getCapacity())==null
                        && mapper.activeGrant(store.getId(),user,order.getId(),device.getId(),now) != null) {
                    orderId = order.getId().toString();
                    break;
                }
            }
        }
        return new AccessViews.AccessPoint(device.getId().toString(), device.getStoreId().toString(),
                device.getMerchantId().toString(), device.getName(), device.getDirection(), device.getProvider(),
                device.getOnlineStatus(), supported, store.getName(), orderId);
    }

    private Device entryDevice(String scanCode) {
        var device = mapper.deviceByScanCode(scanCode);
        if (device == null || !"ENTRY".equals(device.getDirection())
                || !List.of("ACCESS", "LOCK").contains(device.getDeviceType())) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return device;
    }

    @Override
    public IdempotencyService.Outcome<AccessViews.Operation> requestOpen(String orderId,
            AccessRequests.OpenRequest input, String key) {
        long id = Ids.parse(orderId);
        long userId = CurrentIdentity.customer().id();
        boolean defaultEntry = "DEFAULT_ENTRY".equals(input.mode());
        if (defaultEntry ? input.scanCode() != null : input.scanCode() == null || input.scanCode().isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        var consent = input.startVisitOnSuccess();
        if (consent != null && !consent.isNull() && !consent.isBoolean()) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        boolean auto = consent != null && consent.booleanValue();
        var intent = new java.util.LinkedHashMap<String,Object>();
        if (defaultEntry) intent.put("mode","DEFAULT_ENTRY");
        else intent.put("scanCode",input.scanCode());
        if (auto) intent.put("startVisitOnSuccess",true);
        return idempotency.execute("requestOpen", "POST",
                "/api/v1/app/orders/" + id + "/open-requests", key, intent,
                AccessViews.Operation.class, () -> {
                    var probe = mapper.orderForRead(id);
                    if (probe == null || !probe.getUserId().equals(userId)) {
                        throw new BusinessException(ErrorCode.NOT_FOUND);
                    }
                    mapper.lockCustomer(userId);
                    Integer capacity=mapper.lockOpenStore(probe.getStoreId());
                    if (capacity==null || mapper.entryRestriction(userId,probe.getStoreId(),id,capacity)!=null ||
                            mapper.otherActiveStore(userId,probe.getStoreId())!=null ||
                            mapper.otherPendingEntry(userId,probe.getStoreId())!=null ||
                            mapper.occupancy(probe.getStoreId()).size()+mapper.pendingOpen(probe.getStoreId(),id).size()>=capacity) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    var order = mapper.lockOrder(id, userId);
                    if (order == null) throw new BusinessException(ErrorCode.NOT_FOUND);
                    if (defaultEntry) throw new BusinessException(ErrorCode.CAPABILITY_UNSUPPORTED);
                    var device = entryDevice(input.scanCode());
                    // 扫码入口必须匹配订单门店
                    if (!device.getStoreId().equals(order.getStoreId()) || !device.getMerchantId().equals(order.getMerchantId())) {
                        throw new BusinessException(ErrorCode.NOT_FOUND);
                    }
                    if (!DeviceRules.supportsRemoteOpen(device.getCapabilities())) {
                        throw new BusinessException(ErrorCode.CAPABILITY_UNSUPPORTED);
                    }
                    var store = mapper.store(order.getStoreId());
                    var merchant = mapper.merchant(order.getMerchantId());
                    LocalDateTime now = mapper.lockedNow();
                    boolean admissionAllowed = admissionAllowed(order, store, merchant);
                    var grant = mapper.activeGrant(order.getStoreId(),userId,id,device.getId(),now);
                    if (!"RESERVED".equals(order.getStatus()) || !admissionAllowed
                            || !DeviceRules.openWindow(now, order.getStartAt(), order.getEndAt())
                            || grant == null) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    // Q059：同订单已有未决/成功可消费任务，直接返回原任务
                    var cutoff = now.minusMinutes(DeviceRules.CONFIRM_WINDOW_MINUTES);
                    var existing = mapper.existingOpenOperation(id, userId, cutoff);
                    if (existing != null) {
                        if (!device.getId().equals(existing.getDeviceId())) throw new BusinessException(ErrorCode.STATE_CONFLICT);
                        return new IdempotencyService.Outcome<>(202, view(existing, order, device, store, now));
                    }
                    // 失败任务可安全重试：旧 FAILED 置 SUPERSEDED，新任务使用新业务键，
                    // 唯一键 uk_open_order_unresolved 仍保证同一订单最多一个未决 OPEN。
                    var failed = mapper.latestFailedOpenOperation(id, userId, device.getId());
                    if (failed != null && mapper.supersedeFailedOpen(failed.getId()) != 1) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }

                    var operation = new DeviceOperation();
                    operation.setMerchantId(order.getMerchantId());
                    operation.setStoreId(order.getStoreId());
                    operation.setDeviceId(device.getId());
                    operation.setUserId(userId);
                    operation.setOrderId(id);
                    operation.setOperationNo(DeviceRules.operationNo(now));
                    operation.setAction("OPEN");
                    operation.setBusinessKey("OPEN:" + id + ":" + device.getId() + ":"
                            + operation.getOperationNo());
                    operation.setStatus("PENDING");
                    operation.setAttempts(0L);
                    operation.setAcceptedAt(now);
                    operation.setCredentialId(grant.id());
                    operation.setGeneration(grant.generation());
                    operation.setNextAttemptAt(now);
                    var summary = json.createObjectNode().put("provider", device.getProvider())
                            .put("mockScenario",device.getMockScenario()).put("startVisitOnSuccess",auto);
                    if (grant.passId()!=null) summary.put("passId",grant.passId());
                    operation.setRequestSummary(summary);
                    try {
                        operations.insert(operation);
                    } catch (DuplicateKeyException ex) {
                        var raced = mapper.existingOpenOperation(id, userId, cutoff);
                        if (raced == null) throw new BusinessException(ErrorCode.STATE_CONFLICT);
                        return new IdempotencyService.Outcome<>(202, view(raced, order, device, store, now));
                    }
                    applyMockScenario(operation, device, now);
                    var reloaded = mapper.operation(operation.getId());
                    return new IdempotencyService.Outcome<>(202, view(reloaded, order, device, store, now));
                });
    }

    @Override
    public AccessViews.Operation operation(String operationId) {
        long id = Ids.parse(operationId);
        long userId = CurrentIdentity.customer().id();
        var operation = mapper.operation(id);
        if (operation == null || !"OPEN".equals(operation.getAction())
                || operation.getUserId() == null || operation.getUserId() != userId) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        var order = mapper.orderForRead(operation.getOrderId());
        var device = mapper.device(operation.getDeviceId());
        var store = order == null ? null : mapper.store(order.getStoreId());
        return view(operation, order, device, store, mapper.lockedNow());
    }

    @Override
    public AccessViews.OrderAccess orderAccess(String orderId) {
        long id = Ids.parse(orderId);
        long userId = CurrentIdentity.customer().id();
        var order = mapper.orderForRead(id);
        if (order == null || !order.getUserId().equals(userId)) throw new BusinessException(ErrorCode.NOT_FOUND);
        var store = mapper.store(order.getStoreId());
        var merchant = mapper.merchant(order.getMerchantId());
        LocalDateTime now = mapper.lockedNow();

        // 连续通行窗口：同用户、同门店、已支付且无时间空档的订单合并（Q040/Q041）
        LocalDateTime authorizedEnd = order.getEndAt();
        List<BookingOrder> paid = mapper.activePaidOrders(userId, order.getStoreId());
        boolean extended = true;
        while (extended) {
            extended = false;
            for (var candidate : paid) {
                if (candidate.getStartAt() != null && authorizedEnd != null
                        && candidate.getStartAt().equals(authorizedEnd)
                        && candidate.getEndAt().isAfter(authorizedEnd)) {
                    authorizedEnd = candidate.getEndAt();
                    extended = true;
                }
            }
        }

        List<AccessViews.Credential> credentials = new ArrayList<>();
        for (AccessCredential credential : mapper.credentialsForOrder(id, order.getMerchantId(),
                order.getStoreId(), userId)) {
            var device = mapper.device(credential.getDeviceId());
            List<AccessViews.Window> windows = mapper.windows(credential.getId()).stream()
                    .map(window -> new AccessViews.Window(window.getId().toString(), window.getGeneration(),
                            at(window.getValidFrom()), at(window.getValidTo()),
                            window.getBasisOrderIds() == null ? List.of() : window.getBasisOrderIds()))
                    .toList();
            credentials.add(new AccessViews.Credential(credential.getId().toString(),
                    credential.getDeviceId().toString(), credential.getUserId().toString(),
                    credential.getCredentialType(), credential.getGeneration(), credential.getObservedGeneration(),
                    credential.getObservedStatus(), windows, credential.getLastError(),
                    device == null ? "MOCK" : device.getProvider()));
        }

        String reason = null;
        if (!"RESERVED".equals(order.getStatus())) reason = "ORDER_NOT_ACTIVE";
        else if (store == null || !"OPEN".equals(store.getStatus())) reason = "STORE_CLOSED";
        else if (Boolean.TRUE.equals(store.getAdmissionPaused())) reason = "ADMISSION_PAUSED";
        else if (merchant == null || !"ACTIVE".equals(merchant.getStatus())) reason = "MERCHANT_DISABLED";
        else if (Boolean.TRUE.equals(mapper.blockedCustomer(order.getMerchantId(), userId))) reason = "MERCHANT_BLOCKED";
        else if (!now.isBefore(order.getEndAt())) reason = "OUTSIDE_ACCESS_WINDOW";
        else {
            var grants = mapper.grants(order.getStoreId(),userId,id,null,now);
            if (grants.isEmpty()) reason = "ACCESS_UNAVAILABLE";
            else if (grants.getFirst().reason()!=null) {
                // A waiting or not-yet-open entrance takes precedence over a different, revoked lock.
                var reasons=grants.stream().map(AccessMapper.Grant::reason).toList();
                if (reasons.contains("OUTSIDE_ACCESS_WINDOW") || (reasons.contains("ACCESS_PENDING")
                        && !DeviceRules.openWindow(now,order.getStartAt(),order.getEndAt()))) reason="OUTSIDE_ACCESS_WINDOW";
                else if (reasons.contains("ACCESS_PENDING")) reason="ACCESS_PENDING";
                else reason=grants.getFirst().reason();
            }
        }
        if (reason==null) reason=mapper.entryRestriction(userId,order.getStoreId(),id,store.getCapacity());
        return new AccessViews.OrderAccess(order.getId().toString(), at(authorizedEnd), credentials,
                reason==null, reason, reason==null && gateway.orElse(null) instanceof StudioGateway studio
                        && studio.hasPassword(id,userId), at(order.getStartAt().minusMinutes(DeviceRules.EARLY_OPEN_MINUTES)),
                store==null ? null : store.getServicePhone(), "ADMISSION_PAUSED".equals(reason) ? store.getPauseReason() : null);
    }

    // ---------- 内部 ----------

    private void applyMockScenario(DeviceOperation operation, Device device, LocalDateTime now) {
        if (!"MOCK".equals(device.getProvider())) return;
        if (gateway.isPresent()) {
            gateway.get().open(device.getId(), operation.getId());
            return;
        }
        switch (device.getMockScenario() == null ? "SUCCESS" : device.getMockScenario()) {
            case "SUCCESS" -> {
                if (operations.markSucceeded(operation.getId(), now, now, "{\"mock\":\"SUCCESS\"}") != 1)
                    throw new IllegalStateException("Missing Mock OPEN operation");
                if (operation.requestedAutoEntry() && !visits.consumeOpenReceipt(operation.getId(), null))
                    throw new BusinessException(ErrorCode.STATE_CONFLICT);
            }
            case "FAILURE" -> operations.markFailed(operation.getId(), now, "MOCK_FAILURE", "模拟设备执行失败",
                    "{\"mock\":\"FAILURE\"}");
            default -> { /* EXECUTED_TIMEOUT/DELAYED_EVENT/OFFLINE_RECOVERY 保留 PENDING，等 Mock 事件注入 */ }
        }
    }

    private boolean admissionAllowed(BookingOrder order, Store store, Merchant merchant) {
        return store != null && "OPEN".equals(store.getStatus())
                && !Boolean.TRUE.equals(store.getAdmissionPaused())
                && merchant != null && "ACTIVE".equals(merchant.getStatus())
                && !Boolean.TRUE.equals(mapper.blockedCustomer(order.getMerchantId(), order.getUserId()));
    }

    private AccessViews.Operation view(DeviceOperation operation, BookingOrder order, Device device, Store store,
                                       LocalDateTime now) {
        if (operation == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        boolean admissionAllowed = order != null && store != null
                && admissionAllowed(order, store, mapper.merchant(order.getMerchantId()));
        boolean canConfirm = !operation.requestedAutoEntry() && operation.getEntryVisitGuard()==null && order != null && device!=null
                && mapper.validReceipt(operation,now)
                && DeviceRules.canConfirmEntry(operation.getStatus(), order.getStatus(), operation.getExecutedAt(),
                        order.getStartAt(), order.getEndAt(), admissionAllowed, now);
        boolean retryAllowed = order != null
                && DeviceRules.retryAllowed(operation.getStatus(), order.getEndAt(), now);
        Long visitId = operation.getEntryVisitGuard();
        String autoState = "NOT_REQUESTED";
        if (operation.requestedAutoEntry()) {
            if (visitId != null) autoState = "STARTED";
            else if (List.of("PENDING","RUNNING").contains(operation.getStatus())) autoState = "PENDING";
            else autoState = "REVIEW_REQUIRED";
        }
        return new AccessViews.Operation(operation.getId().toString(), operation.getOperationNo(),
                operation.getDeviceId().toString(), operation.getOrderId().toString(), operation.getAction(),
                operation.getStatus(), device == null ? "MOCK" : device.getProvider(),
                at(operation.getAcceptedAt()), at(operation.getExecutedAt()), at(operation.getReceivedAt()),
                operation.getErrorCode(), operation.getErrorMessage(), canConfirm,
                at(DeviceRules.confirmEntryExpiresAt(operation.getExecutedAt())), retryAllowed,
                visitId == null ? null : visitId.toString(), visitId == null ? null : at(mapper.visitStartedAt(visitId)), autoState);
    }

    private OffsetDateTime at(LocalDateTime utc) { return utc == null ? null : utc.atOffset(ZoneOffset.UTC); }
}
