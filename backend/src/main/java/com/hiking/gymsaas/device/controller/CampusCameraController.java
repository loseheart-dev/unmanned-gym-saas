package com.hiking.gymsaas.device.controller;

import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.web.ApiResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("!bootstrap")
@RequestMapping("/admin/campus-camera")
@PreAuthorize("hasRole('ADMIN')")
public class CampusCameraController {
    private final long merchant;
    private final SecretKeySpec key;

    public CampusCameraController(@Value("${MONO_CAMERA_MERCHANT_ID:0}") long merchant,
                                  @Value("${MONO_CAMERA_KEY:}") String secret) {
        this.merchant = merchant;
        this.key = secret.matches("[0-9a-f]{64}")
                ? new SecretKeySpec(HexFormat.of().parseHex(secret), "HmacSHA256") : null;
    }

    private boolean allowed() {
        var user = CurrentIdentity.admin();
        return key != null && merchant > 0 && merchant == user.merchantId()
                && "ADMIN".equals(user.role()) && user.storeIds() == null;
    }

    @GetMapping("/enabled")
    public ApiResponse<Boolean> enabled() {
        return ApiResponse.ok(allowed());
    }

    // The browser must never send its merchant login token to the loopback service.
    @GetMapping("/ticket")
    public ApiResponse<String> ticket() throws GeneralSecurityException {
        if (!allowed()) throw new BusinessException(ErrorCode.NOT_FOUND);
        String payload = "camera-v1." + Instant.now().getEpochSecond() + "." + UUID.randomUUID();
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(key);
        return ApiResponse.ok(payload + "." + HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.US_ASCII))));
    }
}
