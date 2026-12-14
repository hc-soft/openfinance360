-- Wealth projection assumptions, per asset (support). Rates are fractions (0.05 = 5 %).
-- A null value means the default of the asset class (see ProjectionDefaults).
create table asset_projection (
    asset_projection_id bigint generated always as identity primary key,
    workspace_id   bigint not null references workspace (workspace_id) on delete cascade,
    asset_id       bigint not null unique references asset (asset_id) on delete cascade,
    -- Market-priced assets: yearly change of the price (ETF total return, SCPI share revaluation).
    -- Balance assets: long-term rate, used when no dated rate covers the date.
    growth_prudent     numeric(9,6),
    growth_central     numeric(9,6),
    growth_optimistic  numeric(9,6),
    -- Yearly distribution (SCPI dividends), as a fraction of the value; paid to the position's
    -- income destination when it has one, else reinvested.
    yield_prudent      numeric(9,6),
    yield_central      numeric(9,6),
    yield_optimistic   numeric(9,6),
    comment        text,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system'
);

-- Dated rates of a balance asset (livret, euro fund), past or future, shared by all its positions:
-- e.g. Livret A 2.6 % from 2027-02-01. Merged with the positions' own rates (position_rate): on a date,
-- the rate that started last and has not ended applies.
create table asset_projection_rate (
    asset_projection_rate_id bigint generated always as identity primary key,
    workspace_id   bigint not null references workspace (workspace_id) on delete cascade,
    asset_id       bigint not null references asset (asset_id) on delete cascade,
    annual_rate    numeric(9,6) not null,
    effective_date date not null,
    end_date       date,
    comment        text,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (asset_id, effective_date)
);
