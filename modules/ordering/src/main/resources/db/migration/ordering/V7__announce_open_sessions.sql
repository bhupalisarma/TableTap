-- Announces the sessions that are already open when TableSessionOpened is introduced, so the copy kept by the
-- table owner's module (to refuse removing a table with an open session) starts complete. Written to this
-- module's own outbox, in the envelope format the relay publishes; nothing else is changed.
-- gen_random_uuid() is called in the select list so every session gets its own event ID.
with announced as (
    select gen_random_uuid() as event_id, s.id, s.restaurant_id, s.table_id
    from table_sessions s
    where s.status = 'OPEN'
)
insert into outbox_events (event_id, event_type, event_version, restaurant_id, envelope, occurred_at)
select a.event_id, 'TableSessionOpened', 1, a.restaurant_id,
       jsonb_build_object(
           'eventId', a.event_id,
           'type', 'TableSessionOpened',
           'version', 1,
           'restaurantId', a.restaurant_id,
           'occurredAt', to_char(now() at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
           'payload', jsonb_build_object('sessionId', a.id, 'tableId', a.table_id)),
       now()
from announced a;
