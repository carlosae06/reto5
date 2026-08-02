\set ON_ERROR_STOP on

-- Execute inside notifications_db with psql variables:
-- -v source_host=monolith-db -v source_db=modular_bank
-- -v source_user=bank -v source_password=bank

CREATE EXTENSION IF NOT EXISTS postgres_fdw;
DROP SERVER IF EXISTS monolith_notifications_source CASCADE;
CREATE SERVER monolith_notifications_source FOREIGN DATA WRAPPER postgres_fdw
  OPTIONS (host :'source_host', dbname :'source_db', port '5432');
CREATE USER MAPPING FOR CURRENT_USER SERVER monolith_notifications_source
  OPTIONS (user :'source_user', password :'source_password');

CREATE SCHEMA IF NOT EXISTS migration_source;
CREATE FOREIGN TABLE migration_source.notifications (
  id UUID,
  user_id UUID,
  type TEXT,
  payload JSONB,
  created_at TIMESTAMPTZ,
  read_at TIMESTAMPTZ
) SERVER monolith_notifications_source OPTIONS (schema_name 'notifications', table_name 'notifications');

INSERT INTO notifications(id, event_id, user_id, type, payload, created_at, read_at)
SELECT id, NULL, user_id, type, payload, created_at, read_at
FROM migration_source.notifications
ON CONFLICT (id) DO UPDATE SET
  user_id = EXCLUDED.user_id,
  type = EXCLUDED.type,
  payload = EXCLUDED.payload,
  created_at = EXCLUDED.created_at,
  read_at = EXCLUDED.read_at;

ANALYZE notifications;
