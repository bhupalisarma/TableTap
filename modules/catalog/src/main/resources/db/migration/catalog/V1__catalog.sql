-- Catalog module. Runs with search_path = catalog.
-- Every table carries restaurant_id; child rows are tied to their restaurant with composite foreign keys,
-- so a row can never point at another restaurant's data even through a bug.

-- Created from identity's RestaurantRegistered event (the ID is assigned at owner sign-up).
create table restaurants (
    id             uuid        primary key,
    name           text        not null,
    owner_user_id  uuid        not null,
    -- Incremented in the same transaction as any change diners can see in the menu. The cached menu is
    -- keyed by it, so a stale menu can never be served under the current version.
    menu_version   bigint      not null default 0,
    created_at     timestamptz not null,
    updated_at     timestamptz not null
);

create table tables (
    id                uuid        primary key,
    restaurant_id     uuid        not null references restaurants (id),
    label             text        not null,
    -- Printed in the QR code. 128 random bits; rotating it makes old QR codes stop working.
    qr_token          text        not null unique,
    active            boolean     not null default true,
    created_at        timestamptz not null,
    token_rotated_at  timestamptz not null
);
create unique index tables_label_uq on tables (restaurant_id, lower(label)) where active;
create index tables_restaurant_idx on tables (restaurant_id) where active;

create table menu_categories (
    id             uuid        primary key,
    restaurant_id  uuid        not null references restaurants (id),
    name           text        not null,
    position       integer     not null default 0,
    archived       boolean     not null default false,
    created_at     timestamptz not null,
    unique (restaurant_id, id)
);
create unique index menu_categories_name_uq on menu_categories (restaurant_id, lower(name)) where not archived;

create table menu_items (
    id             uuid        primary key,
    restaurant_id  uuid        not null,
    category_id    uuid        not null,
    name           text        not null,
    description    text,
    price_paise    bigint      not null check (price_paise > 0),
    available      boolean     not null default true,
    -- null = not tracked (unlimited). Changed only by conditional updates, never by the ORM.
    stock          integer     check (stock >= 0),
    archived       boolean     not null default false,
    position       integer     not null default 0,
    created_at     timestamptz not null,
    updated_at     timestamptz not null,
    foreign key (restaurant_id, category_id) references menu_categories (restaurant_id, id)
);
create index menu_items_restaurant_idx on menu_items (restaurant_id, category_id) where not archived;
create unique index menu_items_name_uq on menu_items (restaurant_id, lower(name)) where not archived;

-- One row per successful reservation (an order's stock). Makes reserve and release idempotent.
create table stock_reservations (
    reservation_id  uuid        primary key,
    restaurant_id   uuid        not null references restaurants (id),
    status          text        not null check (status in ('RESERVED', 'RELEASED')),
    lines           jsonb       not null,
    created_at      timestamptz not null,
    released_at     timestamptz
);

-- Transactional outbox (ItemAvailabilityChanged).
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

-- Idempotent consumers (RestaurantRegistered).
create table processed_events (
    consumer      text        not null,
    event_id      uuid        not null,
    processed_at  timestamptz not null default now(),
    primary key (consumer, event_id)
);
