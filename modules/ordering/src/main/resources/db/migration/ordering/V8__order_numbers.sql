-- Order numbers: 1, 2, 3... per restaurant, in placement order, never shared by two orders (DR-037).
-- order_numbers holds each restaurant's last number; placing an order increments it in the order's transaction,
-- so concurrent placements at one restaurant take numbers one at a time.
alter table orders add column number bigint;

-- Existing orders are numbered by creation time (ties broken by ID, so the result is repeatable).
update orders o set number = n.number
from (select id, row_number() over (partition by restaurant_id order by created_at, id) as number from orders) n
where o.id = n.id;

alter table orders alter column number set not null;
alter table orders add constraint orders_restaurant_number_uq unique (restaurant_id, number);

create table order_numbers (
    restaurant_id  uuid    primary key,
    last_number    bigint  not null
);
insert into order_numbers (restaurant_id, last_number)
select restaurant_id, max(number) from orders group by restaurant_id;

-- The owner's orders list filters by placement time and counts orders per status in that range (DR-040).
create index orders_restaurant_created_idx on orders (restaurant_id, created_at);
