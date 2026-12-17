package com.hiking.gymsaas.common.security;

import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

@Component
@Profile("!bootstrap")
public class DevAccess {
    private final boolean enabled;
    private final String key;
    private final boolean studio;
    private final String studioAppId;

    public DevAccess(Environment environment, @Value("${app.security.dev.enabled:false}") boolean enabled,
                     @Value("${app.security.dev.key:}") String key) {
        boolean demoProfile = environment.acceptsProfiles(Profiles.of("(local | mock-demo) & !prod & !production & !real"));
        this.enabled = enabled && demoProfile;
        if (this.enabled && key.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("DEV_AUTH_KEY must contain at least 32 bytes when development login is enabled");
        }
        this.key = key;
        this.studioAppId = environment.getProperty("app.wechat.app-id", "");
        // A classroom deployment may use real WeChat login while keeping every /dev route closed.
        this.studio = demoProfile && environment.getProperty("app.studio.enabled", Boolean.class, false);
    }

    public String studioAppId() { return studio && !studioAppId.isBlank() ? studioAppId : null; }

    public boolean studio() { return studio; }

    public boolean enabled() { return enabled; }

    public void verify(String candidate) {
        if (!enabled) throw new BusinessException(ErrorCode.NOT_FOUND);
        if (candidate == null || !MessageDigest.isEqual(key.getBytes(StandardCharsets.UTF_8), candidate.getBytes(StandardCharsets.UTF_8))) {
            throw new BusinessException(ErrorCode.UNAUTHENTICATED);
        }
    }
}
