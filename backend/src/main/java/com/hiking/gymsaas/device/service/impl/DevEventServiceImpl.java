package com.hiking.gymsaas.device.service.impl;

import com.hiking.gymsaas.device.service.DeviceGateway;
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
@Profile("(local | mock-demo) & !prod & !production & !real & !bootstrap")
// Receipt processing is shared. Only the separate development controller exposes manual injection.
@org.springframework.boot.autoconfigure.condition.ConditionalOnExpression("${app.security.dev.enabled:false} or ${app.studio.protocol:false}")
public class DevEventServiceImpl implements DevEventService {
    private final DeviceGateway gateway;
    private final AccessMapper access;
    private final DeviceEventMapper events;
    private final DeviceOperationMapper operations;
    private final VisitService visits;
    private final IdempotencyService idempotency;
    private final com.hiking.gymsaas.booking.mapper.CancellationMapper targets;
    private final ObjectMapper json;
    private final org.springframework.transaction.support.TransactionTemplate transactions;

    public DevEventServiceImpl(AccessMapper access, DeviceEventMapper events, DeviceOperationMapper operations,
                               VisitService visits, IdempotencyService idempotency, ObjectMapper json,
                               org.springframework.transaction.PlatformTransactionManager manager, com.hiking.gymsaas.booking.mapper.CancellationMapper targets,
            DeviceGateway gateway) {
        this.gateway = gateway;
        this.targets=targets;
        this.access = access;
        this.events = events;
        this.operations = operations;
        this.visits = visits;
        this.idempotency = idempotency;
        this.json = json;
        this.transactions = new org.springframework.transaction.support.TransactionTemplate(manager);
    }

    @Override
    @PreAuthorize("hasRole('ADMIN')")
    public IdempotencyService.Outcome<AccessViews.EventResult> inject(String deviceId,
            AccessRequests.DevEvent input, String key) {
        long id = Ids.parse(deviceId);
        long merchantId = CurrentIdentity.merchantId();
        String path = "/api/v1/dev/mock/devices/" + id + "/events";
        var receipt = idempotency.execute("injectMockEvent", "POST", path, key, input,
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
                    return new IdempotencyService.Outcome<>(202, result(event, false));
                });
        if (!java.util.Set.of("PENDING","PROCESSING").contains(receipt.data().processingStatus())) return receipt;
        long eventId = Ids.parse(receipt.data().eventId());
        consume(eventId);
        // Keep the original HTTP response replayable even after a background retry changes the inbox status.
        return idempotency.execute("mockEventReceipt","POST",path,key,input,AccessViews.EventResult.class,
                () -> new IdempotencyService.Outcome<>(202,result(events.selectById(eventId),receipt.data().duplicate())));
    }

    @org.springframework.scheduling.annotation.Scheduled(fixedDelayString="${device.events.retry-ms:5000}",
            initialDelayString="${device.events.initial-delay-ms:15000}")
    public void recoverEvents() {
        for (long id : events.ready()) consume(id);
        for (long id : events.readyLights()) transactions.executeWithoutResult(tx -> {
            gateway.deliverLight(id);
        });
        for (long order : targets.pendingVisitTargets()) transactions.executeWithoutResult(tx -> {
            gateway.syncRevocation(order);
        });
    }

    void consume(long id) {
        Long version = transactions.execute(tx -> {
            events.claim(id);
            // Concurrent receipt delivery may help the current attempt. claimed() serializes its effects.
            return events.version(id);
        });
        if (version == null) return;
        try {
            transactions.executeWithoutResult(tx -> {
                var event = events.claimed(id,version);
                if (event == null) return;
                var data = event.getPayloadSummary();
                var input = new AccessRequests.DevEvent(event.getDedupKey(), event.getEventType(),
                        event.getOccurredAt().atOffset(ZoneOffset.UTC),data.path("userId").asText(null),
                        data.path("orderId").asText(null),data.path("operationId").asText(null),
                        data.path("result").asText(null),data.has("generation") ? data.get("generation").asLong() : null,
                        data.has("batteryPercent") ? data.get("batteryPercent").asInt() : null);
                validate(input);
                process(event,input,event.getStoreId(),event.getReceivedAt());
                if (events.complete(event)!=1) throw new IllegalStateException("Event lease expired");
                if ("UNMATCHED".equals(event.getProcessingStatus())) events.review(id);
            });
        } catch (BusinessException ex) {
            if (ex.code().status().is5xxServerError()) {
                events.failed(id,version,"FAILED","业务依赖暂不可用，等待重试");
                return;
            }
            transactions.executeWithoutResult(tx -> {
                if (events.failed(id,version,"UNMATCHED","事件无法匹配当前业务状态")==1) events.review(id);
            });
        } catch (RuntimeException ex) {
            events.failed(id,version,"FAILED","业务事务未提交，等待重试");
        }
    }

    private void validate(AccessRequests.DevEvent input) {
        boolean identity = input.userId() != null || input.orderId() != null;
        boolean result = input.result() != null;
        boolean generation = input.generation() != null;
        boolean battery = input.batteryPercent() != null;
        switch (input.eventType()) {
            case "ENTRY", "EXIT" -> {
                if (input.userId() == null || input.orderId() == null || input.operationId()!=null || result || generation || battery) {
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
                if (identity || input.operationId()!=null || result || generation || battery) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR);
                }
            }
            case "LOW_BATTERY" -> {
                if (input.batteryPercent() == null || input.operationId()!=null || identity || result || generation) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR);
                }
            }
            case "CREDENTIAL_RESULT", "LIGHT_RESULT" -> {
                if (input.operationId() == null || input.result() == null || input.generation() == null
                        || identity || battery) {
                    throw new BusinessException(ErrorCode.VALIDATION_ERROR);
                }
                Ids.parse(input.operationId());
            }
            default -> throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    private void process(DeviceEvent event, AccessRequests.DevEvent input, long storeId, LocalDateTime now) {
        if ("ENTRY".equals(input.eventType())) {
            long user = Ids.parse(input.userId()), order = Ids.parse(input.orderId());
            // Serialize with cleanup before checking the event clock. A late PIN is still a
            // valid receipt for the cleared test, but must never start or correct a visit.
            access.lockCustomer(user);
            if (access.clearedStudioOrder(order, user, event.getDeviceId())) {
                event.setMatchedUserId(user);
                event.setMatchedOrderId(order);
                processed(event, now);
                return;
            }
        }
        if (("ENTRY".equals(input.eventType()) || "EXIT".equals(input.eventType()))
                && java.time.Duration.between(event.getOccurredAt(),event.getReceivedAt()).abs().compareTo(java.time.Duration.ofMinutes(2))>0) {
            unmatched(event,"事件时间需复核");
            return;
        }
            switch (input.eventType()) {
                case "OPEN_RESULT" -> {
                    long id = Ids.parse(input.operationId());
                    // Auto-entry and cleanup both lock the customer before changing the OPEN operation.
                    var probe = access.operation(id);
                    if (probe != null && probe.requestedAutoEntry() && "OPEN".equals(probe.getAction())
                            && probe.getDeviceId().equals(event.getDeviceId())) access.lockCustomer(probe.getUserId());
                    var operation = access.lockOperation(id);
                    if (operation == null || !operation.getDeviceId().equals(event.getDeviceId())
                            || !"OPEN".equals(operation.getAction())) {
                        unmatched(event, "OPEN_RESULT 与命令不匹配");
                        return;
                    }
                    if (!input.result().equals(operation.getStatus()) &&
                            !access.clearedStudioOrder(operation.getOrderId(), operation.getUserId(), event.getDeviceId())) {
                        var executed = event.getOccurredAt();
                        var accepted = operation.getAcceptedAt() == null ? operation.getCreatedAt() : operation.getAcceptedAt();
                        if (executed.isBefore(accepted) || executed.isAfter(now) || executed.isBefore(now.minusMinutes(2))
                                || !now.isBefore(accepted.plusMinutes(5))) {
                            operations.uncertain(operation.getId(),now);
                            unmatched(event,"开门回执时间待复核");
                            return;
                        }
                        int changed = "SUCCEEDED".equals(input.result())
                                ? operations.markSucceeded(operation.getId(), executed, now, "{\"result\":\"SUCCEEDED\"}")
                                : operations.markFailed(operation.getId(), now, "MOCK_FAILURE", "Mock 设备返回失败",
                                        "{\"result\":\"FAILED\"}");
                        if (changed!=1) {
                            unmatched(event,"已有不同命令终态，保留回执复核");
                            return;
                        }
                        if ("SUCCEEDED".equals(input.result()) && operation.requestedAutoEntry()
                                && !visits.consumeOpenReceipt(operation.getId(),event.getId())) {
                            unmatched(event,"开门成功，到店授权或在场事实待复核");
                            return;
                        }
                    }
                    event.setMatchedUserId(operation.getUserId());
                    event.setMatchedOrderId(operation.getOrderId());
                    event.setOperationId(operation.getId());
                    processed(event, now);
                }
                case "ENTRY" -> {
                    visits.confirmDeviceEntry(Ids.parse(input.userId()), Ids.parse(input.orderId()),
                            event.getDeviceId(), event.getId(), event.getOccurredAt());
                    event.setMatchedUserId(Ids.parse(input.userId()));
                    event.setMatchedOrderId(Ids.parse(input.orderId()));
                    processed(event, now);
                }
                case "EXIT" -> {
                    var device = access.device(event.getDeviceId());
                    var order = access.lockOrder(Ids.parse(input.orderId()),Ids.parse(input.userId()));
                    var active = visits.findActive(Ids.parse(input.userId()), storeId);
                    if (device == null || !"ACTIVE".equals(device.getStatus()) || !"EXIT".equals(device.getDirection())
                            || !java.util.List.of("ACCESS","LOCK").contains(device.getDeviceType())
                            || order == null || !order.getStoreId().equals(storeId) || active == null) {
                        unmatched(event, "无可结束的在场记录");
                        return;
                    }
                    visits.finishDeviceVisit(Ids.parse(active.id()),order.getId(),event.getOccurredAt());
                    event.setMatchedUserId(Ids.parse(input.userId()));
                    event.setMatchedOrderId(order.getId());
                    processed(event, now);
                }
                case "ONLINE", "OFFLINE" -> {
                    access.updateOnlineStatus(event.getDeviceId(), input.eventType(), event.getOccurredAt());
                    processed(event, now);
                }
                case "HUMAN_ALARM", "DOOR_LEFT_OPEN" -> {
                    if ("HUMAN_ALARM".equals(input.eventType())) events.noteActivity(event.getId());
                    events.reviewAlarm(event.getId());
                    processed(event, now);
                }
                case "LOW_BATTERY" -> {
                    events.updateBattery(event.getDeviceId(),input.batteryPercent(),event.getOccurredAt());
                    processed(event,now);
                }
                default -> unmatched(event, "设备回执需人工复核");
            }
    }

    private void processed(DeviceEvent event, LocalDateTime now) {
        event.setProcessingStatus("PROCESSED");
        event.setProcessedAt(now);
    }

    private void unmatched(DeviceEvent event, String reason) {
        event.setProcessingStatus("UNMATCHED");
        event.setErrorMessage(reason);
    }

    private Map<String, Object> payload(AccessRequests.DevEvent input) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("mock", true);
        if (input.userId() != null) payload.put("userId", input.userId());
        if (input.orderId() != null) payload.put("orderId", input.orderId());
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
