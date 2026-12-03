package com.hiking.gymsaas.device.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.util.Ids;
import com.hiking.gymsaas.device.mapper.AccessMapper;
import com.hiking.gymsaas.device.mapper.DeviceEventMapper;
import com.hiking.gymsaas.device.mapper.DeviceOperationMapper;
import com.hiking.gymsaas.device.model.dto.AccessRequests;
import com.hiking.gymsaas.device.model.entity.DeviceEvent;
import com.hiking.gymsaas.device.model.vo.AccessViews;
import com.hiking.gymsaas.device.service.DevEventService;
import com.hiking.gymsaas.visit.service.VisitService;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * 16.3 Mock 事件注入：只向本商家 MOCK 设备注入；按 eventKey 去重后走与真实事件相同的收件箱与处理逻辑。
 *
 * <p>支持的业务处理：OPEN_RESULT 更新命令结果、ENTRY 自动确认入场（Q049）、EXIT 自动确认离场（Q052）、
 * ONLINE/OFFLINE 更新设备观察状态；其余事件只记录事实并标 UNMATCHED，不自动给用户记入场/离场/消费（Q058）。
 */
@Service
@Profile("!bootstrap")
public class DevEventServiceImpl implements DevEventService {
    private final AccessMapper access;
    private final DeviceEventMapper events;
    private final DeviceOperationMapper operations;
    private final VisitService visits;
    private final IdempotencyService idempotency;
    private final ObjectMapper json;

    public DevEventServiceImpl(AccessMapper access, DeviceEventMapper events, DeviceOperationMapper operations,
                               VisitService visits, IdempotencyService idempotency, ObjectMapper json) {
        this.access = access;
        this.events = events;
        this.operations = operations;
        this.visits = visits;
        this.idempotency = idempotency;
        this.json = json;
    }

    @Override
    @PreAuthorize("hasRole('ADMIN')")
    public IdempotencyService.Outcome<AccessViews.EventResult> inject(String deviceId,
            AccessRequests.DevEvent input, String key) {
        long id = Ids.parse(deviceId);
        long merchantId = CurrentIdentity.merchantId();
        return idempotency.execute("injectMockEvent", "POST",
                "/api/v1/dev/mock/devices/" + id + "/events", key, input,
                AccessViews.EventResult.class, () -> {
                    var device = access.device(id);
                    if (device == null || !device.getMerchantId().equals(merchantId)
                            || !"MOCK".equals(device.getProvider())) {
                        throw new BusinessException(ErrorCode.NOT_FOUND);
                    }
                    validate(input);
                    var existing = events.byDedupKey(id, input.eventKey());
                    if (existing != null) return new IdempotencyService.Outcome<>(202, result(existing, true));
                    LocalDateTime now = access.lockedNow();
                    LocalDateTime occurredAt = input.occurredAt().withOffsetSameInstant(ZoneOffset.UTC)
                            .toLocalDateTime();
                    var event = new DeviceEvent();
                    event.setMerchantId(device.getMerchantId());
                    event.setStoreId(device.getStoreId());
                    event.setDeviceId(id);
                    event.setDedupKey(input.eventKey());
                    event.setEventType(input.eventType());
                    event.setOccurredAt(occurredAt);
                    event.setReceivedAt(now);
                    event.setIdentityReliable(input.userId() != null && input.orderId() != null);
                    event.setPayloadSummary(json.valueToTree(payload(input)));
                    event.setProcessingStatus("PENDING");
                    event.setAttempts(0L);
                    event.setNextAttemptAt(now);
                    try {
                        events.insert(event);
                    } catch (DuplicateKeyException ex) {
                        // 当前读确认已提交事件；普通快照读在 REPEATABLE READ 下可能看不到并发提交
                        var raced = events.byDedupKeyForUpdate(id, input.eventKey());
                        if (raced == null) throw new BusinessException(ErrorCode.STATE_CONFLICT);
                        return new IdempotencyService.Outcome<>(202, result(raced, true));
                    }
                    process(event, input, device.getStoreId(), now);
                    return new IdempotencyService.Outcome<>(202, result(event, false));
                });
    }

    private void validate(AccessRequests.DevEvent input) {
        boolean identity = input.userId() != null || input.orderId() != null;
        boolean result = input.result() != null;
        boolean generation = input.generation() != null;
        boolean battery = input.batteryPercent() != null;
        switch (input.eventType()) {
            case "ENTRY", "EXIT" -> {
                if (input.userId() == null || input.orderId() == null || result || generation || battery) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR);
                }
                Ids.parse(input.userId());
                Ids.parse(input.orderId());
            }
            case "OPEN_RESULT" -> {
                if (input.operationId() == null || input.result() == null || identity || generation || battery) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR);
                }
                Ids.parse(input.operationId());
            }
            case "ONLINE", "OFFLINE", "HUMAN_ALARM", "DOOR_LEFT_OPEN" -> {
                if (identity || result || generation || battery) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR);
                }
            }
            case "LOW_BATTERY" -> {
                if (input.batteryPercent() == null || identity || result || generation) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR);
                }
            }
            case "CREDENTIAL_RESULT", "LIGHT_RESULT" -> {
                if (input.operationId() == null || input.result() == null || input.generation() == null
                        || identity) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR);
                }
                Ids.parse(input.operationId());
            }
            default -> throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    private void process(DeviceEvent event, AccessRequests.DevEvent input, long storeId, LocalDateTime now) {
        try {
            switch (input.eventType()) {
                case "OPEN_RESULT" -> {
                    var operation = access.operation(Ids.parse(input.operationId()));
                    if (operation == null || !operation.getDeviceId().equals(event.getDeviceId())
                            || !"OPEN".equals(operation.getAction())) {
                        unmatched(event, "OPEN_RESULT 与命令不匹配");
                        return;
                    }
                    if ("SUCCEEDED".equals(input.result())) {
                        operations.markSucceeded(operation.getId(), now, "{\"result\":\"SUCCEEDED\"}");
                    } else {
                        operations.markFailed(operation.getId(), now, "MOCK_FAILURE", "Mock 设备返回失败",
                                "{\"result\":\"FAILED\"}");
                    }
                    event.setMatchedUserId(operation.getUserId());
                    event.setMatchedOrderId(operation.getOrderId());
                    event.setOperationId(operation.getId());
                    processed(event, now);
                }
                case "ENTRY" -> {
                    visits.confirmDeviceEntry(Ids.parse(input.userId()), Ids.parse(input.orderId()),
                            event.getDeviceId(), event.getOccurredAt());
                    event.setMatchedUserId(Ids.parse(input.userId()));
                    event.setMatchedOrderId(Ids.parse(input.orderId()));
                    processed(event, now);
                }
                case "EXIT" -> {
                    var active = visits.findActive(Ids.parse(input.userId()), storeId);
                    if (active == null) {
                        unmatched(event, "无可结束的在场记录");
                        return;
                    }
                    visits.finishDeviceVisit(Ids.parse(active.id()), event.getOccurredAt());
                    event.setMatchedUserId(Ids.parse(input.userId()));
                    processed(event, now);
                }
                case "ONLINE", "OFFLINE" -> {
                    access.updateOnlineStatus(event.getDeviceId(), input.eventType(), now);
                    processed(event, now);
                }
                default -> unmatched(event, "Mock 事件已记录，未实现自动业务处理");
            }
        } catch (BusinessException ex) {
            unmatched(event, "事件无法匹配当前业务状态");
        }
    }

    private void processed(DeviceEvent event, LocalDateTime now) {
        event.setProcessingStatus("PROCESSED");
        event.setProcessedAt(now);
        events.updateById(event);
    }

    private void unmatched(DeviceEvent event, String reason) {
        event.setProcessingStatus("UNMATCHED");
        event.setErrorMessage(reason);
        events.updateById(event);
    }

    private Map<String, Object> payload(AccessRequests.DevEvent input) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", input.eventType());
        payload.put("occurredAt", input.occurredAt().withOffsetSameInstant(ZoneOffset.UTC).toString());
        payload.put("mock", true);
        if (input.result() != null) payload.put("result", input.result());
        if (input.operationId() != null) payload.put("operationId", input.operationId());
        if (input.generation() != null) payload.put("generation", input.generation());
        if (input.batteryPercent() != null) payload.put("batteryPercent", input.batteryPercent());
        return payload;
    }

    private AccessViews.EventResult result(DeviceEvent event, boolean duplicate) {
        return new AccessViews.EventResult(event.getId().toString(), duplicate, event.getProcessingStatus());
    }
}
