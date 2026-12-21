-- Changes to a loan over time (rescheduling, renegotiation): from its date, a new rate and/or a new instalment or
-- duration, and optionally a new monthly insurance. Applies to the instalments falling on or after that date.
create table loan_change (
    loan_change_id  bigint generated always as identity primary key,
    workspace_id    bigint not null references workspace (workspace_id) on delete cascade,
    loan_id         bigint not null references loan (loan_id) on delete cascade,
    change_date     date not null,
    -- New yearly rate; null keeps the rate in force.
    annual_rate     numeric(9,6) check (annual_rate >= 0 and annual_rate < 1),
    -- KEEP_END_DATE: the instalment is recomputed to end on the same date;
    -- KEEP_INSTALMENT: the instalment stays, the duration follows;
    -- SET_DURATION: new total duration (months since the start), the instalment follows;
    -- SET_INSTALMENT: new instalment, the duration follows.
    effect          varchar(30) not null check (effect in ('KEEP_END_DATE', 'KEEP_INSTALMENT', 'SET_DURATION', 'SET_INSTALMENT')),
    duration_months integer check (duration_months between 1 and 600),
    instalment      numeric(18,2) check (instalment > 0),
    -- New monthly insurance; null keeps the insurance in force.
    insurance_monthly numeric(18,2) check (insurance_monthly >= 0),
    -- Fees of the change (renegotiation fees, endorsement).
    fees            numeric(18,2) not null default 0,
    comment         text,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (loan_id, change_date),
    check (effect <> 'SET_DURATION' or duration_months is not null),
    check (effect <> 'SET_INSTALMENT' or instalment is not null)
);

create index ix_loan_change on loan_change (loan_id, change_date);
