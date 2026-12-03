package com.hiking.gymsaas.customer.service;

import com.hiking.gymsaas.booking.model.vo.OrderViews;
import com.hiking.gymsaas.common.idempotency.IdempotencyService;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.customer.model.dto.CustomerRequests;
import com.hiking.gymsaas.customer.model.vo.CustomerViews;
import com.hiking.gymsaas.visit.model.vo.VisitViews;

/** §5.1–§5.11 顾客关系、信用、黑名单与后台顾客视图。 */
public interface CustomerService {
    PageResult<CustomerViews.Relation> myRelations(PageQuery query);

    CustomerViews.Relation myRelation(String merchantId);

    PageResult<CustomerViews.CreditEvent> myCreditEvents(String merchantId, PageQuery query);

    PageResult<CustomerViews.Customer> customers(PageQuery query, Boolean blocked, String keyword);

    CustomerViews.Customer customer(String userId);

    PageResult<OrderViews.Order> customerOrders(String userId, PageQuery query);

    PageResult<VisitViews.Visit> customerVisits(String userId, PageQuery query);

    IdempotencyService.Outcome<CustomerViews.BlacklistResult> setBlacklist(String userId,
            CustomerRequests.Blacklist input, String key);

    PageResult<CustomerViews.CreditEvent> creditEvents(String userId, PageQuery query);

    IdempotencyService.Outcome<CustomerViews.CreditEvent> reverse(String creditEventId,
            CustomerRequests.Reversal input, String key);

    IdempotencyService.Outcome<CustomerViews.Customer> releaseRestriction(String userId,
            CustomerRequests.Release input, String key);
}
