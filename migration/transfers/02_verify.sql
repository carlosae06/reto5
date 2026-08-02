\set ON_ERROR_STOP on

SELECT
  (SELECT count(*) FROM migration_source.transfers) AS source_count,
  (SELECT count(*) FROM transfers) AS target_count,
  (SELECT count(*) FROM migration_source.transfers s
     LEFT JOIN transfers t ON t.id = s.id
     WHERE t.id IS NULL OR t.amount <> s.amount
        OR t.source_account_id <> s.source_account_id
        OR t.target_account_id <> s.target_account_id) AS differences;
