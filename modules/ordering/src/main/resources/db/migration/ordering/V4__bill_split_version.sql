-- Optimistic concurrency for bill splits: every split change names the version it was based on and
-- increments it; a change based on an older version is refused.
alter table bills add column split_version integer not null default 0;
