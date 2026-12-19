BEGIN;
-- Preserve immutable pass identities for delivery, audit and delayed callbacks.
ALTER TABLE simulator_pass DROP CONSTRAINT IF EXISTS simulator_pass_device_id_order_id_key;
ALTER TABLE simulator_pass ADD COLUMN IF NOT EXISTS replaces_id BIGINT UNIQUE REFERENCES simulator_pass(id);
CREATE UNIQUE INDEX IF NOT EXISTS uk_simulator_initial ON simulator_pass(device_id,order_id) WHERE replaces_id IS NULL;
CREATE UNIQUE INDEX IF NOT EXISTS uk_simulator_live ON simulator_pass(device_id,order_id) WHERE state<>'REVOKED';

-- Only correct current local QR windows whose left edge came from the first reserved slot.
-- Never widen a vendor interval, superseded generation or manually narrowed interval.
UPDATE credential_window w SET valid_from=w.valid_from-INTERVAL '5 minutes'
FROM access_credential c JOIN device d ON d.id=c.device_id
WHERE w.credential_id=c.id AND w.generation=c.generation AND c.credential_type='QR'
  AND d.provider='MOCK' AND d.direction='ENTRY' AND d.device_type IN ('LOCK','ACCESS')
  AND w.valid_to>clock_timestamp() AT TIME ZONE 'UTC'
  AND w.valid_from=(SELECT min(o.start_at) FROM booking_order o
    WHERE o.merchant_id=c.merchant_id AND o.store_id=c.store_id AND o.user_id=c.user_id
      AND o.status='RESERVED' AND o.capacity_held AND w.basis_order_ids @> jsonb_build_array(o.id::text))
  AND NOT EXISTS (SELECT 1 FROM credential_window x WHERE x.credential_id=c.id AND x.generation=c.generation
                  AND x.valid_from=w.valid_from-INTERVAL '5 minutes' AND x.valid_to=w.valid_to);
COMMIT;
