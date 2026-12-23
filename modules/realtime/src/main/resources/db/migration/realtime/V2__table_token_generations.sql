-- A local copy of each table's latest QR token generation, kept from TableTokenRotated events,
-- so a diner's access can be checked here without a call to the catalog service. A table with no row has never been
-- rotated or removed. Generations only increase: an event arriving late never lowers the stored one.
create table table_token_generations (
    table_id          uuid        primary key,
    restaurant_id     uuid        not null,
    token_generation  bigint      not null,
    removed           boolean     not null default false,
    updated_at        timestamptz not null
);
