package com.hiking.gymsaas.device.service.impl;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hiking.gymsaas.account.service.WechatSoterClient;
import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.security.*;
import com.hiking.gymsaas.common.util.Hashes;
import com.hiking.gymsaas.device.service.DeviceAccessService;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@Profile("!bootstrap")
@RequiredArgsConstructor
public class SoterService {
    private final WechatSoterClient wechat;
    private final DeviceAccessService access;
    private final AuthRateLimiter limiter;
    private final ExpiringValues cache;
    private final JdbcTemplate db;
    private final ObjectMapper mapper;
    private final SecureRandom random=new SecureRandom();
    @Value("${app.wechat.app-id:}")
    private String appId;

    private String openid(long user) {
        if (!wechat.enabled()) throw new BusinessException(ErrorCode.CAPABILITY_UNSUPPORTED);
        return db.queryForList("SELECT openid FROM customer_user WHERE id=? AND wx_app_id=? AND status='ACTIVE' AND openid IS NOT NULL",
            String.class,user,appId).stream().findFirst().orElseThrow(()->new BusinessException(ErrorCode.CAPABILITY_UNSUPPORTED));
    }

    private String key(long user,String order,String scan,String nonce) {
        return "soter:"+Hashes.sha256(user+":"+order+":"+scan+":"+nonce);
    }

    public String issue(String order,String scan) {
        long user=CurrentIdentity.customer().id();
        limiter.check("soter-issue",Long.toString(user),10,60);
        openid(user);
        var point=access.resolve(scan);
        var rights=access.orderAccess(order);
        if (!rights.canRequestOpen() || rights.credentials().stream().noneMatch(c->point.deviceId().equals(c.deviceId())))
            throw new BusinessException(ErrorCode.STATE_CONFLICT);
        byte[] nonce=new byte[24];
        random.nextBytes(nonce);
        String challenge=Base64.getUrlEncoder().withoutPadding().encodeToString(nonce);
        cache.set(key(user,order,scan,challenge),"pending",Duration.ofSeconds(90));
        return challenge;
    }

    public void verify(String order,String scan,String original,String signature) {
        long user=CurrentIdentity.customer().id();
        limiter.check("soter-verify",Long.toString(user),10,60);
        String raw;
        try {
            raw=mapper.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(original).required("raw").textValue();
        } catch (Exception e) { throw new BusinessException(ErrorCode.VALIDATION_ERROR); }
        if (raw==null || !raw.matches("[A-Za-z0-9_-]{32}") || cache.take(key(user,order,scan,raw))==null
                || !wechat.verify(openid(user),original,signature)) throw new BusinessException(ErrorCode.FORBIDDEN);
    }
}
