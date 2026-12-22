-- Bills. One per table session, created when the bill is first requested, split or paid. While OPEN, the
-- amounts are computed from the session's orders; on payment the total and the shares are recorded.
create table bills (
    id                 uuid        primary key,
    restaurant_id      uuid        not null,
    session_id         uuid        not null unique,
    table_id           uuid        not null,
    table_label        text        not null,
    status             text        not null check (status in ('OPEN', 'PAID')),
    split_mode         text        not null check (split_mode in ('NONE', 'EQUAL', 'BY_ITEMS')),
    split_ways         integer     check (split_ways between 2 and 50),
    requested_at       timestamptz,
    requested_by_role  text,
    total_paise        bigint      check (total_paise > 0),
    paid_at            timestamptz,
    paid_by            uuid,
    created_at         timestamptz not null,
    unique (restaurant_id, id),
    foreign key (restaurant_id, session_id) references table_sessions (restaurant_id, id),
    check ((split_mode = 'EQUAL') = (split_ways is not null)),
    check ((status = 'PAID') = (total_paise is not null and paid_at is not null and paid_by is not null))
);
create index bills_restaurant_idx on bills (restaurant_id, status, created_at);

-- For BY_ITEMS splits: who shares an order line. A line without rows is paid by the diner who ordered it.
create table bill_item_assignments (
    bill_id           uuid   not null references bills (id),
    order_item_id     bigint not null references order_items (id),
    session_diner_id  uuid   not null references session_diners (id),
    primary key (bill_id, order_item_id, session_diner_id)
);

-- What each person paid, recorded when the bill is paid.
create table bill_shares (
    bill_id           uuid    not null references bills (id),
    position          integer not null,
    label             text    not null,
    session_diner_id  uuid    references session_diners (id),
    amount_paise      bigint  not null check (amount_paise >= 0),
    primary key (bill_id, position)
);
