package com.hiking.gymsaas.customer.controller;

import com.hiking.gymsaas.booking.model.vo.OrderViews;
import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.customer.model.dto.CustomerRequests;
import com.hiking.gymsaas.customer.model.vo.CustomerViews;
import com.hiking.gymsaas.customer.service.CustomerService;
import com.hiking.gymsaas.visit.model.vo.VisitViews;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** §5.4–§5.9、§5.11 后台顾客视图、黑名单与预约限制解除。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/admin/customers")
public class AdminCustomerController {
    private final CustomerService customers;

    public AdminCustomerController(CustomerService customers) { this.customers = customers; }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('CUSTOMER_READ')")
    public ApiResponse<PageResult<CustomerViews.Customer>> list(@Valid PageQuery page,
            @RequestParam(required = false) Boolean blocked,
            @RequestParam(required = false) String keyword) {
        return ApiResponse.ok(customers.customers(page, blocked, keyword));
    }

    @GetMapping("/{userId}")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('CUSTOMER_READ')")
    public ApiResponse<CustomerViews.Customer> detail(@PathVariable String userId) {
        return ApiResponse.ok(customers.customer(userId));
    }

    @GetMapping("/{userId}/orders")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('ORDER_READ')")
    public ApiResponse<PageResult<OrderViews.Order>> orders(@PathVariable String userId,
            @Valid PageQuery page) {
        return ApiResponse.ok(customers.customerOrders(userId, page));
    }

    @GetMapping("/{userId}/visits")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('VISIT_READ')")
    public ApiResponse<PageResult<VisitViews.Visit>> visits(@PathVariable String userId,
            @Valid PageQuery page) {
        return ApiResponse.ok(customers.customerVisits(userId, page));
    }

    @PutMapping("/{userId}/blacklist")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<CustomerViews.BlacklistResult>> blacklist(@PathVariable String userId,
            @Valid @RequestBody CustomerRequests.Blacklist input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        var result = customers.setBlacklist(userId, input, key);
        return ResponseEntity.status(result.status()).body(ApiResponse.ok(result.data()));
    }

    @GetMapping("/{userId}/credit-events")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('CUSTOMER_READ')")
    public ApiResponse<PageResult<CustomerViews.CreditEvent>> creditEvents(@PathVariable String userId,
            @Valid PageQuery page) {
        return ApiResponse.ok(customers.creditEvents(userId, page));
    }

    @PostMapping("/{userId}/booking-restriction-release")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<CustomerViews.Customer> release(@PathVariable String userId,
            @Valid @RequestBody CustomerRequests.Release input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(customers.releaseRestriction(userId, input, key).data());
    }
}
