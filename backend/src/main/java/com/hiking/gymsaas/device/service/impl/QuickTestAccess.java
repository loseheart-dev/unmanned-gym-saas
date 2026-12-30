package com.hiking.gymsaas.device.service.impl;

import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.security.DevAccess;
import com.hiking.gymsaas.common.security.StoreScope;
import com.hiking.gymsaas.device.mapper.QuickTestMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
@Profile("!bootstrap")
@RequiredArgsConstructor
public class QuickTestAccess {
    private final Environment environment;
    private final DevAccess dev;
    private final QuickTestMapper tests;

    public boolean enabled() {
        return dev.studio() && "true".equalsIgnoreCase(environment.getProperty("APP_STUDIO_QUICK_TEST_ENABLED"));
    }

    // Called with customer and slot locks held. The slot is closed again before the transaction commits.
    public QuickTestMapper.PrivateSlot openRenewalIfEligible(long store, long slot, long user, String benefit) {
        var marked = tests.privateSlots(store).stream()
                .filter(s -> s.slot() == slot || Long.valueOf(slot).equals(s.renewal())).findFirst().orElse(null);
        if (marked == null) return null;
        if (!enabled() || marked.slot() == slot || marked.user() != user || !marked.active() || !"TIME_FEE".equals(benefit))
            throw new BusinessException(ErrorCode.SLOT_UNAVAILABLE);
        tests.openRenewal(slot);
        return marked;
    }

    public void checkStore(long store) {
        if (!enabled()) throw new BusinessException(ErrorCode.NOT_FOUND);
        StoreScope.check(store);
    }
}
