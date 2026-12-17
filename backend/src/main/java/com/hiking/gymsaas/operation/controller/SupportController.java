package com.hiking.gymsaas.operation.controller;

import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.operation.model.dto.DeskRequests.*;
import com.hiking.gymsaas.operation.service.impl.ServiceDesk;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("!bootstrap")
@RequiredArgsConstructor
public class SupportController {
    private final ServiceDesk desk;
    static final String READ="hasRole('ADMIN') or hasAuthority('REVIEW_READ')";
    static final String HANDLE="hasRole('ADMIN') or hasAuthority('REVIEW_HANDLE')";

    @GetMapping("/app/support/stores")
    public ApiResponse<?> contact(@RequestParam(required=false) Long orderId,
                                  @RequestParam(required=false) Long visitId) {
        return ApiResponse.ok(desk.memberStores(orderId, visitId));
    }

    @GetMapping("/app/support/payments")
    public ApiResponse<?> payments(@RequestParam(required=false) Long paymentId,
                                   @RequestParam(required=false) Long visitId,
                                   @RequestParam(required=false) Long memberCardId,
                                   @RequestParam(defaultValue="1") int page) {
        return ApiResponse.ok(desk.payments(paymentId, visitId, memberCardId, page));
    }

    @PostMapping("/app/support")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<?> create(@RequestBody @Valid Ticket input,@RequestHeader("Idempotency-Key") String key) {
        return ApiResponse.ok(desk.create(input,key));
    }

    @GetMapping("/app/support")
    public ApiResponse<?> mine(@RequestParam(defaultValue="1") int page) { return ApiResponse.ok(desk.cases(false,page)); }

    @GetMapping("/app/support/{id}")
    public ApiResponse<?> detail(@PathVariable long id) { return ApiResponse.ok(desk.detail(id,false)); }

    @GetMapping("/admin/support")
    @PreAuthorize(READ)
    public ApiResponse<?> list(@RequestParam(defaultValue="1") int page) { return ApiResponse.ok(desk.cases(true,page)); }

    @GetMapping("/admin/support/{id}")
    @PreAuthorize(READ)
    public ApiResponse<?> inspect(@PathVariable long id) { return ApiResponse.ok(desk.detail(id,true)); }

    @GetMapping("/admin/support/stores")
    @PreAuthorize(READ)
    public ApiResponse<?> stores() { return ApiResponse.ok(desk.stores(true)); }

    @PutMapping("/admin/support/stores/{id}")
    @PreAuthorize("hasRole('ADMIN') or hasAuthority('STORE_CONTROL')")
    public ApiResponse<?> contact(@PathVariable long id,@RequestBody @Valid Contact input,@RequestHeader("Idempotency-Key") String key) {
        return ApiResponse.ok(desk.contact(id,input,key));
    }

    @GetMapping("/admin/support/handlers")
    @PreAuthorize(HANDLE)
    public ApiResponse<?> handlers(@RequestParam(required=false) Long storeId) { return ApiResponse.ok(desk.handlers(storeId)); }

    @PostMapping("/admin/review-tasks/{id}/handoff")
    @PreAuthorize(HANDLE)
    public ApiResponse<?> handoff(@PathVariable long id,@RequestBody @Valid Handoff input,@RequestHeader("Idempotency-Key") String key) {
        return ApiResponse.ok(desk.handoff(id,input,key));
    }

    @PostMapping("/admin/support/{id}/reply")
    @PreAuthorize(HANDLE)
    public ApiResponse<?> reply(@PathVariable long id,@RequestBody @Valid Reply input,@RequestHeader("Idempotency-Key") String key) {
        return ApiResponse.ok(desk.reply(id,input,key));
    }
}
