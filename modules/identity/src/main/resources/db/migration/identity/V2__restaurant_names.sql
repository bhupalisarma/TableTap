-- A local copy of each restaurant's name, so invitation screens can name the inviting restaurant without reading
-- the restaurant owner's data. Written at sign-up (version -1), then kept from RestaurantNamed events: a row only
-- takes a name with a higher version, so a late event never brings back an old name.
create table restaurant_names (
    restaurant_id  uuid        primary key,
    name           text        not null,
    version        bigint      not null,
    updated_at     timestamptz not null
);

-- Identity consumes events from here on: processed event IDs, so a redelivered event is applied once.
create table processed_events (
    consumer      text        not null,
    event_id      uuid        not null,
    processed_at  timestamptz not null default now(),
    primary key (consumer, event_id)
);
