-- Ordering module. Runs with search_path = ordering.
-- Every table carries restaurant_id; children are tied to their restaurant with composite foreign keys.

-- A party's visit to a table. At most one open session per table; closed sessions are read-only.
create table table_sessions (
    id              uuid        primary key,
    restaurant_id   uuid        not null,
    table_id        uuid        not null,
    table_label     text        not null,
    status          text        not null check (status in ('OPEN', 'CLOSED')),
    opened_at       timestamptz not null,
    closed_at       timestamptz,
    closed_by       uuid,
    closed_by_role  text,
    unique (restaurant_id, id)
);
create unique index table_sessions_one_open_uq on table_sessions (table_id) where status = 'OPEN';
create index table_sessions_restaurant_idx on table_sessions (restaurant_id, status, opened_at);

-- A diner at a session. One row per diner access token: a token joins exactly one session, so once that
-- session closes the token can no longer order anywhere (the diner signs in again).
create table session_diners (
    id                uuid        primary key,
    restaurant_id     uuid        not null,
    session_id        uuid        not null,
    diner_id          uuid        not null,
    token_id          text        not null unique,
    table_generation  bigint      not null,
    joined_at         timestamptz not null,
    unique (restaurant_id, id),
    foreign key (restaurant_id, session_id) references table_sessions (restaurant_id, id)
);
create index session_diners_session_idx on session_diners (session_id);

create table orders (
    id                uuid        primary key,
    restaurant_id     uuid        not null,
    session_id        uuid        not null,
    session_diner_id  uuid        not null,
    diner_id          uuid        not null,
    status            text        not null check (status in
                          ('PLACED', 'ACCEPTED', 'PREPARING', 'READY', 'SERVED', 'REJECTED', 'CANCELLED')),
    total_paise       bigint      not null check (total_paise > 0),
    created_at        timestamptz not null,
    updated_at        timestamptz not null,
    unique (restaurant_id, id),
    foreign key (restaurant_id, session_id) references table_sessions (restaurant_id, id),
    foreign key (restaurant_id, session_diner_id) references session_diners (restaurant_id, id)
);
create index orders_restaurant_status_idx on orders (restaurant_id, status, created_at);
create index orders_session_idx on orders (session_id, created_at);

-- Name and price are copied at placement: later menu edits never change an order.
create table order_items (
    id                bigint generated always as identity primary key,
    order_id          uuid        not null references orders (id),
    item_id           uuid        not null,
    name              text        not null,
    unit_price_paise  bigint      not null check (unit_price_paise > 0),
    quantity          integer     not null check (quantity > 0),
    note              text,
    line_total_paise  bigint      not null,
    position          integer     not null
);
create index order_items_order_idx on order_items (order_id);

-- Every transition, with who made it and when.
create table order_status_history (
    id             bigint generated always as identity primary key,
    restaurant_id  uuid        not null,
    order_id       uuid        not null,
    from_status    text,
    to_status      text        not null,
    actor_id       uuid        not null,
    actor_role     text        not null,
    reason         text,
    changed_at     timestamptz not null,
    foreign key (restaurant_id, order_id) references orders (restaurant_id, id)
);
create index order_status_history_order_idx on order_status_history (order_id, id);

-- Idempotent order placement, per diner-at-session and client key.
--   PENDING: claimed, order not recorded yet (stock may be reserved under order_id)
--   COMPLETED: order_id was placed; REJECTED: error_code says why; ABANDONED: never finished, stock released
create table idempotency_keys (
    session_diner_id  uuid        not null,
    idempotency_key   text        not null,
    restaurant_id     uuid        not null,
    request_hash      text        not null,
    order_id          uuid        not null,
    status            text        not null check (status in ('PENDING', 'COMPLETED', 'REJECTED', 'ABANDONED')),
    error_code        text,
    created_at        timestamptz not null,
    updated_at        timestamptz not null,
    primary key (session_diner_id, idempotency_key)
);
create index idempotency_keys_pending_idx on idempotency_keys (updated_at) where status = 'PENDING';
create index idempotency_keys_created_idx on idempotency_keys (created_at);

create table outbox_events (
    id             bigint generated always as identity primary key,
    event_id       uuid        not null unique,
    event_type     text        not null,
    event_version  integer     not null,
    restaurant_id  uuid        not null,
    envelope       jsonb       not null,
    occurred_at    timestamptz not null,
    published_at   timestamptz,
    attempts       integer     not null default 0,
    last_error     text
);
create index outbox_events_unpublished_idx on outbox_events (id) where published_at is null;
create index outbox_events_published_idx on outbox_events (published_at) where published_at is not null;

create table processed_events (
    consumer      text        not null,
    event_id      uuid        not null,
    processed_at  timestamptz not null default now(),
    primary key (consumer, event_id)
);
