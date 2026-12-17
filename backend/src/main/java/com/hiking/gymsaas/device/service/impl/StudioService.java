package com.hiking.gymsaas.device.service.impl;

import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.security.AuthRateLimiter;
import com.hiking.gymsaas.common.security.DevAccess;
import com.hiking.gymsaas.common.util.Ids;
import com.hiking.gymsaas.device.mapper.AccessMapper;
import com.hiking.gymsaas.device.mapper.StudioMapper;
import com.hiking.gymsaas.device.mapper.StudioMapper.Gate;
import com.hiking.gymsaas.device.service.DeviceAccessService;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import com.hiking.gymsaas.device.service.DeviceGateway;
import java.util.Optional;
import com.hiking.gymsaas.common.security.ExpiringValues;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Short-lived rendezvous only. Biometric data stays in the terminal's memory. */
@Service
@Profile("!bootstrap")
@RequiredArgsConstructor
public class StudioService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Duration TTL = Duration.ofMinutes(3);
    private final Optional<DeviceGateway> gateway;
    private final StudioMapper studio;
    private final AccessMapper orders;
    private final DeviceAccessService access;
    private final ExpiringValues cache;
    private final DevAccess dev;
    private final AuthRateLimiter limiter;

    private void requireEnabled() {
        if (!dev.studio()) throw new BusinessException(ErrorCode.NOT_FOUND);
    }

    public List<Gate> gates(String storeId) {
        requireEnabled();
        return studio.gates(CurrentIdentity.merchantId(), Ids.parse(storeId));
    }

    private Gate gate(String store, String gate) {
        return gates(store).stream().filter(row -> row.id().equals(gate)).findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    public record State(StudioMapper.Snapshot status, boolean camera, Long remaining, boolean protocol) {}

    @Transactional
    public State observe(String storeId, String gateId, Boolean person) {
        gate(storeId, gateId);
        long merchant = CurrentIdentity.merchantId(), store = Ids.parse(storeId), entry = Ids.parse(gateId);
        Long generation = studio.lock(merchant, store);
        Long camera = studio.camera(merchant, store);
        var before = studio.snapshot(merchant, store, entry);
        Long remaining = null;
        if (person != null && camera != null && studio.observe(merchant, store, person) == 1) {
            if (person) gateway.ifPresentOrElse(adapter -> adapter.activity(camera),
                    () -> studio.activity(merchant, store, camera));
            // Accelerated demo: require 20 seconds of continuous observations without a person.
            String key = "studio:quiet:" + merchant + ":" + store + ":" + generation;
            if (person || before.occupants() > 0 || !before.lit() || !before.automatic()) {
                cache.delete(key);
            } else {
                long now = System.currentTimeMillis();
                String first = cache.get(key);
                long start = first == null ? now : Long.parseLong(first);
                cache.set(key, Long.toString(start), Duration.ofSeconds(7));
                remaining = Math.max(0, 20 - (now - start) / 1000);
                if (remaining == 0 && studio.off(merchant, store) > 0) {
                    cache.delete(key);
                    remaining = null;
                }
            }
        }
        return new State(studio.snapshot(merchant, store, entry), camera != null, remaining, gateway.isPresent());
    }

    public Map<String,String> issue(String orderId) {
        requireEnabled();
        long user = CurrentIdentity.customer().id();
        limiter.check("studio-issue", Long.toString(user), 10, 60);
        if (!access.orderAccess(orderId).canRequestOpen()) throw new BusinessException(ErrorCode.STATE_CONFLICT);
        var order = orders.orderForRead(Ids.parse(orderId));
        if (studio.gates(order.getMerchantId(), order.getStoreId()).isEmpty()) {
            throw new BusinessException(ErrorCode.CAPABILITY_UNSUPPORTED);
        }
        String value = user + ":" + order.getId();
        String code = Integer.toString(10000000 + RANDOM.nextInt(90000000));
        String prefix = prefix(order.getMerchantId(), order.getStoreId(), code);
        if (!Boolean.TRUE.equals(cache.setIfAbsent(prefix, value, TTL))) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        }
        cache.set("studio:latest:" + value, code, TTL);
        return Map.of("code", code);
    }

    private String prefix(long merchant, long store, String code) {
        if (code == null || !code.matches("[0-9]{8}")) throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        return "studio:pair:" + merchant + ":" + store + ":" + code;
    }

    public void match(String storeId, String gateId, String code) {
        var entry = gate(storeId, gateId);
        if (!"ONLINE".equals(entry.onlineStatus())) throw new BusinessException(ErrorCode.STATE_CONFLICT);
        limiter.check("studio-match", Long.toString(CurrentIdentity.admin().id()), 20, 60);
        String key = prefix(CurrentIdentity.merchantId(), Ids.parse(storeId), code);
        String value = cache.take(key);
        if (value == null || !code.equals(cache.get("studio:latest:" + value))) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        }
        cache.set("studio:ready:" + value + ":" + code, entry.scanCode(), Duration.ofSeconds(15));
    }

    // The customer must still submit the regular open request, with all reservation checks.
    public Map<String,String> read(String orderId, String code) {
        requireEnabled();
        String value = CurrentIdentity.customer().id() + ":" + Ids.parse(orderId);
        if (code == null || !code.matches("[0-9]{8}") || !code.equals(cache.get("studio:latest:" + value))) {
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        }
        String scan = cache.take("studio:ready:" + value + ":" + code);
        return Map.of("scanCode", scan == null ? "" : scan);
    }
}
