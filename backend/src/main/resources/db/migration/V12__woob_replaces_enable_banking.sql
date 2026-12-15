-- Woob replaces Enable Banking, which only exposed current accounts (PSD2) for the banks in use.
-- Enable Banking connections go (their accounts with them); operations they imported stay.
delete from bank_connection where connector = 'ENABLE_BANKING';
drop table bank_sync_settings;

alter table bank_connection drop constraint bank_connection_connector_check;
alter table bank_connection add constraint bank_connection_connector_check check (connector in ('FILE', 'WOOB'));

-- The bank website's session (cookies, 2FA trust), encrypted with ENCRYPTION_KEY like `secret` (the login).
alter table bank_connection add column state bytea;
