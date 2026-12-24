-- Old processed-event records are deleted in batches, oldest first (DR-049): index the column they are
-- selected by, so each batch is found without scanning the table.
create index processed_events_processed_at_idx on processed_events (processed_at);
