-- Synchronisation from a Microsoft Money file: a bank_connection whose accounts are those of the file.
alter table bank_connection drop constraint bank_connection_connector_check;
alter table bank_connection add constraint bank_connection_connector_check check (connector in ('FILE', 'WOOB', 'MONEY'));

-- Every line of the file already dealt with, so that each one is looked at once: recorded as an operation,
-- recognised as an existing one, or left out as old history (operation_id null). It also stays here when its
-- operation is deleted or redated in the app, which is what keeps the line from coming back.
create table money_line (
    external_account_id bigint not null references external_account (external_account_id) on delete cascade,
    line_id             bigint not null,           -- Money's transaction handle (TRN.htrn); 0 = the account's opening balance
    line_date           date not null,             -- as last read in the file, to tell lines changed in Money
    amount              numeric(19,4) not null,
    operation_id        bigint references operation (operation_id) on delete set null,
    created_at          timestamptz not null default now(),
    primary key (external_account_id, line_id)
);
create index ix_money_line_operation on money_line (operation_id) where operation_id is not null;

-- The Money file sent from the browser, encrypted with ENCRYPTION_KEY; deleted once synchronised unless
-- the connection keeps it. A connection that reads the server's folder has none.
create table money_upload (
    bank_connection_id bigint primary key references bank_connection (bank_connection_id) on delete cascade,
    content            bytea not null,
    uploaded_at        timestamptz not null default now()
);
