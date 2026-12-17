package com.hiking.gymsaas.device.service.impl;

import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.security.CurrentIdentity;
import com.hiking.gymsaas.common.security.AuthRateLimiter;
import com.hiking.gymsaas.common.security.DevAccess;
import com.hiking.gymsaas.common.util.Ids;
import com.hiking.gymsaas.device.mapper.StudioMapper;
import com.hiking.gymsaas.device.mapper.StudioMapper.Gate;
import java.time.Duration;
import com.hiking.gymsaas.common.security.StoreScope;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import com.hiking.gymsaas.device.service.DeviceGateway;
import java.util.Optional;
import com.hiking.gymsaas.common.security.ExpiringValues;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("!bootstrap")
@RequiredArgsConstructor
public class StudioService {
    private final Optional<DeviceGateway> gateway;
    private final StudioMapper studio;
    private final ExpiringValues cache;
    private final DevAccess dev;
    private final AuthRateLimiter limiter;

    private void requireEnabled() {
        if (!dev.studio()) throw new BusinessException(ErrorCode.NOT_FOUND);
    }

    public List<Gate> gates(String storeId) {
        requireEnabled();
        StoreScope.check(Ids.parse(storeId));
        return studio.gates(CurrentIdentity.merchantId(), Ids.parse(storeId));
    }

    private Gate gate(String store, String gate) {
        return gates(store).stream().filter(row -> row.id().equals(gate)).findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    public record State(StudioMapper.Snapshot status, boolean camera, Long remaining, boolean protocol,
                        List<StudioMapper.Activity> events, java.time.Instant observedAt) {}

    @Transactional
    public State observe(String storeId, String gateId, Boolean person) {
        gate(storeId, gateId);
        long merchant = CurrentIdentity.merchantId(), store = Ids.parse(storeId), entry = Ids.parse(gateId);
        Long generation = person == null ? null : studio.lock(merchant, store);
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
        return new State(person == null ? before : studio.snapshot(merchant, store, entry),
                camera != null, remaining, gateway.isPresent(), studio.events(merchant,store,entry), java.time.Instant.now());
    }

    @Transactional
    public void light(String storeId, String gateId, boolean on) {
        gate(storeId, gateId);
        limiter.check("studio-light", Long.toString(CurrentIdentity.admin().id()), 30, 60);
        long merchant = CurrentIdentity.merchantId(), store = Ids.parse(storeId);
        Long generation = studio.lock(merchant,store);
        if (studio.switchLight(merchant,store,on) == 0) {
            throw new BusinessException(on ? ErrorCode.STATE_CONFLICT : ErrorCode.LIGHT_OFF_UNSAFE);
        }
        cache.delete("studio:quiet:" + merchant + ":" + store + ":" + generation);
    }
}
