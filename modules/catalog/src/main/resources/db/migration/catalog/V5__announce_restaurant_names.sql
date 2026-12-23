-- Announces every existing restaurant's name when RestaurantNamed is introduced, so the copy kept by the staff
-- accounts module starts complete. Written to this module's own outbox in the envelope format the relay
-- publishes; nothing else is changed. gen_random_uuid() is in the select list, so each restaurant gets its own
-- event ID.
with announced as (
    select gen_random_uuid() as event_id, r.id, r.name, r.menu_version
    from restaurants r
)
insert into outbox_events (event_id, event_type, event_version, restaurant_id, envelope, occurred_at)
select a.event_id, 'RestaurantNamed', 1, a.id,
       jsonb_build_object(
           'eventId', a.event_id,
           'type', 'RestaurantNamed',
           'version', 1,
           'restaurantId', a.id,
           'occurredAt', to_char(now() at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
           'payload', jsonb_build_object('name', a.name, 'version', a.menu_version)),
       now()
from announced a;
