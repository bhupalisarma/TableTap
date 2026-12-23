-- Whether a dish is vegetarian, shown to diners. Null when the owner has not said (items created before
-- this column, or through the API without it). Set by the CSV menu import, which requires it.
alter table menu_items add column veg boolean;
