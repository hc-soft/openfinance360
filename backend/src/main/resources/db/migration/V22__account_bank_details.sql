-- IBAN and BIC of an account, typed by hand: some banks do not give the IBAN to the synchronisation, and none gives the BIC.
-- They come before those of the linked bank account (external_account.iban).
alter table account
    add column iban varchar(34),
    add column bic  varchar(11);
