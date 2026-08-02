\set ON_ERROR_STOP on

-- Run only after the rollback window and after differences = 0.
DROP SERVER IF EXISTS monolith_notifications_source CASCADE;
DROP SCHEMA IF EXISTS migration_source;
