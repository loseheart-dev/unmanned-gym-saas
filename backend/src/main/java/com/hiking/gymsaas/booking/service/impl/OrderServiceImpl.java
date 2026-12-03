package com.hiking.gymsaas.booking.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hiking.gymsaas.booking.mapper.AdminOrderMapper;
import com.hiking.gymsaas.booking.mapper.BookingMapper;
import com.hiking.gymsaas.booking.mapper.BookingOrderMapper;
import com.hiking.gymsaas.booking.model.dto.CancelRequests;
import com.hiking.gymsaas.booking.model.dto.OrderRequests;
import com.hiking.gymsaas.booking.model.entity.BookingOrder;
import com.hiking.gymsaas.booking.model.vo.CancelViews;
import com.hiking.gymsaas.booking.model.vo.OrderViews;
import com.hiking.gymsaas.booking.service.OrderRules;
import com.hiking.gymsaas.booking.service.OrderService;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.util.Ids;
import com.hiking.gymsaas.operation.mapper.ReviewTaskMapper;
import com.hiking.gymsaas.operation.service.AuditService;
import com.hiking.gymsaas.payment.model.entity.PaymentRecord;
import com.hiking.gymsaas.payment.service.PaymentService;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * §6 首闭环订单：创建/支付/查询（Q030–Q039）与取消/退款（Q067–Q074）。
 *
 * <p>锁顺序与资格复核严格遵循 {@code database/transaction_patterns.sql}：写事务内所有判断当前读，
 * 取消用条件 UPDATE 与支付确认互斥；已支付取消按 Q071 先确认无未完成撤权再退款释放，
 * 撤权未知时转 CANCEL_PENDING，不提前退款/释放。
 */
@Service
@Profile("!bootstrap")
public class OrderServiceImpl implements OrderService {
    private final BookingMapper reader;
    private final BookingOrderMapper orders;
    private final AdminOrderMapper adminOrders;
    private final ReviewTaskMapper reviewTasks;
    private final PaymentService payments;
    private final IdempotencyService idempotency;
    private final AuditService audit;
    private final ObjectMapper json;

    public OrderServiceImpl(BookingMapper reader, BookingOrderMapper orders, AdminOrderMapper adminOrders,
                            ReviewTaskMapper reviewTasks, PaymentService payments,
                            IdempotencyService idempotency, AuditService audit, ObjectMapper json) {
        this.reader = reader;
        this.orders = orders;
        this.adminOrders = adminOrders;
        this.reviewTasks = reviewTasks;
        this.payments = payments;
        this.idempotency = idempotency;
        this.audit = audit;
        this.json = json;
    }

    @Override
    public IdempotencyService.Outcome<OrderViews.Order> create(OrderRequests.Create input, String key) {
        long userId = CurrentIdentity.customer().id();
        long slotId = Ids.parse(input.slotId());
        return idempotency.execute("createOrder", "POST", "/api/v1/app/orders", key, input,
                OrderViews.Order.class, () -> {
                    // 先无锁读取归属，再按 transaction_patterns 的顺序加锁并全部当前读复核
                    var slotProbe = reader.slotForRead(slotId);
                    if (slotProbe == null) throw new BusinessException(ErrorCode.SLOT_UNAVAILABLE);
                    var storeProbe = reader.storeForRead(slotProbe.getStoreId());
                    if (storeProbe == null) throw new BusinessException(ErrorCode.NOT_FOUND);
                    long merchantId = storeProbe.getMerchantId();

                    reader.lockCustomerUser(userId);
                    reader.ensureMerchantCustomer(merchantId, userId);
                    var customer = reader.lockMerchantCustomer(merchantId, userId);
                    var store = reader.lockStoreConfig(storeProbe.getId(), merchantId);
                    if (store == null) throw new BusinessException(ErrorCode.SLOT_UNAVAILABLE);
                    var slot = reader.lockSlotScoped(slotId, merchantId, store.getId());
                    if (slot == null) throw new BusinessException(ErrorCode.SLOT_UNAVAILABLE);
                    // 锁内当前时间：时段开始与支付截止都用同一个时间基准
                    LocalDateTime now = reader.lockedNow();

                    if (!"OPEN".equals(slot.getStatus()) || !OrderRules.slotInBookingWindow(now, slot.getStartAt())) {
                        throw new BusinessException(ErrorCode.SLOT_UNAVAILABLE);
                    }
                    var merchant = reader.merchant(merchantId);
                    if (merchant == null || !"ACTIVE".equals(merchant.status())
                            || !"OPEN".equals(store.getStatus())
                            || Boolean.TRUE.equals(store.getAdmissionPaused())) {
                        throw new BusinessException(ErrorCode.SLOT_UNAVAILABLE);
                    }
                    if (customer != null) {
                        if (Boolean.TRUE.equals(customer.blocked())) {
                            throw new BusinessException(ErrorCode.MERCHANT_BLOCKED);
                        }
                        if (customer.bookingRestrictedUntil() != null
                                && customer.bookingRestrictedUntil().isAfter(now)) {
                            throw new BusinessException(ErrorCode.BOOKING_RESTRICTED);
                        }
                    }
                    if (reader.outstandingPayment(merchantId, userId) != null) {
                        throw new BusinessException(ErrorCode.OUTSTANDING_PAYMENT);
                    }
                    if (!reader.lockOverlappingOrders(userId, slot.getStartAt(), slot.getEndAt()).isEmpty()) {
                        throw new BusinessException(ErrorCode.BOOKING_OVERLAP);
                    }
                    if (reader.holdCapacity(slotId, merchantId, store.getId()) != 1) {
                        throw new BusinessException(ErrorCode.SLOT_UNAVAILABLE);
                    }

                    var order = new BookingOrder();
                    order.setMerchantId(merchantId);
                    order.setStoreId(store.getId());
                    order.setUserId(userId);
                    order.setSlotId(slotId);
                    order.setOrderNo(OrderRules.orderNo(now));
                    order.setBenefitType("TIME_FEE");
                    order.setStartAt(slot.getStartAt());
                    order.setEndAt(slot.getEndAt());
                    order.setPayDeadline(OrderRules.payDeadline(now, slot.getStartAt()));
                    // 金额取该时段价格（4.15 可按时段调价），回退门店默认价；客户端永远不能传入金额
                    order.setBaseAmountCent(slot.getPriceCent() != null ? slot.getPriceCent()
                            : OrderRules.baseAmount(store));
                    order.setOvertimePriceCent(store.getOvertimePriceCent());
                    order.setOvertimeCapCent(store.getOvertimeCapCent());
                    order.setRuleSnapshot(json.valueToTree(OrderRules.ruleSnapshot(store, merchant.name())));
                    order.setStatus("PENDING_PAYMENT");
                    order.setCapacityHeld(true);
                    order.setCancelStage("NONE");
                    order.setReviewRequired(false);
                    orders.insert(order);
                    return new IdempotencyService.Outcome<>(201, view(order, store.getName()));
                });
    }

    @Override
    public PageResult<OrderViews.Order> listMine(PageQuery query, String status) {
        long userId = CurrentIdentity.customer().id();
        var filter = new LambdaQueryWrapper<BookingOrder>()
                .eq(BookingOrder::getUserId, userId)
                .eq(status != null && !status.isBlank(), BookingOrder::getStatus, status)
                .orderByDesc(BookingOrder::getCreatedAt, BookingOrder::getId);
        var page = orders.selectPage(query.toPage(), filter);
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                withStoreNames(page.getRecords()));
    }

    @Override
    public OrderViews.Order getMine(String orderId) {
        long userId = CurrentIdentity.customer().id();
        var order = orders.selectById(Ids.parse(orderId));
        if (order == null || !order.getUserId().equals(userId)) throw new BusinessException(ErrorCode.NOT_FOUND);
        return withStoreNames(List.of(order)).get(0);
    }

    @Override
    public IdempotencyService.Outcome<OrderViews.OrderConfirmation> mockPayment(String orderId, String key) {
        long id = Ids.parse(orderId);
        long userId = CurrentIdentity.customer().id();
        return idempotency.execute("confirmMockPayment", "POST",
                "/api/v1/app/orders/" + id + "/mock-payment", key, Map.of(), OrderViews.OrderConfirmation.class,
                () -> {
                    var probe = orders.selectById(id);
                    if (probe == null || !probe.getUserId().equals(userId)) {
                        throw new BusinessException(ErrorCode.NOT_FOUND);
                    }
                    var order = orders.lockOrderScoped(id, probe.getMerchantId(), userId);
                    if (order == null) throw new BusinessException(ErrorCode.NOT_FOUND);
                    // 支付边界用锁内 DB 当前时间，与订单行锁串行
                    LocalDateTime now = reader.lockedNow();
                    boolean zero = order.getBaseAmountCent() == null || order.getBaseAmountCent() == 0;
                    if ("PENDING_PAYMENT".equals(order.getStatus())) {
                        if (!OrderRules.paymentAllowed(now, order.getPayDeadline())) {
                            throw new BusinessException(ErrorCode.PAYMENT_EXPIRED);
                        }
                        if (orders.confirmOrder(id, order.getMerchantId(), userId, now) != 1) {
                            // 行锁内状态已变（并发确认/过期），按最终状态返回或报过期
                            var current = orders.selectById(id);
                            if (current != null && List.of("RESERVED", "IN_USE", "FINISHED")
                                    .contains(current.getStatus())) {
                                return confirmation(current, zero);
                            }
                            throw new BusinessException(ErrorCode.PAYMENT_EXPIRED);
                        }
                        PaymentRecord payment = zero ? null
                                : payments.recordOrderFee(order.getMerchantId(), userId, id,
                                        order.getBaseAmountCent());
                        var reloaded = orders.selectById(id);
                        return new IdempotencyService.Outcome<>(200, new OrderViews.OrderConfirmation(
                                withStoreNames(List.of(reloaded)).get(0),
                                payment == null ? null : payment(payment), zero));
                    }
                    if (List.of("RESERVED", "IN_USE", "FINISHED").contains(order.getStatus())) {
                        // 换键重复确认：返回原流水，不重复收费
                        return confirmation(order, zero);
                    }
                    throw new BusinessException(ErrorCode.PAYMENT_EXPIRED);
                });
    }

    private IdempotencyService.Outcome<OrderViews.OrderConfirmation> confirmation(BookingOrder order,
                                                                                  boolean zero) {
        PaymentRecord existing = payments.orderReceipt(order.getId());
        return new IdempotencyService.Outcome<>(200, new OrderViews.OrderConfirmation(
                withStoreNames(List.of(order)).get(0), existing == null ? null : payment(existing), zero));
    }

    // ---------- 6.5 顾客申请取消 ----------

    @Override
    public IdempotencyService.Outcome<OrderViews.Order> cancelMine(String orderId,
                                                                   CancelRequests.CustomerCancel input,
                                                                   String key) {
        long id = Ids.parse(orderId);
        long userId = CurrentIdentity.customer().id();
        return idempotency.execute("cancelOrder", "POST",
                "/api/v1/app/orders/" + id + "/cancellation", key, Map.of("reason", input.reason()),
                OrderViews.Order.class, () -> {
                    var probe = orders.selectById(id);
                    if (probe == null || !probe.getUserId().equals(userId)) {
                        throw new BusinessException(ErrorCode.NOT_FOUND);
                    }
                    var order = orders.lockOrderScoped(id, probe.getMerchantId(), userId);
                    if (order == null) throw new BusinessException(ErrorCode.NOT_FOUND);
                    LocalDateTime now = reader.lockedNow();
                    var mode = OrderRules.cancelMode(order.getStatus(), order.getStartAt(), now);
                    return switch (mode) {
                        case ALREADY_CANCELLED ->
                                new IdempotencyService.Outcome<>(202, viewReloaded(id));
                        case ALREADY_CANCEL_PENDING -> {
                            // P1 收尾：撤权/开门命令确认完成后，同事务完成退款、释放名额与订单终态
                            completePendingCancel(order, userId, now);
                            yield new IdempotencyService.Outcome<>(202, viewReloaded(id));
                        }
                        case NOT_CANCELLABLE -> throw new BusinessException(ErrorCode.STATE_CONFLICT);
                        case UNPAID_CANCEL -> {
                            if (orders.cancelUnpaidScoped(id, order.getMerchantId(), userId, now,
                                    input.reason()) != 1) {
                                throw new BusinessException(ErrorCode.STATE_CONFLICT);
                            }
                            reader.releaseCapacity(order.getSlotId(), order.getMerchantId(),
                                    order.getStoreId());
                            yield new IdempotencyService.Outcome<>(202, viewReloaded(id));
                        }
                        case PAID_CANCEL -> {
                            // Q071：先确认没有未完成的撤权/开门命令，未知时转取消处理中
                            if (reader.pendingOrderOperations(id, userId) > 0) {
                                orders.markCancelPendingScoped(id, order.getMerchantId(), userId, now,
                                        input.reason());
                                yield new IdempotencyService.Outcome<>(202, viewReloaded(id));
                            }
                            if (orders.cancelPaidScoped(id, order.getMerchantId(), userId, now,
                                    input.reason()) != 1) {
                                throw new BusinessException(ErrorCode.STATE_CONFLICT);
                            }
                            refundOrderFee(order);
                            reader.releaseCapacity(order.getSlotId(), order.getMerchantId(),
                                    order.getStoreId());
                            yield new IdempotencyService.Outcome<>(202, viewReloaded(id));
                        }
                    };
                });
    }

    // ---------- 6.9 商家故障取消 / 6.10 商家退预约费 ----------

    @Override
    @PreAuthorize("hasRole('ADMIN')")
    public IdempotencyService.Outcome<OrderViews.Order> adminCancel(String orderId,
            CancelRequests.AdminCancel input, String key) {
        long id = Ids.parse(orderId);
        long merchantId = CurrentIdentity.merchantId();
        long adminId = CurrentIdentity.admin().id();
        return idempotency.execute("adminCancelOrder", "POST",
                "/api/v1/admin/orders/" + id + "/cancellation", key,
                Map.of("reviewTaskId", input.reviewTaskId(), "reason", input.reason()),
                OrderViews.Order.class, () -> {
                    long taskId = Ids.parse(input.reviewTaskId());
                    var task = reviewTasks.lockScoped(taskId, merchantId);
                    if (task == null || "RESOLVED".equals(task.getStatus())) {
                        throw new BusinessException(ErrorCode.NOT_FOUND);
                    }
                    var order = orders.lockOrderForAdmin(id, merchantId);
                    if (order == null) throw new BusinessException(ErrorCode.NOT_FOUND);
                    if (task.getOrderId() != null && !task.getOrderId().equals(id)) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    LocalDateTime now = reader.lockedNow();
                    // 不能把已到店/已使用事实伪造成未使用（Q073）
                    if (OrderRules.alreadyUsed(order.getStatus())
                            || reader.inStoreVisitsForOrder(id, merchantId, order.getUserId()) > 0) {
                        throw new BusinessException(ErrorCode.ORDER_ALREADY_USED);
                    }
                    switch (order.getStatus()) {
                        case "PENDING_PAYMENT" -> {
                            if (orders.adminCancelUnpaid(id, merchantId, now, input.reason()) != 1) {
                                throw new BusinessException(ErrorCode.STATE_CONFLICT);
                            }
                            reader.releaseCapacity(order.getSlotId(), merchantId, order.getStoreId());
                        }
                        case "RESERVED" -> {
                            if (reader.pendingOrderOperations(id, order.getUserId()) > 0) {
                                orders.adminMarkCancelPending(id, merchantId, now, input.reason());
                            } else {
                                if (orders.adminCancelPaid(id, merchantId, now, input.reason()) != 1) {
                                    throw new BusinessException(ErrorCode.STATE_CONFLICT);
                                }
                                refundOrderFee(order);
                                reader.releaseCapacity(order.getSlotId(), merchantId, order.getStoreId());
                            }
                        }
                        case "CANCELLED" -> { /* 已完成：返回当前状态 */ }
                        case "CANCEL_PENDING" ->
                                completePendingAdminCancel(order, now);
                        default -> throw new BusinessException(ErrorCode.ORDER_ALREADY_USED);
                    }
                    reviewTasks.resolve(taskId, merchantId, "订单故障取消：" + input.reason(), adminId, now);
                    audit.append(merchantId, "ORDER_FAULT_CANCELLED", "ORDER", id, input.reason(),
                            Map.of("summary", "商家核实故障取消预约", "reviewTaskId", taskId));
                    return new IdempotencyService.Outcome<>(202, viewReloaded(id));
                });
    }

    @Override
    @PreAuthorize("hasRole('ADMIN')")
    public IdempotencyService.Outcome<CancelViews.AdminRefundResult> adminRefund(String orderId,
            CancelRequests.AdminRefund input, String key) {
        long id = Ids.parse(orderId);
        long merchantId = CurrentIdentity.merchantId();
        long adminId = CurrentIdentity.admin().id();
        return idempotency.execute("adminRefundOrderFee", "POST",
                "/api/v1/admin/orders/" + id + "/refunds", key,
                Map.of("amountCent", input.amountCent(), "reviewTaskId", input.reviewTaskId(),
                        "reason", input.reason()),
                CancelViews.AdminRefundResult.class, () -> {
                    long taskId = Ids.parse(input.reviewTaskId());
                    var task = reviewTasks.lockScoped(taskId, merchantId);
                    if (task == null || "RESOLVED".equals(task.getStatus())) {
                        throw new BusinessException(ErrorCode.NOT_FOUND);
                    }
                    var order = orders.lockOrderForAdmin(id, merchantId);
                    if (order == null) throw new BusinessException(ErrorCode.NOT_FOUND);
                    if (task.getOrderId() != null && !task.getOrderId().equals(id)) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    // Q073：只处理已核实赔付；未使用取消走 6.5/6.9，不用本接口伪造
                    if (!List.of("IN_USE", "FINISHED", "CANCELLED", "NO_SHOW").contains(order.getStatus())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    var refund = payments.refundOrderFee(merchantId, order.getUserId(), id,
                            input.amountCent());
                    LocalDateTime now = reader.lockedNow();
                    reviewTasks.resolve(taskId, merchantId, "订单赔付退款：" + input.reason(), adminId, now);
                    audit.append(merchantId, "ORDER_FEE_REFUNDED", "ORDER", id, input.reason(),
                            Map.of("summary", "商家退还预约费", "reviewTaskId", taskId,
                                    "amountCent", input.amountCent(),
                                    "remainingRefundableCent", refund.remainingRefundableCent()));
                    return new IdempotencyService.Outcome<>(200,
                            new CancelViews.AdminRefundResult(payment(refund.refund()),
                                    refund.remainingRefundableCent()));
                });
    }

    private void refundOrderFee(BookingOrder order) {
        long amount = order.getBaseAmountCent() == null ? 0 : order.getBaseAmountCent();
        if (amount > 0) {
            // 取消收尾用确定性退款键：重复收尾/回调重试不重复退款
            payments.refundOrderFeeOnce(order.getMerchantId(), order.getUserId(), order.getId(), amount);
        }
    }

    /** 撤权/命令均已确认后，同一事务完成已支付订单的取消收尾。 */
    private void completePendingCancel(BookingOrder order, long userId, LocalDateTime now) {
        if (reader.pendingOrderOperations(order.getId(), userId) > 0) return;
        if (orders.settleCancelPendingScoped(order.getId(), order.getMerchantId(), userId, now) != 1) {
            return;
        }
        refundOrderFee(order);
        reader.releaseCapacity(order.getSlotId(), order.getMerchantId(), order.getStoreId());
    }

    /** 商家取消的撤权确认收尾。 */
    private void completePendingAdminCancel(BookingOrder order, LocalDateTime now) {
        if (reader.pendingOrderOperations(order.getId(), order.getUserId()) > 0) return;
        if (orders.adminSettleCancelPending(order.getId(), order.getMerchantId(), now) != 1) return;
        refundOrderFee(order);
        reader.releaseCapacity(order.getSlotId(), order.getMerchantId(), order.getStoreId());
    }

    @Override
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('ORDER_READ')")
    public PageResult<OrderViews.Order> adminList(PageQuery query, String storeId, String status) {
        var filter = new LambdaQueryWrapper<BookingOrder>()
                .eq(storeId != null && !storeId.isBlank(), BookingOrder::getStoreId,
                        storeId == null || storeId.isBlank() ? null : Ids.parse(storeId))
                .eq(status != null && !status.isBlank(), BookingOrder::getStatus, status)
                .orderByDesc(BookingOrder::getCreatedAt, BookingOrder::getId);
        var page = adminOrders.selectPage(query.toPage(), filter);
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                withStoreNames(page.getRecords()));
    }

    @Override
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('ORDER_READ')")
    public OrderViews.Order adminGet(String orderId) {
        var order = adminOrders.selectById(Ids.parse(orderId));
        if (order == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        return withStoreNames(List.of(order)).get(0);
    }

    // ---------- 视图 ----------

    private OrderViews.Order viewReloaded(long id) {
        var order = orders.selectById(id);
        if (order == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        return withStoreNames(List.of(order)).get(0);
    }

    private List<OrderViews.Order> withStoreNames(List<BookingOrder> orders) {
        if (orders.isEmpty()) return List.of();
        Map<Long, String> names = reader.storeNames(
                        orders.stream().map(BookingOrder::getStoreId).distinct().toList()).stream()
                .collect(Collectors.toMap(BookingMapper.StoreNameRow::id, BookingMapper.StoreNameRow::name));
        return orders.stream().map(order -> view(order, names.get(order.getStoreId()))).toList();
    }

    private OrderViews.Order view(BookingOrder order, String storeName) {
        return new OrderViews.Order(order.getId().toString(), order.getOrderNo(),
                order.getMerchantId().toString(), order.getStoreId().toString(), storeName,
                order.getSlotId().toString(), at(order.getStartAt()), at(order.getEndAt()),
                order.getBenefitType(), order.getBaseAmountCent() == null ? 0 : order.getBaseAmountCent(),
                at(order.getPayDeadline()), order.getStatus(), Boolean.TRUE.equals(order.getCapacityHeld()),
                at(order.getConfirmedAt()), order.getCancelStage(), at(order.getCancelRequestedAt()),
                at(order.getCancelledAt()), order.getCancelReason(), Boolean.TRUE.equals(order.getReviewRequired()),
                order.getRuleSnapshot(), "MOCK",
                order.getMemberCardId() == null ? null : order.getMemberCardId().toString());
    }

    private OrderViews.Payment payment(PaymentRecord record) {
        return new OrderViews.Payment(record.getId().toString(), record.getPaymentNo(), record.getKind(),
                record.getChannel(), record.getAmountCent(), record.getStatus(), at(record.getCompletedAt()));
    }

    private OffsetDateTime at(LocalDateTime utc) { return utc == null ? null : utc.atOffset(ZoneOffset.UTC); }
}
