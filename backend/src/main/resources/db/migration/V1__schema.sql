-- OpenFinance360 v1 schema.
-- Conventions: snake_case, primary key <table>_id, audit columns on every table,
-- amounts numeric(19,4), quantities numeric(24,8), rates numeric(9,6).
-- Every business table carries workspace_id; global tables are marked as such.

-- ---------------------------------------------------------------- global
create table app_user (
    user_id      bigint generated always as identity primary key,
    email        varchar(320) not null,
    name         varchar(200) not null,
    locale       varchar(10),                       -- null = browser language
    theme        varchar(10)  not null default 'system',
    active       boolean      not null default true,
    last_login_at timestamptz,
    created_at   timestamptz not null default now(),
    created_by   varchar(320) not null default 'system',
    updated_at   timestamptz not null default now(),
    updated_by   varchar(320) not null default 'system'
);
create unique index ux_app_user_email on app_user (lower(email));

create table user_identity (
    user_identity_id bigint generated always as identity primary key,
    user_id     bigint not null references app_user (user_id) on delete cascade,
    provider    varchar(40)  not null,
    subject     varchar(255) not null,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (provider, subject)
);

create table refresh_token (
    refresh_token_id bigint generated always as identity primary key,
    user_id     bigint not null references app_user (user_id) on delete cascade,
    token_hash  varchar(64) not null unique,
    expires_at  timestamptz not null,
    revoked     boolean not null default false,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system'
);

-- Server-level parameters (key/value), managed by the server admin.
create table server_parameter (
    server_parameter_id bigint generated always as identity primary key,
    param_key   varchar(100) not null unique,
    param_value text,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system'
);

-- List types are global; list values are per workspace (copied from the
-- templates, workspace_id null, when a workspace is created).
create table list_type (
    list_type_id bigint generated always as identity primary key,
    code        varchar(40) not null unique,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system'
);

create table workspace (
    workspace_id        bigint generated always as identity primary key,
    name                varchar(200) not null,
    default_currency    varchar(3)   not null default 'EUR',
    default_locale      varchar(10)  not null default 'en',
    timezone            varchar(60)  not null default 'Europe/Paris',
    social_charges_rate numeric(9,6) not null default 0.172000,
    closed_position_threshold numeric(24,8) not null default 0.001,
    enabled_price_connectors varchar(200) not null default 'YAHOO',
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system'
);

create table workspace_member (
    workspace_member_id bigint generated always as identity primary key,
    workspace_id bigint not null references workspace (workspace_id) on delete cascade,
    user_id      bigint not null references app_user (user_id) on delete cascade,
    role         varchar(10) not null check (role in ('ADMIN', 'USER', 'READER')),
    active       boolean not null default true,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (workspace_id, user_id)
);

create table list_value (
    list_value_id bigint generated always as identity primary key,
    workspace_id  bigint references workspace (workspace_id) on delete cascade, -- null = template
    list_type_id  bigint not null references list_type (list_type_id),
    code          varchar(60) not null,
    sort_order    int not null default 0,
    system        boolean not null default false,  -- code drives behaviour: cannot be deleted
    active        boolean not null default true,
    attributes    jsonb not null default '{}'::jsonb,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system'
);
create unique index ux_list_value_code on list_value (coalesce(workspace_id, 0), list_type_id, code);

create table list_value_label (
    list_value_label_id bigint generated always as identity primary key,
    workspace_id  bigint references workspace (workspace_id) on delete cascade,
    list_value_id bigint not null references list_value (list_value_id) on delete cascade,
    locale        varchar(10) not null,
    label         varchar(200) not null,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (list_value_id, locale)
);

create table currency (
    currency_id  bigint generated always as identity primary key,
    workspace_id bigint not null references workspace (workspace_id) on delete cascade,
    code         varchar(3) not null,
    symbol       varchar(8) not null,
    decimals     int not null default 2,
    active       boolean not null default true,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (workspace_id, code)
);

-- v2: exchange rates. Kept here so v2 needs no structural migration.
create table fx_rate (
    fx_rate_id   bigint generated always as identity primary key,
    workspace_id bigint not null references workspace (workspace_id) on delete cascade,
    base_currency  varchar(3) not null,
    quote_currency varchar(3) not null,
    rate_date    date not null,
    rate         numeric(19,8) not null,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (workspace_id, base_currency, quote_currency, rate_date)
);

create table holder (
    holder_id    bigint generated always as identity primary key,
    workspace_id bigint not null references workspace (workspace_id) on delete cascade,
    name         varchar(200) not null,
    user_id      bigint references app_user (user_id) on delete set null,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system'
);
create index ix_holder_ws on holder (workspace_id);

create table email_settings (
    email_settings_id bigint generated always as identity primary key,
    workspace_id bigint not null unique references workspace (workspace_id) on delete cascade,
    enabled      boolean not null default false,
    frequency    varchar(10) not null default 'WEEKLY' check (frequency in ('WEEKLY', 'MONTHLY')),
    day_of_week  int not null default 5,          -- ISO: 1 = Monday ... 5 = Friday
    day_of_month int not null default 1,
    recipient_user_ids bigint[] not null default '{}',
    smtp_host    varchar(255),
    smtp_port    int,
    smtp_username varchar(255),
    smtp_password_enc text,                       -- AES-GCM, never returned by the API
    smtp_from    varchar(320),
    smtp_starttls boolean not null default true,
    last_sent_on date,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system'
);

-- ---------------------------------------------------------------- domain
create table account (
    account_id      bigint generated always as identity primary key,
    workspace_id    bigint not null references workspace (workspace_id) on delete cascade,
    name            varchar(200) not null,
    holder_id       bigint not null references holder (holder_id), -- owner; a holder may be linked to a user
    institution     varchar(200),
    account_type_id bigint not null references list_value (list_value_id),
    currency        varchar(3) not null,
    opening_date    date,
    connection_info jsonb,                         -- reserved for future bank connections
    closed          boolean not null default false,
    comment         text,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system'
);
create index ix_account_ws on account (workspace_id);

create table account_permission (
    account_permission_id bigint generated always as identity primary key,
    workspace_id bigint not null references workspace (workspace_id) on delete cascade,
    account_id   bigint not null references account (account_id) on delete cascade,
    user_id      bigint not null references app_user (user_id) on delete cascade,
    access_level varchar(5) not null check (access_level in ('READ', 'WRITE')),
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (account_id, user_id)
);

create table asset (
    asset_id        bigint generated always as identity primary key,
    workspace_id    bigint not null references workspace (workspace_id) on delete cascade,
    name            varchar(200) not null,
    code            varchar(60)  not null,
    isin            varchar(12),
    price_key       varchar(60),
    asset_class_id  bigint not null references list_value (list_value_id),
    valuation_mode  varchar(15) not null check (valuation_mode in ('MARKET_PRICE', 'BALANCE')),
    price_source    varchar(20) not null default 'MANUAL',
    currency        varchar(3)  not null,
    family_id       bigint references list_value (list_value_id),
    tags            text[] not null default '{}',
    url             varchar(500),
    interest_method varchar(10) not null default 'NONE' check (interest_method in ('DAILY', 'FORTNIGHT', 'NONE')),
    capitalisation  varchar(12) not null default 'YEAR_END' check (capitalisation in ('YEAR_END', 'ANNIVERSARY')),
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system'
);
create index ix_asset_ws on asset (workspace_id);

create table asset_price (
    asset_price_id bigint generated always as identity primary key,
    workspace_id   bigint not null references workspace (workspace_id) on delete cascade,
    asset_id       bigint not null references asset (asset_id) on delete cascade,
    price_date     date not null,
    price          numeric(19,6) not null,
    subscription_price numeric(19,6),             -- SCPI: price paid; price = withdrawal value
    source         varchar(20) not null,
    comment        text,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (asset_id, price_date)
);

-- Price fetch failures, shown as warnings in the UI and in the e-mail.
create table price_fetch_log (
    price_fetch_log_id bigint generated always as identity primary key,
    workspace_id   bigint not null references workspace (workspace_id) on delete cascade,
    asset_id       bigint not null references asset (asset_id) on delete cascade,
    fetched_at     timestamptz not null default now(),
    success        boolean not null,
    message        text,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system'
);
create index ix_price_fetch_log on price_fetch_log (workspace_id, asset_id, fetched_at desc);

create table position (
    position_id     bigint generated always as identity primary key,
    workspace_id    bigint not null references workspace (workspace_id) on delete cascade,
    account_id      bigint not null references account (account_id) on delete cascade,
    asset_id        bigint not null references asset (asset_id),
    interest_method varchar(10) check (interest_method in ('DAILY', 'FORTNIGHT', 'NONE')), -- null = asset's
    rate_cycle      varchar(12) check (rate_cycle in ('YEAR_END', 'ANNIVERSARY')),         -- null = asset's
    income_destination_position_id bigint references position (position_id) on delete set null,
    closed          boolean not null default false,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (account_id, asset_id)
);
create index ix_position_ws on position (workspace_id);

create table position_rate (
    position_rate_id bigint generated always as identity primary key,
    workspace_id   bigint not null references workspace (workspace_id) on delete cascade,
    position_id    bigint not null references position (position_id) on delete cascade,
    annual_rate    numeric(9,6) not null,
    effective_date date not null,
    end_date       date,
    comment        text,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system'
);
create index ix_position_rate on position_rate (position_id, effective_date);

create table operation (
    operation_id      bigint generated always as identity primary key,
    workspace_id      bigint not null references workspace (workspace_id) on delete cascade,
    position_id       bigint not null references position (position_id) on delete cascade,
    operation_date    date not null,
    value_date        date not null,
    operation_type_id bigint not null references list_value (list_value_id),
    amount            numeric(19,4) not null default 0,
    quantity          numeric(24,8),
    unit_price        numeric(19,6),
    fees              numeric(19,4),
    transfer_id       uuid,
    comment           text,
    source            varchar(10) not null default 'MANUAL' check (source in ('MANUAL', 'IMPORT', 'SYSTEM')),
    source_file       varchar(255),
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system'
);
create index ix_operation_pos on operation (position_id, operation_date);
create index ix_operation_ws on operation (workspace_id, operation_date);
create index ix_operation_transfer on operation (transfer_id) where transfer_id is not null;

create table recurring_template (
    recurring_template_id bigint generated always as identity primary key,
    workspace_id      bigint not null references workspace (workspace_id) on delete cascade,
    position_id       bigint not null references position (position_id) on delete cascade,
    operation_type_id bigint not null references list_value (list_value_id),
    destination_position_id bigint references position (position_id) on delete set null,
    amount            numeric(19,4) not null,
    frequency         varchar(10) not null check (frequency in ('MONTHLY', 'QUARTERLY', 'YEARLY')),
    next_date         date not null,
    comment           text,
    active            boolean not null default true,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system'
);

create table import_mapping (
    import_mapping_id bigint generated always as identity primary key,
    workspace_id bigint not null references workspace (workspace_id) on delete cascade,
    institution  varchar(200) not null,
    mapping      jsonb not null,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (workspace_id, institution)
);

create table custom_dashboard (
    custom_dashboard_id bigint generated always as identity primary key,
    workspace_id bigint not null references workspace (workspace_id) on delete cascade,
    user_id      bigint not null references app_user (user_id) on delete cascade,
    name         varchar(200) not null,
    layout       jsonb not null default '[]'::jsonb,
    sort_order   int not null default 0,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system'
);

-- ---------------------------------------------------------------- history
create table daily_position_value (
    daily_position_value_id bigint generated always as identity primary key,
    workspace_id   bigint not null references workspace (workspace_id) on delete cascade,
    position_id    bigint not null references position (position_id) on delete cascade,
    value_date     date not null,
    value          numeric(19,4) not null,
    quantity       numeric(24,8),
    price          numeric(19,6),
    net_deposits   numeric(19,4) not null,        -- flows of the day (signed)
    external_deposits numeric(19,4) not null default 0, -- deposits/withdrawals only (workspace view)
    cumulative_net_deposits numeric(19,4) not null,
    accrued_interest numeric(19,4) not null default 0,
    daily_gain     numeric(19,4) not null,
    cumulative_gain numeric(19,4) not null,
    daily_return   numeric(19,10) not null,
    estimated      boolean not null default false,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (position_id, value_date)
);
create index ix_dpv_ws_date on daily_position_value (workspace_id, value_date);

-- Positions whose history must be recomputed from a date (background queue).
create table recompute_request (
    recompute_request_id bigint generated always as identity primary key,
    workspace_id bigint not null references workspace (workspace_id) on delete cascade,
    position_id  bigint not null references position (position_id) on delete cascade,
    from_date    date not null,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (position_id)
);

-- Idempotency of scheduled jobs.
create table job_run (
    job_run_id  bigint generated always as identity primary key,
    job_name    varchar(60) not null,
    workspace_id bigint references workspace (workspace_id) on delete cascade,
    run_date    date not null,
    status      varchar(10) not null,
    message     text,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system'
);
create index ix_job_run on job_run (job_name, workspace_id, run_date);
