CREATE TABLE accounts.processed_transfers (
    transfer_id UUID PRIMARY KEY,
    result VARCHAR(20) NOT NULL,
    reason VARCHAR(255),
    target_user_id UUID,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE accounts.outbox_events (
    id UUID PRIMARY KEY,
    topic VARCHAR(200) NOT NULL,
    aggregate_key VARCHAR(100) NOT NULL,
    payload TEXT NOT NULL,
    trace_parent VARCHAR(100),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at TIMESTAMPTZ,
    attempts INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX idx_accounts_outbox_unpublished ON accounts.outbox_events(created_at) WHERE published_at IS NULL;

CREATE TABLE audit.inbox_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    consumer_name VARCHAR(100) NOT NULL,
    event_id UUID NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_audit_inbox_consumer_event UNIQUE(consumer_name, event_id)
);
