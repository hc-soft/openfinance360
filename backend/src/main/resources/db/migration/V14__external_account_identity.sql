-- What the bank tells about an account, to tell apart accounts with the same label:
-- IBAN, number shown by the bank, holders' names, relationship to the login, opening date.
alter table external_account
    add column iban         varchar(34),
    add column number       varchar(60),
    add column owner_name   varchar(300),
    add column ownership    varchar(20),
    add column opening_date date,
    -- First day of history to read at the first sync (chosen when the account is created from the bank); null = the default.
    add column history_from date;
