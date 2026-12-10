-- Asset categories: tag dimensions (e.g. purpose, risk level), each with its own
-- values (list TAG, parent_id = the dimension). An asset holds at most one value
-- per dimension; a position can override its asset's value.

alter table list_value add column parent_id bigint references list_value (list_value_id) on delete cascade;
create index ix_list_value_parent on list_value (parent_id);

insert into list_type (code) values ('TAG_DIMENSION');

-- Templates (workspace_id null), translated EN/FR/ES/DE.
insert into list_value (workspace_id, list_type_id, code, sort_order, system, attributes, parent_id) select null, list_type_id, 'PURPOSE', 0, false, '{}'::jsonb, null from list_type where code = 'TAG_DIMENSION';
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'en', 'Purpose' from list_value where workspace_id is null and code = 'PURPOSE' and list_type_id = (select list_type_id from list_type where code = 'TAG_DIMENSION');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'fr', 'Objectif' from list_value where workspace_id is null and code = 'PURPOSE' and list_type_id = (select list_type_id from list_type where code = 'TAG_DIMENSION');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'es', 'Objetivo' from list_value where workspace_id is null and code = 'PURPOSE' and list_type_id = (select list_type_id from list_type where code = 'TAG_DIMENSION');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'de', 'Zweck' from list_value where workspace_id is null and code = 'PURPOSE' and list_type_id = (select list_type_id from list_type where code = 'TAG_DIMENSION');
insert into list_value (workspace_id, list_type_id, code, sort_order, system, attributes, parent_id) select null, list_type_id, 'EMERGENCY_FUND', 0, false, '{}'::jsonb, (select list_value_id from list_value where workspace_id is null and code = 'PURPOSE' and list_type_id = (select list_type_id from list_type where code = 'TAG_DIMENSION')) from list_type where code = 'TAG';
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'en', 'Emergency fund' from list_value where workspace_id is null and code = 'EMERGENCY_FUND' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'fr', 'Matelas de sécurité' from list_value where workspace_id is null and code = 'EMERGENCY_FUND' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'es', 'Fondo de emergencia' from list_value where workspace_id is null and code = 'EMERGENCY_FUND' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'de', 'Notgroschen' from list_value where workspace_id is null and code = 'EMERGENCY_FUND' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value (workspace_id, list_type_id, code, sort_order, system, attributes, parent_id) select null, list_type_id, 'PROJECT', 10, false, '{}'::jsonb, (select list_value_id from list_value where workspace_id is null and code = 'PURPOSE' and list_type_id = (select list_type_id from list_type where code = 'TAG_DIMENSION')) from list_type where code = 'TAG';
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'en', 'Project' from list_value where workspace_id is null and code = 'PROJECT' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'fr', 'Projet' from list_value where workspace_id is null and code = 'PROJECT' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'es', 'Proyecto' from list_value where workspace_id is null and code = 'PROJECT' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'de', 'Projekt' from list_value where workspace_id is null and code = 'PROJECT' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value (workspace_id, list_type_id, code, sort_order, system, attributes, parent_id) select null, list_type_id, 'INVESTMENT', 20, false, '{}'::jsonb, (select list_value_id from list_value where workspace_id is null and code = 'PURPOSE' and list_type_id = (select list_type_id from list_type where code = 'TAG_DIMENSION')) from list_type where code = 'TAG';
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'en', 'Investment' from list_value where workspace_id is null and code = 'INVESTMENT' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'fr', 'Placement' from list_value where workspace_id is null and code = 'INVESTMENT' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'es', 'Inversión' from list_value where workspace_id is null and code = 'INVESTMENT' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'de', 'Geldanlage' from list_value where workspace_id is null and code = 'INVESTMENT' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value (workspace_id, list_type_id, code, sort_order, system, attributes, parent_id) select null, list_type_id, 'RETIREMENT', 30, false, '{}'::jsonb, (select list_value_id from list_value where workspace_id is null and code = 'PURPOSE' and list_type_id = (select list_type_id from list_type where code = 'TAG_DIMENSION')) from list_type where code = 'TAG';
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'en', 'Retirement' from list_value where workspace_id is null and code = 'RETIREMENT' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'fr', 'Retraite' from list_value where workspace_id is null and code = 'RETIREMENT' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'es', 'Jubilación' from list_value where workspace_id is null and code = 'RETIREMENT' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'de', 'Altersvorsorge' from list_value where workspace_id is null and code = 'RETIREMENT' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value (workspace_id, list_type_id, code, sort_order, system, attributes, parent_id) select null, list_type_id, 'RISK', 10, false, '{}'::jsonb, null from list_type where code = 'TAG_DIMENSION';
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'en', 'Risk level' from list_value where workspace_id is null and code = 'RISK' and list_type_id = (select list_type_id from list_type where code = 'TAG_DIMENSION');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'fr', 'Niveau de risque' from list_value where workspace_id is null and code = 'RISK' and list_type_id = (select list_type_id from list_type where code = 'TAG_DIMENSION');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'es', 'Nivel de riesgo' from list_value where workspace_id is null and code = 'RISK' and list_type_id = (select list_type_id from list_type where code = 'TAG_DIMENSION');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'de', 'Risikoniveau' from list_value where workspace_id is null and code = 'RISK' and list_type_id = (select list_type_id from list_type where code = 'TAG_DIMENSION');
insert into list_value (workspace_id, list_type_id, code, sort_order, system, attributes, parent_id) select null, list_type_id, 'DEFENSIVE', 0, false, '{}'::jsonb, (select list_value_id from list_value where workspace_id is null and code = 'RISK' and list_type_id = (select list_type_id from list_type where code = 'TAG_DIMENSION')) from list_type where code = 'TAG';
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'en', 'Defensive' from list_value where workspace_id is null and code = 'DEFENSIVE' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'fr', 'Défensif' from list_value where workspace_id is null and code = 'DEFENSIVE' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'es', 'Defensivo' from list_value where workspace_id is null and code = 'DEFENSIVE' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'de', 'Defensiv' from list_value where workspace_id is null and code = 'DEFENSIVE' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value (workspace_id, list_type_id, code, sort_order, system, attributes, parent_id) select null, list_type_id, 'BALANCED', 10, false, '{}'::jsonb, (select list_value_id from list_value where workspace_id is null and code = 'RISK' and list_type_id = (select list_type_id from list_type where code = 'TAG_DIMENSION')) from list_type where code = 'TAG';
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'en', 'Balanced' from list_value where workspace_id is null and code = 'BALANCED' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'fr', 'Équilibré' from list_value where workspace_id is null and code = 'BALANCED' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'es', 'Equilibrado' from list_value where workspace_id is null and code = 'BALANCED' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'de', 'Ausgewogen' from list_value where workspace_id is null and code = 'BALANCED' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value (workspace_id, list_type_id, code, sort_order, system, attributes, parent_id) select null, list_type_id, 'DYNAMIC', 20, false, '{}'::jsonb, (select list_value_id from list_value where workspace_id is null and code = 'RISK' and list_type_id = (select list_type_id from list_type where code = 'TAG_DIMENSION')) from list_type where code = 'TAG';
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'en', 'Dynamic' from list_value where workspace_id is null and code = 'DYNAMIC' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'fr', 'Dynamique' from list_value where workspace_id is null and code = 'DYNAMIC' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'es', 'Dinámico' from list_value where workspace_id is null and code = 'DYNAMIC' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'de', 'Dynamisch' from list_value where workspace_id is null and code = 'DYNAMIC' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value (workspace_id, list_type_id, code, sort_order, system, attributes, parent_id) select null, list_type_id, 'AGGRESSIVE', 30, false, '{}'::jsonb, (select list_value_id from list_value where workspace_id is null and code = 'RISK' and list_type_id = (select list_type_id from list_type where code = 'TAG_DIMENSION')) from list_type where code = 'TAG';
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'en', 'Aggressive' from list_value where workspace_id is null and code = 'AGGRESSIVE' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'fr', 'Offensif' from list_value where workspace_id is null and code = 'AGGRESSIVE' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'es', 'Agresivo' from list_value where workspace_id is null and code = 'AGGRESSIVE' and list_type_id = (select list_type_id from list_type where code = 'TAG');
insert into list_value_label (workspace_id, list_value_id, locale, label) select null, list_value_id, 'de', 'Offensiv' from list_value where workspace_id is null and code = 'AGGRESSIVE' and list_type_id = (select list_type_id from list_type where code = 'TAG');

-- Give existing workspaces a copy of the new templates (codes they already use are kept).
insert into list_value (workspace_id, list_type_id, code, sort_order, system, active, attributes, created_by, updated_by)
select w.workspace_id, t.list_type_id, t.code, t.sort_order, t.system, t.active, t.attributes, 'migration', 'migration'
from workspace w cross join list_value t
join list_type lt on lt.list_type_id = t.list_type_id
where t.workspace_id is null and lt.code in ('TAG_DIMENSION', 'TAG')
  and not exists (select 1 from list_value x where x.workspace_id = w.workspace_id and x.list_type_id = t.list_type_id and x.code = t.code);

insert into list_value_label (workspace_id, list_value_id, locale, label, created_by, updated_by)
select x.workspace_id, x.list_value_id, l.locale, l.label, 'migration', 'migration'
from list_value t join list_value_label l on l.list_value_id = t.list_value_id
join list_value x on x.workspace_id is not null and x.list_type_id = t.list_type_id and x.code = t.code and x.created_by = 'migration'
join list_type lt on lt.list_type_id = t.list_type_id
where t.workspace_id is null and lt.code in ('TAG_DIMENSION', 'TAG')
on conflict (list_value_id, locale) do nothing;

update list_value x set parent_id = xp.list_value_id
from list_value t join list_value tp on tp.list_value_id = t.parent_id
join list_value xp on xp.workspace_id is not null and xp.list_type_id = tp.list_type_id and xp.code = tp.code
where t.workspace_id is null and t.parent_id is not null and x.workspace_id = xp.workspace_id
  and x.list_type_id = t.list_type_id and x.code = t.code and x.parent_id is null;

create table asset_tag (
    asset_tag_id bigint generated always as identity primary key,
    workspace_id bigint not null references workspace (workspace_id) on delete cascade,
    asset_id     bigint not null references asset (asset_id) on delete cascade,
    dimension_id bigint not null references list_value (list_value_id) on delete cascade,
    tag_id       bigint not null references list_value (list_value_id) on delete cascade,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (asset_id, dimension_id)
);
create index ix_asset_tag_ws on asset_tag (workspace_id);

create table position_tag (
    position_tag_id bigint generated always as identity primary key,
    workspace_id bigint not null references workspace (workspace_id) on delete cascade,
    position_id  bigint not null references position (position_id) on delete cascade,
    dimension_id bigint not null references list_value (list_value_id) on delete cascade,
    tag_id       bigint not null references list_value (list_value_id) on delete cascade,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system',
    unique (position_id, dimension_id)
);
create index ix_position_tag_ws on position_tag (workspace_id);
