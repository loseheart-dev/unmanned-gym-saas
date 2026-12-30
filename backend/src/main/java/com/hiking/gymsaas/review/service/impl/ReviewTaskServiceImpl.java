package com.hiking.gymsaas.review.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.hiking.gymsaas.booking.mapper.BookingOrderMapper;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.util.Hashes;
import com.hiking.gymsaas.common.util.Ids;
import com.hiking.gymsaas.review.mapper.ReviewTaskMapper;
import com.hiking.gymsaas.review.model.dto.ReviewRequests;
import com.hiking.gymsaas.review.model.entity.ReviewTaskEntity;
import com.hiking.gymsaas.review.model.vo.ReviewViews;
import com.hiking.gymsaas.review.service.ReviewRules;
import com.hiking.gymsaas.review.service.ReviewTaskService;
import com.hiking.gymsaas.visit.service.VisitService;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * 异常待办与人工复核（Q057 Q072 Q093–Q099 Q104）：
 * 所有动作带 updated_at 乐观锁；复核处理/关闭需 REVIEW_HANDLE，时间修正只能 ADMIN；
 * 人工补记必须落在原合法窗口，离场不得未来；证据只保留白名单摘要。
 */
@Service
@Profile("!bootstrap")
public class ReviewTaskServiceImpl implements ReviewTaskService {
    private final ReviewTaskMapper tasks;
    private final VisitService visits;
    private final BookingOrderMapper orders;
    private final IdempotencyService idempotency;
    private final ObjectMapper json;
    private final com.hiking.gymsaas.operation.mapper.QueueMapper history;

    public ReviewTaskServiceImpl(com.hiking.gymsaas.operation.mapper.QueueMapper history, ReviewTaskMapper tasks, VisitService visits, BookingOrderMapper orders,
                                 IdempotencyService idempotency, ObjectMapper json) {
        this.history=history;
        this.tasks = tasks;
        this.visits = visits;
        this.orders = orders;
        this.idempotency = idempotency;
        this.json = json;
    }

    @Override
    public PageResult<ReviewViews.Task> list(String status, PageQuery query) {
        long merchantId = CurrentIdentity.merchantId();
        var filter = new LambdaQueryWrapper<ReviewTaskEntity>()
                .eq(ReviewTaskEntity::getMerchantId, merchantId)
                .eq(status != null && !status.isBlank(), ReviewTaskEntity::getStatus, status)
                .orderByDesc(ReviewTaskEntity::getCreatedAt, ReviewTaskEntity::getId);
        var page = tasks.selectPage(query.toPage(), filter);
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                page.getRecords().stream().map(this::view).toList());
    }

    @Override
    public ReviewViews.Task detail(String taskId) {
        return view(load(taskId));
    }

    @Override
    public IdempotencyService.Outcome<ReviewViews.Task> startProcessing(String taskId,
            ReviewRequests.Processing input, String key) {
        long id = Ids.parse(taskId);
        return idempotency.execute("reviewProcessing", "POST",
                "/api/v1/admin/review-tasks/" + id + "/processing", key, input, ReviewViews.Task.class, () -> {
                    var task = lockForAction(taskId);
                    if ("RESOLVED".equals(task.getStatus())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    LocalDateTime expected = utc(input.expectedUpdatedAt());
                    if ("PROCESSING".equals(task.getStatus())) {
                        if (!expected.equals(task.getUpdatedAt())) {
                            throw new BusinessException(ErrorCode.STATE_CONFLICT);
                        }
                        return new IdempotencyService.Outcome<>(200, view(task));
                    }
                    if (!expected.equals(task.getUpdatedAt())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
                    if (tasks.startProcessing(CurrentIdentity.admin().id(), id, CurrentIdentity.merchantId(), expected, now) != 1) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    history.history(CurrentIdentity.merchantId(),id,CurrentIdentity.admin().id(),"已受理","门店正在处理",true);
                    return new IdempotencyService.Outcome<>(200, view(load(taskId)));
                });
    }

    @Override
    public IdempotencyService.Outcome<ReviewViews.DepartureResult> confirmDeparture(String taskId,
            ReviewRequests.Departure input, String key) {
        long id = Ids.parse(taskId);
        return idempotency.execute("reviewDeparture", "POST",
                "/api/v1/admin/review-tasks/" + id + "/departure-confirmation", key, input,
                ReviewViews.DepartureResult.class, () -> {
                    var task = lockForAction(taskId);
                    long visitId = Ids.parse(input.visitId());
                    if ("RESOLVED".equals(task.getStatus())) throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    if (task.getVisitId() == null || task.getVisitId() != visitId) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    Long version = tasks.settlementVersion(visitId);
                    if (version == null || !version.equals(input.expectedSettlementVersion())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    LocalDateTime exitAt = utc(input.confirmedExitAt());
                    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
                    if (!ReviewRules.validPastTime(exitAt, now)) {
                        throw new BusinessException(ErrorCode.VALIDATION_ERROR);
                    }
                    long newVersion = visits.confirmDeparture(visitId, CurrentIdentity.merchantId(), exitAt);
                    appendEvidence(task, "DEPARTURE", input.reason(), Map.of(
                            "visitId", visitId, "confirmedExitAt", exitAt.toString(),
                            "settlementVersion", newVersion));
                    return new IdempotencyService.Outcome<>(200, new ReviewViews.DepartureResult(
                            view(load(taskId)), input.visitId(), newVersion));
                });
    }

    @Override
    public IdempotencyService.Outcome<ReviewViews.EntryResult> confirmEntry(String taskId,
            ReviewRequests.Entry input, String key) {
        long id = Ids.parse(taskId);
        return idempotency.execute("reviewEntry", "POST",
                "/api/v1/admin/review-tasks/" + id + "/entry-confirmation", key, input,
                ReviewViews.EntryResult.class, () -> {
                    var task = lockForAction(taskId);
                    long orderId = Ids.parse(input.orderId());
                    if (task.getOrderId() != null && task.getOrderId() != orderId) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    var order = orders.selectById(orderId);
                    if (order == null || !order.getMerchantId().equals(CurrentIdentity.merchantId())
                            || (task.getUserId() != null && !task.getUserId().equals(order.getUserId()))) {
                        throw new BusinessException(ErrorCode.NOT_FOUND);
                    }
                    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
                    LocalDateTime entryAt = utc(input.confirmedEntryAt());
                    if (!ReviewRules.validPastTime(entryAt, now)
                            || !com.hiking.gymsaas.device.service.DeviceRules.openWindow(entryAt, order)) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    LocalDateTime exitAt = input.confirmedExitAt() == null || input.confirmedExitAt().isBlank()
                            ? null : utc(input.confirmedExitAt());
                    if (exitAt != null && !ReviewRules.validExitRange(entryAt, exitAt, now)) {
                        throw new BusinessException(ErrorCode.VALIDATION_ERROR);
                    }
                    long visitId = visits.manualEntry(order.getUserId(), orderId, entryAt, exitAt);
                    Long version = tasks.settlementVersion(visitId);
                    appendEvidence(task, "ENTRY", input.reason(), Map.of(
                            "visitId", visitId, "orderId", orderId,
                            "confirmedEntryAt", entryAt.toString()));
                    return new IdempotencyService.Outcome<>(200, new ReviewViews.EntryResult(
                            view(load(taskId)), String.valueOf(visitId), version));
                });
    }

    @Override
    public IdempotencyService.Outcome<ReviewViews.Task> associateEvent(String taskId,
            ReviewRequests.EventAssociation input, String key) {
        long id = Ids.parse(taskId);
        return idempotency.execute("reviewAssociateEvent", "POST",
                "/api/v1/admin/review-tasks/" + id + "/event-association", key, input,
                ReviewViews.Task.class, () -> {
                    var task = lockForAction(taskId);
                    long merchantId = CurrentIdentity.merchantId();
                    long eventId = Ids.parse(input.eventId());
                    long userId = Ids.parse(input.userId());
                    long orderId = Ids.parse(input.orderId());
                    var event = tasks.event(eventId);
                    if (event == null || !event.get("merchant_id").toString().equals(String.valueOf(merchantId))) {
                        throw new BusinessException(ErrorCode.NOT_FOUND);
                    }
                    var order = orders.selectById(orderId);
                    if (order == null || !order.getMerchantId().equals(merchantId)
                            || !order.getUserId().equals(userId)) {
                        throw new BusinessException(ErrorCode.NOT_FOUND);
                    }
                    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
                    tasks.associateEvent(eventId, merchantId, userId, orderId, "人工关联：" + input.reason(), now);
                    appendEvidence(task, "EVENT_ASSOCIATION", input.reason(), Map.of(
                            "eventId", eventId, "orderId", orderId, "userId", userId));
                    return new IdempotencyService.Outcome<>(200, view(load(taskId)));
                });
    }

    @Override
    public IdempotencyService.Outcome<ReviewViews.Task> resolve(String taskId, ReviewRequests.Resolution input,
                                                                String key) {
        long id = Ids.parse(taskId);
        return idempotency.execute("reviewResolve", "POST",
                "/api/v1/admin/review-tasks/" + id + "/resolution", key, input, ReviewViews.Task.class, () -> {
                    var task = lockForAction(taskId);
                    if ("RESOLVED".equals(task.getStatus())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    LocalDateTime expected = utc(input.expectedUpdatedAt());
                    if (!expected.equals(task.getUpdatedAt())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    ensureDependencies(task);
                    LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
                    if (tasks.resolve(id, CurrentIdentity.merchantId(), expected,
                            CurrentIdentity.admin().id(), input.resolution(), now) != 1) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    return new IdempotencyService.Outcome<>(200, view(load(taskId)));
                });
    }

    // ---------- 内部 ----------

    /** 14.7：只有无资金/撤权/资料删除/在场核验副作用的待办，或专用动作已完成，才允许关闭。 */
    private void ensureDependencies(ReviewTaskEntity task) {
        long merchantId = CurrentIdentity.merchantId();
        if (task.getOrderId() != null || task.getVisitId() != null || task.getUserId() != null) {
            if (tasks.pendingDependencies(merchantId, task.getOrderId(), task.getVisitId(),
                    task.getUserId()) > 0) {
                throw new BusinessException(ErrorCode.REVIEW_DEPENDENCY);
            }
        }
        if (task.getMemberCardId() != null
                && tasks.cardRefundPending(merchantId, task.getMemberCardId()) > 0) {
            throw new BusinessException(ErrorCode.REVIEW_DEPENDENCY);
        }
        if ("FACE_DELETE".equals(task.getCategory()) && task.getUserId() != null
                && tasks.faceDeletePending(merchantId, task.getUserId()) > 0) {
            throw new BusinessException(ErrorCode.REVIEW_DEPENDENCY);
        }
        if (task.getVisitId() != null && ReviewRules.presenceCategory(task.getCategory())
                && tasks.visitInStore(merchantId, task.getVisitId()) > 0) {
            throw new BusinessException(ErrorCode.REVIEW_DEPENDENCY);
        }
    }

    private ReviewTaskEntity lockForAction(String taskId) {
        var task=tasks.lockForAction(Ids.parse(taskId),CurrentIdentity.merchantId());
        if (task==null) throw new BusinessException(ErrorCode.NOT_FOUND);
        if (task.getAssigneeAdminId()!=null && task.getAssigneeAdminId()!=CurrentIdentity.admin().id())
            throw new BusinessException(ErrorCode.FORBIDDEN);
        return task;
    }

    private ReviewTaskEntity load(String taskId) {
        long merchantId = CurrentIdentity.merchantId();
        long id = Ids.parse(taskId);
        var task = tasks.task(id, merchantId);
        if (task == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        return task;
    }

    private void appendEvidence(ReviewTaskEntity task, String action, String reason, Map<String, Object> detail) {
        JsonNode current = task.getEvidence();
        ObjectNode node = current != null && current.isObject()
                ? ((ObjectNode) current).deepCopy() : json.createObjectNode();
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("action", action);
        record.put("reason", reason);
        record.put("adminId", CurrentIdentity.admin().id());
        record.put("at", LocalDateTime.now(ZoneOffset.UTC).toString());
        record.putAll(detail);
        node.put("lastReviewAction", json.valueToTree(record));
        try {
            tasks.updateEvidence(task.getId(), task.getMerchantId(), json.writeValueAsString(node),
                    LocalDateTime.now(ZoneOffset.UTC));
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    /** §14.2/§20.8 证据快照 ID：服务端对脱敏证据 JSON 的 SHA-256。 */
    private static String snapshotId(JsonNode evidence) {
        return evidence == null ? null : Hashes.sha256(evidence.toString());
    }

    private LocalDateTime utc(String value) {
        try {
            return OffsetDateTime.parse(value).withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
        } catch (DateTimeParseException ex) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    private ReviewViews.Task view(ReviewTaskEntity task) {
        var evidence = task.getEvidence();
        java.time.OffsetDateTime suggested = null;
        if ("SUSPECTED_EXIT".equals(task.getCategory()) && evidence!=null && evidence.hasNonNull("lastActivity")
                && "CAMERA".equals(evidence.path("source").asText()) && !evidence.has("lastReviewAction")) {
            try { suggested = at(LocalDateTime.parse(evidence.get("lastActivity").asText())); }
            catch (java.time.format.DateTimeParseException ignored) { /* Historic vendor formats are not suggestions. */ }
        }
        return new ReviewViews.Task(task.getId().toString(), task.getCategory(),
                task.getStoreId() == null ? null : task.getStoreId().toString(),
                task.getOrderId() == null ? null : task.getOrderId().toString(),
                task.getVisitId() == null ? null : task.getVisitId().toString(), task.getStatus(),
                at(task.getCreatedAt()),
                ReviewRules.summary(task.getCategory(), task.getVisitId(), task.getOrderId()),
                task.getUserId() == null ? null : task.getUserId().toString(),
                task.getMemberCardId() == null ? null : task.getMemberCardId().toString(),
                task.getResolution(),
                task.getResolvedBy() == null ? null : task.getResolvedBy().toString(),
                at(task.getResolvedAt()), ReviewRules.summarizeEvidence(task.getEvidence(), 300),
                at(task.getUpdatedAt()), snapshotId(task.getEvidence()), task.getAssigneeAdminId(),
                task.getVisitId()==null ? null : tasks.settlementVersion(task.getVisitId()), suggested);
    }

    private java.time.OffsetDateTime at(LocalDateTime utc) {
        return utc == null ? null : utc.atOffset(ZoneOffset.UTC);
    }
}
