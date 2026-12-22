-- Realtime module. Runs with search_path = realtime.
-- Idempotent consumers: an event ID is recorded per consumer, so a redelivered event is not pushed again.
create table processed_events (
    consumer      text        not null,
    event_id      uuid        not null,
    processed_at  timestamptz not null default now(),
    primary key (consumer, event_id)
);
