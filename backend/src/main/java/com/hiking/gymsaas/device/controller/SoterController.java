package com.hiking.gymsaas.device.controller;

import com.hiking.gymsaas.common.web.ApiResponse;
import com.hiking.gymsaas.device.model.dto.AccessRequests;
import com.hiking.gymsaas.device.service.DeviceAccessService;
import com.hiking.gymsaas.device.service.impl.SoterService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@Profile("!bootstrap")
@RequestMapping("/app/orders/{order}/soter")
@RequiredArgsConstructor
public class SoterController {
    private final SoterService soter;
    private final DeviceAccessService access;
    public record Challenge(@NotBlank @Pattern(regexp="[A-Za-z0-9_-]{8,64}") String scanCode) {}
    public record Signed(@NotBlank @Pattern(regexp="[A-Za-z0-9_-]{8,64}") String scanCode,
                         @NotBlank @Size(max=8192) String resultJSON,
                         @NotBlank @Size(max=4096) String resultJSONSignature) {
        @Override public String toString() { return "Signed[REDACTED]"; }
    }

    @PostMapping("/challenge")
    public ResponseEntity<?> issue(@PathVariable String order,@Valid @RequestBody Challenge input) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
            ApiResponse.ok(Map.of("challenge",soter.issue(order,input.scanCode()))));
    }

    @PostMapping("/open")
    public ResponseEntity<?> open(@PathVariable String order,@Valid @RequestBody Signed input,
            @RequestHeader("Idempotency-Key") String key) {
        soter.verify(order,input.scanCode(),input.resultJSON(),input.resultJSONSignature());
        var request=new AccessRequests.OpenRequest(input.scanCode(),"SCAN",null);
        var result=access.requestOpen(order,request,key);
        return ResponseEntity.status(result.status()).body(ApiResponse.ok(result.data()));
    }
}
