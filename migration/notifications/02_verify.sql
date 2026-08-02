\set ON_ERROR_STOP on

SELECT
  (SELECT count(*) FROM migration_source.notifications) AS source_count,
  (SELECT count(*) FROM notifications WHERE event_id IS NULL) AS migrated_count,
  (SELECT count(*) FROM migration_source.notifications s
    LEFT JOIN notifications t ON t.id = s.id
    WHERE t.id IS NULL OR t.user_id <> s.user_id OR t.type <> s.type
       OR t.payload <> s.payload OR t.created_at <> s.created_at) AS differences;

SELECT user_id, count(*) AS source_rows
FROM migration_source.notifications
GROUP BY user_id
EXCEPT
SELECT user_id, count(*) AS target_rows
FROM notifications
WHERE event_id IS NULL
GROUP BY user_id;
