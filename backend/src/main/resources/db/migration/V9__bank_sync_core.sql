-- Bank synchronisation core: connections to institutions, the accounts they expose, a log of every
-- import or sync, and transaction identifiers on operations so a line is never imported twice.

-- One access to an institution. One login usually exposes several accounts (external_account).
create table bank_connection (
    bank_connection_id bigint generated always as identity primary key,
    workspace_id       bigint not null references workspace (workspace_id) on delete cascade,
    name               varchar(200) not null,
    connector          varchar(20) not null check (connector in ('FILE', 'ENABLE_BANKING', 'WOOB')),
    institution        varchar(200),
    holder_id          bigint references holder (holder_id) on delete set null,
    status             varchar(10) not null default 'OK' check (status in ('OK', 'TO_RENEW', 'ERROR', 'DISABLED')),
    consent_expires_at date,                       -- PSD2 consent: renewed every 180 days
    last_sync_at       timestamptz,
    settings           jsonb not null default '{}'::jsonb, -- connector settings that are not secret
    secret             bytea,                      -- encrypted credentials or tokens; never sent to the browser
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system'
);
create index ix_bank_connection_ws on bank_connection (workspace_id);

-- An account as the institution sees it, linked to a position (savings account, current account)
-- or to an account whose lines are matched to positions by ISIN (life insurance, PEA, employee savings).
create table external_account (
    external_account_id bigint generated always as identity primary key,
    workspace_id        bigint not null references workspace (workspace_id) on delete cascade,
    bank_connection_id  bigint not null references bank_connection (bank_connection_id) on delete cascade,
    external_id         varchar(100) not null,     -- account number, OFX ACCTID or the connector's id
    label               varchar(200),
    kind                varchar(40),
    currency            varchar(3),
    position_id         bigint references position (position_id) on delete set null,
    account_id          bigint references account (account_id) on delete set null,
    ignored             boolean not null default false,
    last_balance        numeric(19,4),
    last_balance_date   date,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (bank_connection_id, external_id)
);
create index ix_external_account_position on external_account (position_id) where position_id is not null;

-- One file import or one synchronisation run, with what it did.
create table sync_run (
    sync_run_id         bigint generated always as identity primary key,
    workspace_id        bigint not null references workspace (workspace_id) on delete cascade,
    bank_connection_id  bigint references bank_connection (bank_connection_id) on delete set null,
    position_id         bigint references position (position_id) on delete set null,
    kind                varchar(10) not null check (kind in ('FILE', 'SYNC')),
    file_name           varchar(255),
    started_at          timestamptz not null default now(),
    finished_at         timestamptz,
    read_count          int not null default 0,
    created_count       int not null default 0,
    linked_count        int not null default 0,
    skipped_count       int not null default 0,
    success             boolean not null default true,
    message             text,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system'
);
create index ix_sync_run_ws on sync_run (workspace_id, started_at desc);

alter table operation
    add column external_id    varchar(100),      -- the institution's transaction id (OFX FITID, PSD2 transactionId)
    add column import_hash    varchar(64),       -- fallback fingerprint: date, amount, label, rank in the day
    add column bank_label     varchar(500),      -- label as the institution wrote it (comment stays editable)
    add column booking_status varchar(7) not null default 'BOOKED' check (booking_status in ('PENDING', 'BOOKED')),
    add column sync_run_id    bigint references sync_run (sync_run_id) on delete set null;

alter table operation drop constraint operation_source_check;
alter table operation add constraint operation_source_check check (source in ('MANUAL', 'IMPORT', 'SYSTEM', 'SYNC'));

-- Not unique: some institutions reuse transaction ids; duplicates are decided in code.
create index ix_operation_external_id on operation (position_id, external_id) where external_id is not null;
create index ix_operation_import_hash on operation (position_id, import_hash) where import_hash is not null;
