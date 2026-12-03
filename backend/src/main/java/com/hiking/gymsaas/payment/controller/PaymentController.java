package com.hiking.gymsaas.payment.controller;

import com.hiking.gymsaas.common.page.PageQuery;
import com.hiking.gymsaas.common.page.PageResult;
import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.payment.model.vo.PaymentViews;
import com.hiking.gymsaas.payment.service.PaymentQueryService;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

/** §9.4/§9.5 本人收退款流水。 */
@RestController
@Profile("!bootstrap")
@RequestMapping("/app/payments")
public class PaymentController {
    private final PaymentQueryService payments;

    public PaymentController(PaymentQueryService payments) { this.payments = payments; }

    @GetMapping
    public ApiResponse<PageResult<PaymentViews.Payment>> list(@Valid PageQuery page,
                                                              @RequestParam(required = false) String kind) {
        return ApiResponse.ok(payments.listMine(page, kind));
    }

    @GetMapping("/{paymentId}")
    public ApiResponse<PaymentViews.Payment> detail(@PathVariable String paymentId) {
        return ApiResponse.ok(payments.mine(paymentId));
    }
}
