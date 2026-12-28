-- Deferred debit cards given by the bank: the current account that pays each of them (its id at the bank) and the
-- days of its statement, to set up the card when its account is created.
alter table external_account
    add column card_of         varchar(100),
    add column card_cutoff_day int check (card_cutoff_day between 1 and 31),
    add column card_debit_day  int check (card_debit_day between 1 and 31);
