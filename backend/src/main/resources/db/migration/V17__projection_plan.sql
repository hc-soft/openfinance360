-- Projection plan: what is expected but not recorded yet.
-- DCA per year on a support (asset): replaces its recurring deposits and buys (DCA plans) for that year.
create table projection_dca_year (
    projection_dca_year_id bigint generated always as identity primary key,
    workspace_id    bigint not null references workspace (workspace_id) on delete cascade,
    asset_id        bigint not null references asset (asset_id) on delete cascade,
    year            integer not null check (year between 2000 and 2200),
    yearly_amount   numeric(18,2) not null check (yearly_amount >= 0),
    frequency       varchar(20) not null default 'MONTHLY' check (frequency in ('MONTHLY', 'QUARTERLY', 'SEMIANNUAL', 'YEARLY')),
    comment         text,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (asset_id, year)
);

-- One-off income (inheritance, bonus, sale) or expense (car, works): into or out of a position,
-- or spread over all the projected positions in proportion to their value when none is chosen.
create table projection_event (
    projection_event_id bigint generated always as identity primary key,
    workspace_id    bigint not null references workspace (workspace_id) on delete cascade,
    label           varchar(200) not null,
    event_date      date not null,
    -- Positive: income; negative: expense.
    amount          numeric(18,2) not null check (amount <> 0),
    position_id     bigint references position (position_id) on delete set null,
    comment         text,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system'
);
create index ix_projection_event on projection_event (workspace_id, event_date);
