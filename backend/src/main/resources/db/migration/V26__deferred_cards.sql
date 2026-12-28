-- Deferred debit cards: an account of its own for each card, with the current account that pays it. Purchases are
-- recorded on the card; on the debit day of the month, the current account pays the statement by a transfer.
alter table account
    add column settlement_account_id bigint references account (account_id) on delete set null,
    -- Day of the month the statement is closed, and day it is debited; 31 = the last day of the month.
    add column card_cutoff_day int check (card_cutoff_day between 1 and 31),
    add column card_debit_day  int check (card_debit_day between 1 and 31);
create index ix_account_settlement on account (settlement_account_id) where settlement_account_id is not null;

-- The account type, in the templates and in every workspace. Its operations are categorised, like a current account's.
insert into list_value (workspace_id, list_type_id, code, sort_order, system, attributes)
select w.workspace_id, t.list_type_id, 'DEFERRED_CARD', 45, true, '{"categories": true}'::jsonb
from list_type t
cross join (select workspace_id from workspace union all select null) w
where t.code = 'ACCOUNT_TYPE'
  and not exists (select 1 from list_value v where v.list_type_id = t.list_type_id and v.code = 'DEFERRED_CARD'
                  and v.workspace_id is not distinct from w.workspace_id);

insert into list_value_label (workspace_id, list_value_id, locale, label)
select v.workspace_id, v.list_value_id, l.locale, l.label
from list_value v
join list_type t on t.list_type_id = v.list_type_id and t.code = 'ACCOUNT_TYPE'
cross join (values ('en', 'Deferred debit card'), ('fr', 'Carte à débit différé'),
                   ('es', 'Tarjeta de débito diferido'), ('de', 'Karte mit Sammelabbuchung')) as l (locale, label)
where v.code = 'DEFERRED_CARD'
on conflict (list_value_id, locale) do nothing;
