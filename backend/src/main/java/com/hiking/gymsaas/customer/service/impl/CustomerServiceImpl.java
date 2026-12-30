package com.hiking.gymsaas.customer.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.hiking.gymsaas.account.model.entity.CreditEvent;
import com.hiking.gymsaas.account.model.entity.CustomerUser;
import com.hiking.gymsaas.account.model.entity.MerchantCustomer;
import com.hiking.gymsaas.booking.mapper.BookingOrderMapper;
import com.hiking.gymsaas.booking.model.entity.BookingOrder;
import com.hiking.gymsaas.booking.model.vo.OrderViews;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.util.Ids;
import com.hiking.gymsaas.customer.mapper.CreditEventMapper;
import com.hiking.gymsaas.customer.mapper.CustomerUserMapper;
import com.hiking.gymsaas.customer.mapper.MerchantCustomerMapper;
import com.hiking.gymsaas.customer.model.dto.CustomerRequests;
import com.hiking.gymsaas.customer.model.vo.CustomerViews;
import com.hiking.gymsaas.customer.service.CustomerRules;
import com.hiking.gymsaas.customer.service.CustomerService;
import com.hiking.gymsaas.review.mapper.ReviewTaskMapper;
import com.hiking.gymsaas.review.model.entity.ReviewTaskEntity;
import com.hiking.gymsaas.visit.mapper.VisitMapper;
import com.hiking.gymsaas.visit.model.entity.VisitSession;
import com.hiking.gymsaas.visit.model.vo.VisitViews;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * 顾客信用与黑名单（Q069–Q078）：
 * 信用流水 append-only，冲正必须等额反向且只能用一次、需本商家已核实待办；
 * 黑名单只影响该商家新预约/新入场；客服视图只暴露昵称与欠费，不输出手机号明文。
 */
@Service
@Profile("!bootstrap")
public class CustomerServiceImpl implements CustomerService {
    private final com.hiking.gymsaas.account.service.PhoneCipher phones;
    private final MerchantCustomerMapper relations;
    private final CreditEventMapper creditEvents;
    private final CustomerUserMapper users;
    private final BookingOrderMapper orders;
    private final VisitMapper visits;
    private final ReviewTaskMapper reviewTasks;
    private final IdempotencyService idempotency;

    public CustomerServiceImpl(MerchantCustomerMapper relations, CreditEventMapper creditEvents,
                               CustomerUserMapper users, BookingOrderMapper orders, VisitMapper visits,
                               ReviewTaskMapper reviewTasks, IdempotencyService idempotency,
                               com.hiking.gymsaas.account.service.PhoneCipher phones) {
        this.phones = phones;
        this.relations = relations;
        this.creditEvents = creditEvents;
        this.users = users;
        this.orders = orders;
        this.visits = visits;
        this.reviewTasks = reviewTasks;
        this.idempotency = idempotency;
    }

    // ---------- 5.1–5.3 顾客侧 ----------

    @Override
    public PageResult<CustomerViews.Relation> myRelations(PageQuery query) {
        long userId = CurrentIdentity.customer().id();
        var page = relations.selectPage(query.toPage(), new LambdaQueryWrapper<MerchantCustomer>()
                .eq(MerchantCustomer::getUserId, userId).orderByDesc(MerchantCustomer::getId));
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                page.getRecords().stream().map(this::relationView).toList());
    }

    @Override
    public CustomerViews.Relation myRelation(String merchantId) {
        long userId = CurrentIdentity.customer().id();
        long merchant = Ids.parse(merchantId);
        var relation = relations.relation(merchant, userId);
        if (relation == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        return relationView(relation);
    }

    @Override
    public PageResult<CustomerViews.CreditEvent> myCreditEvents(String merchantId, PageQuery query) {
        long userId = CurrentIdentity.customer().id();
        long merchant = Ids.parse(merchantId);
        if (relations.relation(merchant, userId) == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        return creditPage(merchant, userId, query);
    }

    // ---------- 5.4–5.7 后台顾客 ----------

    @Override
    public PageResult<CustomerViews.Customer> customers(PageQuery query, Boolean blocked, String keyword) {
        long merchantId = CurrentIdentity.merchantId();
        var filter = new LambdaQueryWrapper<MerchantCustomer>()
                .eq(MerchantCustomer::getMerchantId, merchantId)
                .eq(blocked != null, MerchantCustomer::getBlocked, blocked)
                .orderByDesc(MerchantCustomer::getId);
        if (keyword != null && !keyword.isBlank()) {
            if (CustomerRules.isUserIdKeyword(keyword)) {
                filter.eq(MerchantCustomer::getUserId, Ids.parse(keyword));
            } else {
                List<Long> ids = relations.userIdsByNickname(keyword);
                if (ids.isEmpty()) {
                    return new PageResult<>(query.getPage(), query.getPageSize(), 0, List.of());
                }
                filter.in(MerchantCustomer::getUserId, ids);
            }
        }
        var page = relations.selectPage(query.toPage(), filter);
        var totals = page.getRecords().isEmpty() ? Map.<Long, Long>of()
                : relations.spending(merchantId, page.getRecords().stream().map(MerchantCustomer::getUserId).toList())
                        .stream().collect(java.util.stream.Collectors.toMap(
                                MerchantCustomerMapper.Spending::userId, MerchantCustomerMapper.Spending::netCent));
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(), page.getRecords().stream()
                .map(row -> customerView(row, totals.getOrDefault(row.getUserId(), 0L))).toList());
    }

    @Override
    public CustomerViews.Customer customer(String userId) {
        return customerView(loadRelation(userId));
    }

    @Override
    public PageResult<OrderViews.Order> customerOrders(String userId, PageQuery query) {
        long merchantId = CurrentIdentity.merchantId();
        long user = Ids.parse(userId);
        loadRelation(userId);
        var page = orders.selectPage(query.toPage(), new LambdaQueryWrapper<BookingOrder>()
                .eq(BookingOrder::getMerchantId, merchantId)
                .eq(BookingOrder::getUserId, user)
                .orderByDesc(BookingOrder::getCreatedAt, BookingOrder::getId));
        var receipts = orders.receiptsByOrder(page.getRecords());
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                page.getRecords().stream().map(o -> orderView(o, receipts.get(o.getId()))).toList());
    }

    @Override
    public PageResult<VisitViews.Visit> customerVisits(String userId, PageQuery query) {
        long merchantId = CurrentIdentity.merchantId();
        long user = Ids.parse(userId);
        loadRelation(userId);
        var page = visits.selectPage(query.toPage(), new LambdaQueryWrapper<VisitSession>()
                .eq(VisitSession::getMerchantId, merchantId)
                .eq(VisitSession::getUserId, user)
                .orderByDesc(VisitSession::getEntryAt, VisitSession::getId));
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                page.getRecords().stream().map(this::visitView).toList());
    }

    // ---------- 5.8 黑名单 ----------

    @Override
    public IdempotencyService.Outcome<CustomerViews.BlacklistResult> setBlacklist(String userId,
            CustomerRequests.Blacklist input, String key) {
        long id = Ids.parse(userId);
        String path = "/api/v1/admin/customers/" + id + "/blacklist";
        return idempotency.execute("setBlacklist", "PUT", path, key, input,
                CustomerViews.BlacklistResult.class, () -> {
                    long merchantId = CurrentIdentity.merchantId();
                    relations.ensureRelation(merchantId, id);
                    var relation = relations.lockRelation(merchantId, id);
                    if (relation == null) throw new BusinessException(ErrorCode.NOT_FOUND);
                    if (relations.setBlocked(merchantId, id, input.blocked(), input.reason()) != 1) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    return new IdempotencyService.Outcome<>(202,
                            new CustomerViews.BlacklistResult(true, null));
                });
    }

    // ---------- 5.9–5.11 信用 ----------

    @Override
    public PageResult<CustomerViews.CreditEvent> creditEvents(String userId, PageQuery query) {
        long merchantId = CurrentIdentity.merchantId();
        loadRelation(userId);
        return creditPage(merchantId, Ids.parse(userId), query);
    }

    @Override
    public IdempotencyService.Outcome<CustomerViews.CreditEvent> reverse(String creditEventId,
            CustomerRequests.Reversal input, String key) {
        long id = Ids.parse(creditEventId);
        String path = "/api/v1/admin/credit-events/" + id + "/reversal";
        return idempotency.execute("reverseCredit", "POST", path, key, input,
                CustomerViews.CreditEvent.class, () -> {
                    long merchantId = CurrentIdentity.merchantId();
                    var original = creditEvents.lockEvent(id, merchantId);
                    LocalDateTime now = relations.lockedNow();
                    if (original == null || !CustomerRules.canReverse(original, now)) {
                        throw new BusinessException(ErrorCode.NOT_FOUND);
                    }
                    if (creditEvents.reversalCount(id) > 0) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    var task = reviewTasks.selectById(Ids.parse(input.reviewTaskId()));
                    if (task == null || !task.getMerchantId().equals(merchantId)
                            || !"RESOLVED".equals(task.getStatus())
                            || (task.getUserId() != null && !task.getUserId().equals(original.getUserId()))) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    var order = orders.lockOrderScoped(original.getOrderId(), merchantId, original.getUserId());
                    if (order == null || "NO_SHOW".equals(order.getStatus())) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    if (task.getOrderId() != null ? !task.getOrderId().equals(order.getId())
                            : task.getVisitId() == null || creditEvents.visitContainsOrder(task.getVisitId(),
                                    order.getId(), merchantId, original.getUserId()) == 0) {
                        throw new BusinessException(ErrorCode.STATE_CONFLICT);
                    }
                    var reversal = new CreditEvent();
                    reversal.setMerchantId(merchantId);
                    reversal.setUserId(original.getUserId());
                    reversal.setOrderId(original.getOrderId());
                    reversal.setBusinessKey("CREDIT_REVERSAL:" + id);
                    reversal.setScoreDelta(CustomerRules.reversalDelta(original));
                    reversal.setReversalOfId(id);
                    reversal.setReason(input.reason());
                    reversal.setOccurredAt(now);
                    creditEvents.insert(reversal);
                    relations.addCredit(merchantId, original.getUserId(), reversal.getScoreDelta());
                    // Q077：冲正后必须按最近 30 天有效爽约次数重算预约限制，而不是只改分数
                    long recentNoShows = relations.effectiveNoShowPenalties(merchantId, original.getUserId(),
                            now.minusDays(30));
                    var relation = relations.relation(merchantId, original.getUserId());
                    LocalDateTime until = CustomerRules.restrictionAfterReversal(recentNoShows, now,
                            relation == null ? null : relation.getBookingRestrictedUntil(),
                            CustomerRules.noShowLimit(order));
                    if (until == null) {
                        relations.releaseRestriction(merchantId, original.getUserId());
                    } else {
                        relations.applyRestriction(merchantId, original.getUserId(), until);
                    }
                    return new IdempotencyService.Outcome<>(200, creditView(reversal));
                });
    }

    @Override
    public IdempotencyService.Outcome<CustomerViews.Customer> releaseRestriction(String userId,
            CustomerRequests.Release input, String key) {
        long id = Ids.parse(userId);
        String path = "/api/v1/admin/customers/" + id + "/booking-restriction-release";
        return idempotency.execute("releaseBookingRestriction", "POST", path, key, input,
                CustomerViews.Customer.class, () -> {
                    long merchantId = CurrentIdentity.merchantId();
                    if (relations.lockRelation(merchantId, id) == null) {
                        throw new BusinessException(ErrorCode.NOT_FOUND);
                    }
                    relations.releaseRestriction(merchantId, id);
                    return new IdempotencyService.Outcome<>(200, customerView(loadRelation(userId)));
                });
    }

    // ---------- 内部 ----------

    private MerchantCustomer loadRelation(String userId) {
        long merchantId = CurrentIdentity.merchantId();
        long id = Ids.parse(userId);
        var relation = relations.relation(merchantId, id);
        if (relation == null) throw new BusinessException(ErrorCode.NOT_FOUND);
        return relation;
    }

    private PageResult<CustomerViews.CreditEvent> creditPage(long merchantId, long userId, PageQuery query) {
        var page = creditEvents.selectPage(query.toPage(), new LambdaQueryWrapper<CreditEvent>()
                .eq(CreditEvent::getMerchantId, merchantId)
                .eq(CreditEvent::getUserId, userId)
                .orderByDesc(CreditEvent::getOccurredAt, CreditEvent::getId));
        return new PageResult<>(page.getCurrent(), page.getSize(), page.getTotal(),
                page.getRecords().stream().map(this::creditView).toList());
    }

    private CustomerViews.Relation relationView(MerchantCustomer relation) {
        return new CustomerViews.Relation(relation.getMerchantId().toString(),
                relations.merchantName(relation.getMerchantId()), Boolean.TRUE.equals(relation.getBlocked()),
                relation.getCreditScore() == null ? 100 : relation.getCreditScore(),
                at(relation.getBookingRestrictedUntil()),
                relations.outstanding(relation.getMerchantId(), relation.getUserId()));
    }

    private CustomerViews.Customer customerView(MerchantCustomer relation) {
        long total = relations.spending(relation.getMerchantId(), List.of(relation.getUserId())).stream()
                .mapToLong(MerchantCustomerMapper.Spending::netCent).sum();
        return customerView(relation, total);
    }

    private CustomerViews.Customer customerView(MerchantCustomer relation, long total) {
        var user = users.selectById(relation.getUserId());
        Long inStore = relations.inStoreVisit(relation.getMerchantId(), relation.getUserId());
        return new CustomerViews.Customer(relation.getUserId().toString(),
                user == null ? null : user.getNickname(),
                user == null || user.getPhoneVerifiedAt() == null ? null : phones.mask(user.getPhoneCiphertext()),
                Boolean.TRUE.equals(relation.getBlocked()), relation.getBlockReason(),
                relation.getCreditScore() == null ? 100 : relation.getCreditScore(),
                at(relation.getBookingRestrictedUntil()),
                relations.outstanding(relation.getMerchantId(), relation.getUserId()),
                total, inStore == null ? null : inStore.toString());
    }

    private CustomerViews.CreditEvent creditView(CreditEvent event) {
        return new CustomerViews.CreditEvent(event.getId().toString(), event.getOrderId().toString(),
                event.getScoreDelta(), event.getReversalOfId() == null ? null : event.getReversalOfId().toString(),
                event.getReason(), at(event.getOccurredAt()));
    }

    private OrderViews.Order orderView(BookingOrder order, BookingOrderMapper.Receipt receipt) {
        return new OrderViews.Order(order.getId().toString(), order.getOrderNo(), order.getMerchantId().toString(),
                order.getStoreId().toString(), relations.storeName(order.getStoreId()),
                order.getSlotId().toString(), at(order.getStartAt()), at(order.getEndAt()),
                order.getBenefitType(), order.getBaseAmountCent() == null ? 0 : order.getBaseAmountCent(),
                at(order.getPayDeadline()), order.getStatus(), Boolean.TRUE.equals(order.getCapacityHeld()),
                at(order.getConfirmedAt()), order.getCancelStage(), at(order.getCancelRequestedAt()),
                at(order.getCancelledAt()), order.getCancelReason(), Boolean.TRUE.equals(order.getReviewRequired()),
                order.getRuleSnapshot(), "MOCK",
                order.getMemberCardId() == null ? null : order.getMemberCardId().toString(),
                receipt == null ? null : receipt.channel(), receipt == null ? 0 : receipt.refundableCent());
    }

    private VisitViews.Visit visitView(VisitSession visit) {
        List<String> used = new ArrayList<>(visits.usedOrderIds(visit.getId())
                .stream().map(String::valueOf).toList());
        if (visit.getLastOrderId() != null && !used.contains(visit.getLastOrderId().toString())) {
            used.add(visit.getLastOrderId().toString());
        }
        return new VisitViews.Visit(visit.getId().toString(), visit.getVisitNo(),
                visit.getMerchantId().toString(), visit.getStoreId().toString(), visit.getUserId().toString(),
                visit.getStatus(), at(visit.getEntryAt()), at(visit.getExitAt()), visit.getEntrySource(),
                visit.getExitSource(), at(visit.getAuthorizedEndAt()),
                visit.getLastOrderId() == null ? null : visit.getLastOrderId().toString(),
                used, Boolean.TRUE.equals(visit.getReviewRequired()), visits.exitGrace(visit.getLastOrderId()));
    }

    private OffsetDateTime at(LocalDateTime utc) { return utc == null ? null : utc.atOffset(ZoneOffset.UTC); }
}
