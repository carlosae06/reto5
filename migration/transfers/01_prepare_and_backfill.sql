\set ON_ERROR_STOP on

-- Execute inside transfers_db with the same psql variables used for Notifications.
CREATE EXTENSION IF NOT EXISTS postgres_fdw;
DROP SERVER IF EXISTS monolith_transfers_source CASCADE;
CREATE SERVER monolith_transfers_source FOREIGN DATA WRAPPER postgres_fdw
  OPTIONS (host :'source_host', dbname :'source_db', port '5432');
CREATE USER MAPPING FOR CURRENT_USER SERVER monolith_transfers_source
  OPTIONS (user :'source_user', password :'source_password');

CREATE SCHEMA IF NOT EXISTS migration_source;
CREATE FOREIGN TABLE migration_source.transfers (
  id UUID, source_account_id UUID, target_account_id UUID,
  amount NUMERIC(19,4), reference VARCHAR(255), status VARCHAR(20), created_at TIMESTAMPTZ
) SERVER monolith_transfers_source OPTIONS (schema_name 'transfers', table_name 'transfers');
CREATE FOREIGN TABLE migration_source.accounts (
  id UUID, user_id UUID, account_number VARCHAR(20), balance NUMERIC(19,4), created_at TIMESTAMPTZ
) SERVER monolith_transfers_source OPTIONS (schema_name 'accounts', table_name 'accounts');

INSERT INTO transfers(id, user_id, target_user_id, source_account_id, target_account_id,
                      amount, reference, status, failure_reason, created_at, completed_at)
SELECT t.id, source_owner.user_id, target_owner.user_id, t.source_account_id, t.target_account_id,
       t.amount, t.reference,
       CASE WHEN t.status = 'COMPLETED' THEN 'COMPLETED' ELSE 'FAILED' END,
       CASE WHEN t.status = 'COMPLETED' THEN NULL ELSE 'MIGRATED_' || t.status END,
       t.created_at, t.created_at
FROM migration_source.transfers t
JOIN migration_source.accounts source_owner ON source_owner.id = t.source_account_id
LEFT JOIN migration_source.accounts target_owner ON target_owner.id = t.target_account_id
ON CONFLICT (id) DO NOTHING;

ANALYZE transfers;
