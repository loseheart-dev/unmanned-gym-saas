package com.hiking.gymsaas.common.security;

import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Profile("!bootstrap")
@RequiredArgsConstructor
public class ExpiringValues {
    private final JdbcTemplate db;

    public String get(String key) {
        return db.queryForList("SELECT payload FROM ephemeral_value WHERE cache_key=? AND expires_at>clock_timestamp()",
            String.class,key).stream().findFirst().orElse(null);
    }

    public String take(String key) {
        return db.queryForList("DELETE FROM ephemeral_value WHERE cache_key=? AND expires_at>clock_timestamp() RETURNING payload",
            String.class,key).stream().findFirst().orElse(null);
    }

    public void delete(String key) {
        db.update("DELETE FROM ephemeral_value WHERE cache_key=?",key);
    }

    private static final String SAVE = """
        INSERT INTO ephemeral_value(cache_key,payload,expires_at) VALUES(?,?,clock_timestamp()+? * INTERVAL '1 millisecond')
        ON CONFLICT(cache_key) DO UPDATE SET payload=excluded.payload,expires_at=excluded.expires_at
        """;

    public boolean setIfAbsent(String key,String value,Duration ttl) {
        return db.update(SAVE+" WHERE ephemeral_value.expires_at<=clock_timestamp()",key,value,ttl.toMillis())==1;
    }

    public void set(String key,String value,Duration ttl) {
        db.update(SAVE,key,value,ttl.toMillis());
    }

    @Scheduled(initialDelay=300000, fixedDelay=300000)
    public void purge() {
        db.update("DELETE FROM ephemeral_value WHERE expires_at<=clock_timestamp()");
    }
}
