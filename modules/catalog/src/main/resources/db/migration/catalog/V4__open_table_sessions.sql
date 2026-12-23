-- A local copy of which table sessions are open, kept from TableSessionOpened and TableSessionClosed events, so
-- removing a table with an open session can be refused without reading the session owner's data. A row is never
-- reopened: a close that arrives before its open (redelivery) still leaves the session closed.
create table open_table_sessions (
    session_id     uuid        primary key,
    table_id       uuid        not null,
    restaurant_id  uuid        not null,
    closed         boolean     not null default false,
    updated_at     timestamptz not null
);
create index open_table_sessions_table_idx on open_table_sessions (table_id) where not closed;
