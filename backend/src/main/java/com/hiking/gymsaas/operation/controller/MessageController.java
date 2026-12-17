package com.hiking.gymsaas.operation.controller;

import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.operation.model.dto.DeskRequests.Message;
import com.hiking.gymsaas.operation.service.impl.InboxService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("!bootstrap")
@RequiredArgsConstructor
public class MessageController {
    private final InboxService messages;

    @GetMapping("/app/messages")
    public ApiResponse<?> inbox(@RequestParam(defaultValue="1") int page) { return ApiResponse.ok(messages.inbox(page)); }

    @PostMapping("/app/messages/{id}/read")
    public ApiResponse<?> read(@PathVariable String id) { return ApiResponse.ok(messages.read(id)); }

    @GetMapping("/admin/messages")
    @PreAuthorize(SupportController.READ)
    public ApiResponse<?> sent(@RequestParam(defaultValue="1") int page) { return ApiResponse.ok(messages.sent(page)); }

    @PostMapping("/admin/messages")
    @PreAuthorize(SupportController.HANDLE)
    public ApiResponse<?> send(@RequestBody @Valid Message input,@RequestHeader("Idempotency-Key") String key) {
        return ApiResponse.ok(messages.send(input,key));
    }
}
