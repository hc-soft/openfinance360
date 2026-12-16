-- An account created from a bank account gets an opening balance after its first sync:
-- the bank's balance minus the operations read (the bank only sends the last months).
alter table external_account add column reconcile_pending boolean not null default false;
