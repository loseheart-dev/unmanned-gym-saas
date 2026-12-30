-- Applied in the same transaction as the version check. Keep sold slots and order snapshots intact.
ALTER TABLE store
  ADD COLUMN slot_minutes INT NOT NULL DEFAULT 60 CHECK (slot_minutes IN (15, 30, 60)),
  ADD COLUMN entry_grace_minutes INT NOT NULL DEFAULT 5 CHECK (entry_grace_minutes BETWEEN 0 AND 30),
  ADD COLUMN exit_grace_minutes INT NOT NULL DEFAULT 0 CHECK (exit_grace_minutes BETWEEN 0 AND 60),
  ADD COLUMN no_show_penalty INT NOT NULL DEFAULT 10 CHECK (no_show_penalty BETWEEN 1 AND 100),
  ADD COLUMN no_show_limit INT NOT NULL DEFAULT 3 CHECK (no_show_limit BETWEEN 1 AND 30),
  ADD COLUMN inactivity_minutes INT NOT NULL DEFAULT 15 CHECK (inactivity_minutes BETWEEN 1 AND 180),
  ADD COLUMN quiet_seconds INT NOT NULL DEFAULT 15 CHECK (quiet_seconds BETWEEN 1 AND 3600),
  ADD COLUMN light_off_delay_seconds INT NOT NULL DEFAULT 5 CHECK (light_off_delay_seconds BETWEEN 0 AND 3600);
ALTER TABLE store_slot DROP CONSTRAINT ck_store_slot_1,
  ADD CONSTRAINT ck_store_slot_1 CHECK (end_at - start_at IN (INTERVAL '15 minutes', INTERVAL '30 minutes', INTERVAL '1 hour'));
ALTER TABLE visit_session DROP CONSTRAINT ck_visit_session_3,
  ADD CONSTRAINT ck_visit_session_3 CHECK (exit_source IS NULL OR exit_source IN ('DEVICE','SELF_CONFIRM','MERCHANT_REVIEW','CAMERA_INFERRED'));
-- V1.0 wrote zero to the snapshot even though its granted credential started five minutes early.
CREATE FUNCTION mono_entry_start(start_time timestamp, rules jsonb) RETURNS timestamp
LANGUAGE sql IMMUTABLE AS $$
  SELECT start_time - make_interval(mins => CASE WHEN rules->>'version'='v1.0' THEN 5
    ELSE COALESCE((rules->>'entryGraceMinutes')::int,5) END)
$$;
CREATE FUNCTION mono_exit_deadline(end_time timestamp, rules jsonb) RETURNS timestamp
LANGUAGE sql IMMUTABLE AS $$
  SELECT end_time + make_interval(mins => COALESCE((rules->>'exitGraceMinutes')::int,0))
$$;


-- The self-installing demo owns its tables. Apply the same append-only access as gym_app.
REVOKE UPDATE, DELETE, TRUNCATE ON business_event FROM CURRENT_USER;
INSERT INTO mono_migration(version) VALUES(3);
