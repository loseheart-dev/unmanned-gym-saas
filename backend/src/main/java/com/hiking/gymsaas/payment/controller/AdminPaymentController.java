package com.hiking.gymsaas.payment.controller;

import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.payment.model.vo.PaymentViews;
import com.hiking.gymsaas.payment.service.PaymentQueryService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** §9.6/§9.7 后台收退款流水：ADMIN 或 FINANCE_READ，商家隔离来自 JWT。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/admin/payments")
public class AdminPaymentController {
    private final PaymentQueryService payments;

    public AdminPaymentController(PaymentQueryService payments) { this.payments = payments; }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('FINANCE_READ')")
    public ApiResponse<PageResult<PaymentViews.Payment>> list(@Valid PageQuery page,
            @RequestParam(required = false) String storeId,
            @RequestParam(required = false) String userId,
            @RequestParam(required = false) String kind,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return ApiResponse.ok(payments.adminList(page, storeId, userId, kind, from, to));
    }

    @GetMapping("/{paymentId}")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('FINANCE_READ')")
    public ApiResponse<PaymentViews.Payment> detail(@PathVariable String paymentId) {
        return ApiResponse.ok(payments.adminDetail(paymentId));
    }
}
