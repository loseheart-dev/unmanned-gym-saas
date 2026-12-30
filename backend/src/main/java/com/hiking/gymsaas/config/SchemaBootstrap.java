package com.hiking.gymsaas.config;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.slf4j.LoggerFactory;
import java.sql.SQLException;
import java.sql.Connection;
import org.springframework.core.io.ClassPathResource;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;
import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;

@Component
@org.springframework.context.annotation.Profile("!bootstrap")
public final class SchemaBootstrap implements HealthIndicator {
    private final DataSource dataSource;

    private final org.springframework.beans.factory.ObjectProvider<com.hiking.gymsaas.maintenance.service.impl.CampusHistory> history;

    private final com.hiking.gymsaas.store.service.impl.BookingCalendar calendar;

    SchemaBootstrap(DataSource dataSource, com.hiking.gymsaas.store.service.impl.BookingCalendar calendar,
            org.springframework.beans.factory.ObjectProvider<com.hiking.gymsaas.maintenance.service.impl.CampusHistory> history) {
        this.calendar=calendar;
        this.history=history;
        this.dataSource = dataSource;
    }

    private volatile boolean ready;
    private volatile String status = "INITIALIZING";

    @Override public Health health() {
        return ready ? Health.up().build() : Health.down().build();
    }

    String status() { return status; }

    // A web port may already be bound while schema changes are still uncommitted.
    public boolean isReady() { return ready; }

    @Scheduled(cron="5 0 0 * * *", zone="Asia/Shanghai")
    public void advanceCalendar() {
        if (ready) calendar.refill();
    }

    // A temporarily unavailable managed database should not terminate the web process.
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    @Scheduled(initialDelay = 15000, fixedDelay = 15000)
    public synchronized void prepareDatabase() {
        if (ready) return;
        try {
            try (var connection = dataSource.getConnection()) {
                connection.setAutoCommit(false);
                try {
                    installIfNeeded(connection);
                    verifyInstallation(connection);
                    connection.commit();
                } catch (Exception failure) {
                    connection.rollback();
                    throw failure;
                }
            }
            history.ifAvailable(com.hiking.gymsaas.maintenance.service.impl.CampusHistory::installOnce);
            calendar.refill();
            status = "READY";
            ready = true;
        } catch (Exception error) {
            String code = error instanceof java.sql.SQLException sql ? sql.getSQLState() : null;
            status = switch (code == null ? "" : code) {
                case "42501" -> "DB_PERMISSION";
                case "28P01", "28000" -> "DB_AUTH";
                case "3D000" -> "DB_NAME";
                case "42P01" -> "MISSING_TABLE";
                case "08001", "08006" -> "DB_CONNECT";
                case "42703" -> "DB_COLUMN_MISSING";
                default -> error instanceof SetupFailure ? error.getMessage() : diagnostic(error, code);
            };
            LoggerFactory.getLogger(getClass()).warn("Database initialization pending: {} ({})", status, code);
        }
    }

    private static final class SetupFailure extends IllegalStateException {
        SetupFailure(String code) { super(code); }
    }

    // Only publish fixed phase names and SQLSTATE. Server messages may contain data.
    private static String diagnostic(Exception failure, String code) {
        var match = Pattern.compile("MONO V2 failed at (preflight|schema|demo|history|maintenance|owner) ").matcher(
                String.valueOf(failure.getMessage()));
        String stage = match.find() ? match.group(1).toUpperCase(java.util.Locale.ROOT) : "CHECK";
        return "DB_" + stage + (code != null && code.matches("[0-9A-Z]{5}") ? "_" + code : "");
    }

    // Serialize schema changes across local launches and concurrent replicas.
    private void installIfNeeded(Connection connection) throws Exception {
        try (var sql = connection.createStatement()) {
            sql.execute("SELECT pg_advisory_xact_lock(7338221601)");
            sql.execute("CREATE TABLE IF NOT EXISTS mono_migration (version integer PRIMARY KEY, installed_at timestamptz NOT NULL DEFAULT now())");
            int installed;
            try (var versions = sql.executeQuery("SELECT COALESCE(max(version),0) FROM mono_migration")) {
                versions.next();
                installed = versions.getInt(1);
            }
            if (installed == 0) {
                sql.execute(new ClassPathResource("mono-v2.pgsql").getContentAsString(StandardCharsets.UTF_8));
                installed = 2;
            }
            if (installed == 2) {
                sql.execute(new ClassPathResource("mono-v3.pgsql").getContentAsString(StandardCharsets.UTF_8));
                installed = 3;
            }
            if (installed == 3) {
                sql.execute(new ClassPathResource("mono-v4.pgsql").getContentAsString(StandardCharsets.UTF_8));
            }
        }
    }

    private void verifyInstallation(Connection connection) throws SQLException {
        try (var sql = connection.createStatement()) {
            try (var version = sql.executeQuery("SELECT max(version) FROM mono_migration")) {
                if (!version.next() || version.getInt(1) != 4) {
                    throw new SetupFailure("DB_V4_REQUIRED");
                }
            }
            // Only the provisioned owner may receive a first password. Never reset an existing hash.
            try (var owner = sql.executeQuery("""
                    SELECT a.password_hash = '!MONO_PENDING!'
                    FROM mono_data_owner o JOIN admin_user a ON (a.merchant_id,a.id)=(o.merchant_id,o.admin_id)
                    JOIN mono_demo_history h ON h.merchant_id=o.merchant_id AND h.batch='campus-v2'
                    WHERE o.singleton AND a.username='mono_demo' AND a.role='ADMIN'
                    """)) {
                if (!owner.next()) throw new SetupFailure("DB_V2_OWNER_MISSING");
                if (!owner.getBoolean(1)) return;
            }
            String encoded = System.getenv("MONO_DEMO_HASH_B64");
            String hash;
            try {
                hash = encoded == null ? "" : new String(java.util.Base64.getDecoder().decode(encoded), StandardCharsets.US_ASCII);
            } catch (IllegalArgumentException invalid) {
                throw new SetupFailure("ADMIN_HASH_INVALID");
            }
            if (!hash.matches("[$]2[aby][$]12[$][./0-9A-Za-z]{53}")) {
                throw new SetupFailure("ADMIN_HASH_INVALID");
            }
            try (var update = connection.prepareStatement("""
                    UPDATE admin_user a SET password_hash=? FROM mono_data_owner o
                    WHERE o.singleton AND (a.merchant_id,a.id)=(o.merchant_id,o.admin_id)
                      AND a.username='mono_demo' AND a.role='ADMIN' AND a.password_hash='!MONO_PENDING!'
                    """)) {
                update.setString(1, hash);
                if (update.executeUpdate() != 1) throw new SetupFailure("ADMIN_SETUP_RETRY");
            }

        }
    }
}
