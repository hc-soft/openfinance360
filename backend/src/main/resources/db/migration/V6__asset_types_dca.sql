-- Asset types (e.g. "Livret A", "LDD", "ETF World"): projection assumptions shared by several assets (supports).
-- An asset follows its type for every value it leaves empty; the type follows the defaults of its asset class.
create table asset_type (
    asset_type_id  bigint generated always as identity primary key,
    workspace_id   bigint not null references workspace (workspace_id) on delete cascade,
    name           varchar(200) not null,
    asset_class_id bigint not null references list_value (list_value_id),
    growth_prudent     numeric(9,6),
    growth_central     numeric(9,6),
    growth_optimistic  numeric(9,6),
    yield_prudent      numeric(9,6),
    yield_central      numeric(9,6),
    yield_optimistic   numeric(9,6),
    comment        text,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (workspace_id, name)
);

-- Dated rates of a type (e.g. Livret A 1.7 % from 2026-02-01), merged with the rates of its assets and positions.
create table asset_type_rate (
    asset_type_rate_id bigint generated always as identity primary key,
    workspace_id   bigint not null references workspace (workspace_id) on delete cascade,
    asset_type_id  bigint not null references asset_type (asset_type_id) on delete cascade,
    annual_rate    numeric(9,6) not null,
    effective_date date not null,
    end_date       date,
    comment        text,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (asset_type_id, effective_date)
);

alter table asset add column asset_type_id bigint references asset_type (asset_type_id) on delete set null;
create index ix_asset_type on asset (asset_type_id);

-- Move the assumptions already entered on assets to a type named after the asset (assets with the same
-- name share one type), so that they are entered once; the assets then follow their type.
insert into asset_type (workspace_id, name, asset_class_id, growth_prudent, growth_central, growth_optimistic,
                        yield_prudent, yield_central, yield_optimistic, comment)
select distinct on (a.workspace_id, a.name) a.workspace_id, a.name, a.asset_class_id,
       p.growth_prudent, p.growth_central, p.growth_optimistic, p.yield_prudent, p.yield_central, p.yield_optimistic, p.comment
from asset a
left join asset_projection p on p.asset_id = a.asset_id
where p.asset_id is not null or exists (select 1 from asset_projection_rate r where r.asset_id = a.asset_id)
order by a.workspace_id, a.name, a.asset_id;

update asset a set asset_type_id = t.asset_type_id
from asset_type t
where t.workspace_id = a.workspace_id and t.name = a.name
  and (exists (select 1 from asset_projection p where p.asset_id = a.asset_id)
       or exists (select 1 from asset_projection_rate r where r.asset_id = a.asset_id));

insert into asset_type_rate (workspace_id, asset_type_id, annual_rate, effective_date, end_date, comment)
select distinct on (a.asset_type_id, r.effective_date) r.workspace_id, a.asset_type_id, r.annual_rate, r.effective_date, r.end_date, r.comment
from asset_projection_rate r join asset a on a.asset_id = r.asset_id
where a.asset_type_id is not null
order by a.asset_type_id, r.effective_date, r.asset_id;

delete from asset_projection_rate r using asset a where a.asset_id = r.asset_id and a.asset_type_id is not null;
delete from asset_projection p using asset a where a.asset_id = p.asset_id and a.asset_type_id is not null;

-- DCA plans are recurring buys or deposits: every six months is now possible, and a plan can stop at an end date.
alter table recurring_template drop constraint recurring_template_frequency_check;
alter table recurring_template add constraint recurring_template_frequency_check
    check (frequency in ('MONTHLY', 'QUARTERLY', 'SEMIANNUAL', 'YEARLY'));
alter table recurring_template add column end_date date;
