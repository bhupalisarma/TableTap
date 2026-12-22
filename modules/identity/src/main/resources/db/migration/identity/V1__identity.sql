-- Identity module. Runs with search_path = identity: never qualify names with another schema.
-- Emails are stored normalised (trimmed, lower-case). Secrets (passwords, tokens, codes) only as hashes.

create table staff_users (
    id             uuid primary key,
    restaurant_id  uuid        not null,
    email          text        not null,
    password_hash  text        not null,
    display_name   text        not null,
    role           text        not null check (role in ('OWNER', 'KITCHEN', 'WAITER')),
    active         boolean     not null default true,
    created_at     timestamptz not null
);
-- One account per email across the platform: login is by email alone.
create unique index staff_users_email_uq on staff_users (email);
create index staff_users_restaurant_idx on staff_users (restaurant_id, created_at);

create table staff_invitations (
    id             uuid primary key,
    restaurant_id  uuid        not null,
    email          text        not null,
    role           text        not null check (role in ('KITCHEN', 'WAITER')),
    token_hash     text        not null unique,
    invited_by     uuid        not null references staff_users (id),
    status         text        not null check (status in ('PENDING', 'ACCEPTED', 'REVOKED')),
    created_at     timestamptz not null,
    expires_at     timestamptz not null,
    accepted_at    timestamptz
);
-- At most one pending invitation per email per restaurant.
create unique index staff_invitations_pending_uq on staff_invitations (restaurant_id, email) where status = 'PENDING';
create index staff_invitations_restaurant_idx on staff_invitations (restaurant_id, created_at);

create table refresh_tokens (
    id             uuid primary key,
    family_id      uuid        not null,
    user_id        uuid        not null references staff_users (id),
    restaurant_id  uuid        not null,
    token_hash     text        not null unique,
    created_at     timestamptz not null,
    expires_at     timestamptz not null,
    used_at        timestamptz,
    revoked_at     timestamptz
);
create index refresh_tokens_family_idx on refresh_tokens (family_id);
create index refresh_tokens_user_idx on refresh_tokens (user_id);

create table diner_otps (
    id             uuid primary key,
    restaurant_id  uuid        not null,
    table_id       uuid        not null,
    email          text        not null,
    code_hash      text        not null,
    status         text        not null check (status in ('PENDING', 'VERIFIED', 'LOCKED', 'SUPERSEDED')),
    attempts       integer     not null default 0,
    created_at     timestamptz not null,
    expires_at     timestamptz not null
);
create index diner_otps_lookup_idx on diner_otps (restaurant_id, email, created_at desc);

create table diner_identities (
    id                uuid primary key,
    restaurant_id     uuid        not null,
    email             text        not null,
    created_at        timestamptz not null,
    last_verified_at  timestamptz not null,
    unique (restaurant_id, email)
);

-- Transactional outbox (see ModuleOutbox).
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
