-- Real estate and loans for the projections.
-- A property is valued by dated valuations (one a year, say) and projected with a yearly change per scenario.
-- RENTAL properties also bring rents and charges, whose net income is paid into a position (or kept as cash).
create table property (
    property_id     bigint generated always as identity primary key,
    workspace_id    bigint not null references workspace (workspace_id) on delete cascade,
    name            varchar(200) not null,
    -- MAIN_RESIDENCE, SECONDARY_RESIDENCE (valued only) or RENTAL (valued, with rents and charges).
    usage           varchar(30) not null check (usage in ('MAIN_RESIDENCE', 'SECONDARY_RESIDENCE', 'RENTAL')),
    -- Share held, in % (e.g. 50 for a couple holding it half each in separate workspaces).
    ownership_pct   numeric(7,4) not null default 100 check (ownership_pct > 0 and ownership_pct <= 100),
    -- A position already recording the property: the projections use the property instead of it.
    position_id     bigint references position (position_id) on delete set null,
    acquisition_date  date,
    acquisition_price numeric(18,2),
    -- Acquisition fees (notary, agency, works): part of the cost for the yield on cost.
    acquisition_fees  numeric(18,2),
    growth_pessimistic numeric(9,6),
    growth_prudent     numeric(9,6),
    growth_central     numeric(9,6),
    growth_optimistic  numeric(9,6),
    -- RENTAL: monthly rent excluding charges, and yearly charges.
    monthly_rent      numeric(18,2),
    rent_growth       numeric(9,6),
    vacancy_pct       numeric(7,4),
    management_pct    numeric(7,4),
    property_tax      numeric(18,2),
    condo_fees        numeric(18,2),
    insurance         numeric(18,2),
    other_charges     numeric(18,2),
    income_position_id bigint references position (position_id) on delete set null,
    comment         text,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (workspace_id, name)
);

-- Value of the whole property on a date (an estimate, an appraisal, the purchase); the share held applies on top.
create table property_value (
    property_value_id bigint generated always as identity primary key,
    workspace_id    bigint not null references workspace (workspace_id) on delete cascade,
    property_id     bigint not null references property (property_id) on delete cascade,
    value_date      date not null,
    value           numeric(18,2) not null check (value >= 0),
    comment         text,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (property_id, value_date)
);

-- A loan repaid by constant monthly instalments (amortising), with optional monthly insurance and early repayments.
create table loan (
    loan_id         bigint generated always as identity primary key,
    workspace_id    bigint not null references workspace (workspace_id) on delete cascade,
    name            varchar(200) not null,
    kind            varchar(30) not null check (kind in ('MORTGAGE', 'CAR', 'CONSUMER', 'OTHER')),
    property_id     bigint references property (property_id) on delete set null,
    principal       numeric(18,2) not null check (principal > 0),
    annual_rate     numeric(9,6) not null check (annual_rate >= 0 and annual_rate < 1),
    duration_months integer not null check (duration_months between 1 and 600),
    -- Date the funds were released: the first instalment falls one month later.
    start_date      date not null,
    insurance_monthly numeric(18,2) not null default 0,
    -- Share of the loan borne, in %.
    ownership_pct   numeric(7,4) not null default 100 check (ownership_pct > 0 and ownership_pct <= 100),
    -- The position the instalments are paid from; none: paid from income, outside the projection.
    payment_position_id bigint references position (position_id) on delete set null,
    comment         text,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (workspace_id, name)
);

-- Early repayment: REDUCE_DURATION keeps the instalment, REDUCE_INSTALMENT keeps the end date.
create table loan_prepayment (
    loan_prepayment_id bigint generated always as identity primary key,
    workspace_id    bigint not null references workspace (workspace_id) on delete cascade,
    loan_id         bigint not null references loan (loan_id) on delete cascade,
    prepayment_date date not null,
    amount          numeric(18,2) not null check (amount > 0),
    mode            varchar(30) not null check (mode in ('REDUCE_DURATION', 'REDUCE_INSTALMENT')),
    -- Early repayment fees (indemnités de remboursement anticipé).
    fees            numeric(18,2) not null default 0,
    comment         text,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (loan_id, prepayment_date)
);

create index ix_property_value on property_value (property_id, value_date);
create index ix_loan_prepayment on loan_prepayment (loan_id, prepayment_date);
