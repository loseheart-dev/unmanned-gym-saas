package com.hiking.gymsaas.customer.controller;

import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.customer.model.vo.CustomerViews;
import com.hiking.gymsaas.customer.service.CustomerService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

/** §5.1–§5.3 本人商家关系、信用与欠费。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/app")
public class CustomerAppController {
    private final CustomerService customers;

    public CustomerAppController(CustomerService customers) { this.customers = customers; }

    @GetMapping("/merchant-relations")
    public ApiResponse<PageResult<CustomerViews.Relation>> relations(@Valid PageQuery page) {
        return ApiResponse.ok(customers.myRelations(page));
    }

    @GetMapping("/merchants/{merchantId}/relationship")
    public ApiResponse<CustomerViews.Relation> relation(@PathVariable String merchantId) {
        return ApiResponse.ok(customers.myRelation(merchantId));
    }

    @GetMapping("/merchants/{merchantId}/credit-events")
    public ApiResponse<PageResult<CustomerViews.CreditEvent>> creditEvents(@PathVariable String merchantId,
            @Valid PageQuery page) {
        return ApiResponse.ok(customers.myCreditEvents(merchantId, page));
    }
}
