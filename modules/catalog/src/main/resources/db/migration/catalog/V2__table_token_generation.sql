-- Incremented on every QR token rotation. Diner tokens carry the generation they were issued under, so
-- rotating a table's token also revokes the diner tokens obtained with the old one.
alter table tables add column token_generation bigint not null default 1;
