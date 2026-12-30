CREATE TABLE booking_reminder (
  order_id BIGINT NOT NULL REFERENCES booking_order(id) ON DELETE CASCADE,
  kind VARCHAR(8) NOT NULL CHECK (kind IN ('ENTRY','END')),
  template_id VARCHAR(128) NOT NULL,
  state VARCHAR(12) NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING','SENDING','SENT','FAILED','UNKNOWN')),
  created_at TIMESTAMP(3) NOT NULL DEFAULT LOCALTIMESTAMP(3),
  attempted_at TIMESTAMP(3),
  visit_id BIGINT,
  event_at TIMESTAMP(3),
  error_code INTEGER,
  PRIMARY KEY (order_id,kind),
  UNIQUE (visit_id,event_at)
);
CREATE INDEX ix_booking_reminder_pending ON booking_reminder(kind,order_id) WHERE state='PENDING';
INSERT INTO mono_migration(version) VALUES(4);
