-- Operation categories (budget): Income / Expense > Category > Subcategory, as in Microsoft Money.
-- An operation is split over one or more categories, each line with its own signed amount
-- (a refund inside a purchase is a line of the other sign). Categories are optional.

-- Expense families (e.g. fixed costs, everyday spending, leisure): a list the admin manages.
insert into list_type (code) values ('EXPENSE_FAMILY');

insert into list_value (workspace_id, list_type_id, code, sort_order, system, attributes) select null, list_type_id, 'FIXED', 0, false, '{}'::jsonb from list_type where code = 'EXPENSE_FAMILY';
insert into list_value (workspace_id, list_type_id, code, sort_order, system, attributes) select null, list_type_id, 'EVERYDAY', 10, false, '{}'::jsonb from list_type where code = 'EXPENSE_FAMILY';
insert into list_value (workspace_id, list_type_id, code, sort_order, system, attributes) select null, list_type_id, 'LEISURE', 20, false, '{}'::jsonb from list_type where code = 'EXPENSE_FAMILY';
insert into list_value (workspace_id, list_type_id, code, sort_order, system, attributes) select null, list_type_id, 'EXCEPTIONAL', 30, false, '{}'::jsonb from list_type where code = 'EXPENSE_FAMILY';
insert into list_value (workspace_id, list_type_id, code, sort_order, system, attributes) select null, list_type_id, 'SAVINGS', 40, false, '{}'::jsonb from list_type where code = 'EXPENSE_FAMILY';

insert into list_value_label (workspace_id, list_value_id, locale, label)
select null, v.list_value_id, l.locale, l.label
from list_value v join list_type t on t.list_type_id = v.list_type_id and t.code = 'EXPENSE_FAMILY'
join (values
    ('FIXED', 'en', 'Fixed costs'), ('FIXED', 'fr', 'Charges fixes'), ('FIXED', 'es', 'Gastos fijos'), ('FIXED', 'de', 'Fixkosten'),
    ('EVERYDAY', 'en', 'Everyday spending'), ('EVERYDAY', 'fr', 'Dépenses courantes'), ('EVERYDAY', 'es', 'Gastos corrientes'), ('EVERYDAY', 'de', 'Laufende Ausgaben'),
    ('LEISURE', 'en', 'Leisure'), ('LEISURE', 'fr', 'Loisirs'), ('LEISURE', 'es', 'Ocio'), ('LEISURE', 'de', 'Freizeit'),
    ('EXCEPTIONAL', 'en', 'Exceptional'), ('EXCEPTIONAL', 'fr', 'Exceptionnel'), ('EXCEPTIONAL', 'es', 'Excepcional'), ('EXCEPTIONAL', 'de', 'Außergewöhnlich'),
    ('SAVINGS', 'en', 'Savings'), ('SAVINGS', 'fr', 'Épargne'), ('SAVINGS', 'es', 'Ahorro'), ('SAVINGS', 'de', 'Sparen')
) as l (code, locale, label) on l.code = v.code
where v.workspace_id is null;

-- Copy the templates into the existing workspaces.
insert into list_value (workspace_id, list_type_id, code, sort_order, system, active, attributes)
select w.workspace_id, v.list_type_id, v.code, v.sort_order, v.system, v.active, v.attributes
from workspace w cross join list_value v join list_type t on t.list_type_id = v.list_type_id and t.code = 'EXPENSE_FAMILY'
where v.workspace_id is null;

insert into list_value_label (workspace_id, list_value_id, locale, label)
select w.workspace_id, w.list_value_id, l.locale, l.label
from list_value t join list_value_label l on l.list_value_id = t.list_value_id
join list_type lt on lt.list_type_id = t.list_type_id and lt.code = 'EXPENSE_FAMILY'
join list_value w on w.workspace_id is not null and w.list_type_id = t.list_type_id and w.code = t.code
where t.workspace_id is null;

-- Account types whose operations can be categorised (current accounts, savings, cash...), not
-- investment wrappers (life insurance, PEA, brokerage, retirement and employee savings plans).
update list_value set attributes = attributes || '{"categories": true}'::jsonb
where code in ('SAVINGS', 'CASH', 'TERM_DEPOSIT', 'REAL_ESTATE', 'OTHER')
  and list_type_id = (select list_type_id from list_type where code = 'ACCOUNT_TYPE');

create table category (
    category_id  bigint generated always as identity primary key,
    workspace_id bigint not null references workspace (workspace_id) on delete cascade,
    -- null for a category, the category for a subcategory (two levels under Income / Expense).
    parent_id    bigint references category (category_id) on delete cascade,
    kind         varchar(7) not null check (kind in ('INCOME', 'EXPENSE')),
    name         varchar(120) not null,
    -- EXPENSE_FAMILY value; a subcategory without one takes its category's.
    family_id    bigint references list_value (list_value_id) on delete set null,
    sort_order   int not null default 0,
    active       boolean not null default true,
    comment      text,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system'
);
create unique index ux_category_name on category (workspace_id, kind, coalesce(parent_id, 0), lower(name));
create index ix_category_parent on category (parent_id);

create table operation_split (
    operation_split_id bigint generated always as identity primary key,
    workspace_id bigint not null references workspace (workspace_id) on delete cascade,
    operation_id bigint not null references operation (operation_id) on delete cascade,
    -- null: a line left uncategorised (the rest of a partly categorised operation).
    category_id  bigint references category (category_id),
    amount       numeric(19,4) not null,
    memo         text,
    line_no      int not null default 0,
    created_at  timestamptz not null default now(),
    created_by  varchar(320) not null default 'system',
    updated_at  timestamptz not null default now(),
    updated_by  varchar(320) not null default 'system'
);
create index ix_operation_split_op on operation_split (operation_id, line_no);
create index ix_operation_split_cat on operation_split (category_id);
