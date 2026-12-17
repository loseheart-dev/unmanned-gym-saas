ALTER TABLE customer_user
  ADD COLUMN IF NOT EXISTS avatar_data TEXT CHECK (octet_length(avatar_data) <= 349551),
  ADD COLUMN IF NOT EXISTS profile_skipped BOOLEAN NOT NULL DEFAULT FALSE;
