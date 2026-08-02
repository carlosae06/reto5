# Zero-downtime migration runbook

The SQL scripts implement the snapshot and reconciliation parts of the
expand-migrate-contract strategy. Before the snapshot, deploy the producer-side
Outbox so changes that occur during copying are retained. Then:

1. Apply the target service Flyway migrations.
2. Run `01_prepare_and_backfill.sql` in the target database.
3. Drain the corresponding Outbox and wait for consumer lag to reach zero.
4. Run `02_verify.sql`; cut over only when `differences = 0`.
5. Switch the Gateway route and all writers to the target owner.
6. Keep the source schema read-only during the rollback window.
7. Run the contract script only after operational approval.

Never use direct application dual-write as the primary guarantee. Snapshot,
Outbox replay and idempotent target writes make recovery deterministic.
