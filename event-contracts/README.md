# FinBank event contracts

CloudEvents 1.0 JSON schemas used by Transfers MS, Notifications MS and the
remaining monolith. Changes are additive within `v1`; incompatible changes must
create a new major version and coexist during migration.

Contract tests should validate examples and producer payloads against these
schemas in CI. Kafka message headers also carry `traceparent`, `event-id`,
`correlation-id` and `causation-id` when applicable.
