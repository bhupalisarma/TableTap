-- The menu items an order was refused for (INSUFFICIENT_STOCK or ITEMS_UNAVAILABLE), kept with the refusal so a
-- retry with the same Idempotency-Key gets the same error body. Null for other refusals and for refusals stored
-- before this column existed.
alter table idempotency_keys add column error_item_ids uuid[];
