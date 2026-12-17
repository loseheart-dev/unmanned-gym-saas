package com.hiking.gymsaas.common.security;

import com.hiking.gymsaas.common.exception.BusinessException;
import com.hiking.gymsaas.common.exception.ErrorCode;
import com.hiking.gymsaas.common.util.Hashes;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@Profile("!bootstrap")
@RequiredArgsConstructor
public class AuthRateLimiter {
    private final JdbcTemplate db;
    private final ExpiringValues values;

    public void rejectAtLimit(String scope, String identifier, int limit) {
        String count = values.get(key(scope,identifier));
        if (count != null && Long.parseLong(count) >= limit) throw new BusinessException(ErrorCode.RATE_LIMITED);
    }

    // Failed logins roll back their own transaction. Count attempts independently across instances.
    @Transactional(propagation=Propagation.REQUIRES_NEW, noRollbackFor=BusinessException.class)
    public void check(String scope, String identifier, int limit, int seconds) {
        Long count = db.queryForObject("""
            INSERT INTO ephemeral_value AS e(cache_key,payload,expires_at)
            VALUES(?,'1',clock_timestamp()+? * INTERVAL '1 second')
            ON CONFLICT(cache_key) DO UPDATE SET
              payload=CASE WHEN e.expires_at<=statement_timestamp() THEN '1' ELSE (e.payload::bigint+1)::text END,
              expires_at=CASE WHEN e.expires_at<=statement_timestamp() THEN excluded.expires_at ELSE e.expires_at END
            RETURNING payload::bigint
            """,Long.class,key(scope,identifier),seconds);
        if (count == null || count > limit) throw new BusinessException(ErrorCode.RATE_LIMITED);
    }

    private static String key(String scope, String identifier) { return "gym:auth:" + scope + ":" + Hashes.sha256(identifier); }
}
