-- "Call waiter". At most one open call per session: tapping again while one is open returns it.
create table waiter_calls (
    id                uuid        primary key,
    restaurant_id     uuid        not null,
    session_id        uuid        not null,
    table_id          uuid        not null,
    table_label       text        not null,
    session_diner_id  uuid        not null,
    note              text,
    status            text        not null check (status in ('OPEN', 'ACKNOWLEDGED', 'CANCELLED')),
    created_at        timestamptz not null,
    acknowledged_at   timestamptz,
    acknowledged_by   uuid,
    foreign key (restaurant_id, session_id) references table_sessions (restaurant_id, id)
);
create unique index waiter_calls_one_open_uq on waiter_calls (session_id) where status = 'OPEN';
create index waiter_calls_restaurant_idx on waiter_calls (restaurant_id, status, created_at);
