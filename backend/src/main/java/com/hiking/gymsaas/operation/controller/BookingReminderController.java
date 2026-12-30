package com.hiking.gymsaas.operation.controller;

import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.operation.service.impl.BookingReminderService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("!bootstrap")
@RequiredArgsConstructor
@RequestMapping("/app/orders/{orderId}/reminders")
public class BookingReminderController {
    private final BookingReminderService reminders;

    public record Subscription(@NotEmpty @Size(max=2) List<@NotBlank @Size(max=128) String> accepted) {}

    @GetMapping
    public ApiResponse<?> options(@PathVariable long orderId) {
        return ApiResponse.ok(reminders.options(CurrentIdentity.customer().id(),orderId,List.of()));
    }

    @PostMapping
    public ApiResponse<?> subscribe(@PathVariable long orderId,@Valid @RequestBody Subscription input) {
        return ApiResponse.ok(reminders.options(CurrentIdentity.customer().id(),orderId,input.accepted()));
    }
}
