-- Enable Banking connector: a connection waits for the bank's consent (PENDING), and the accounts it
-- exposes are known by a stable id (external_id = identification hash) and a per-session id.
alter table bank_connection drop constraint bank_connection_status_check;
alter table bank_connection add constraint bank_connection_status_check
    check (status in ('PENDING', 'OK', 'TO_RENEW', 'ERROR', 'DISABLED'));

alter table external_account
    add column provider_ref varchar(200), -- the connector's id for the account in the current session
    add column synced_until date;         -- transactions are fetched again from a few days before this date
