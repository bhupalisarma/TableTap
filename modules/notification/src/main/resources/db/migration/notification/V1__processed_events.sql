-- Notification module. Runs with search_path = notification.
-- Idempotent consumers: an event ID is recorded per consumer in the same transaction as its handling.
create table processed_events (
    consumer      text        not null,
    event_id      uuid        not null,
    processed_at  timestamptz not null default now(),
    primary key (consumer, event_id)
);
