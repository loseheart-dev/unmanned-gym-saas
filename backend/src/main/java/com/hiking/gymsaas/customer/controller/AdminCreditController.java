package com.hiking.gymsaas.customer.controller;

import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.customer.model.dto.CustomerRequests;
import com.hiking.gymsaas.customer.model.vo.CustomerViews;
import com.hiking.gymsaas.customer.service.CustomerService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** §5.10 冲正误判的爽约信用事件。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/admin/credit-events")
public class AdminCreditController {
    private final CustomerService customers;

    public AdminCreditController(CustomerService customers) { this.customers = customers; }

    @PostMapping("/{creditEventId}/reversal")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<CustomerViews.CreditEvent> reverse(@PathVariable String creditEventId,
            @Valid @RequestBody CustomerRequests.Reversal input,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return ApiResponse.ok(customers.reverse(creditEventId, input, key).data());
    }
}
