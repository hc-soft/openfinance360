-- Payee of an operation (who is paid or pays), apart from the comment. Used on the account types that also
-- have categories (current accounts, savings, cash...), not on investment wrappers such as life insurance.
alter table operation add column payee text;

-- Until now the payee was kept in the comment of those accounts: imports wrote "payee · memo".
-- Move it, the memo staying in the comment. Left as they are: linked operations, statements and adjustments
-- (their comment is a note), operations made from a recurring template, and texts written by the application.
update operation o
set payee   = trim(split_part(o.comment, ' · ', 1)),
    comment = case when position(' · ' in o.comment) > 0
                   then nullif(trim(substr(o.comment, position(' · ' in o.comment) + 3)), '') end
from position p
join account a on a.account_id = p.account_id
join list_value at on at.list_value_id = a.account_type_id,
     list_value ot
where p.position_id = o.position_id
  and ot.list_value_id = o.operation_type_id
  and coalesce((at.attributes ->> 'categories')::boolean, false)
  and o.source in ('MANUAL', 'IMPORT', 'SYNC')
  and o.transfer_id is null
  and ot.code not in ('VALUATION', 'ADJUSTMENT')
  and trim(split_part(o.comment, ' · ', 1)) <> ''
  and o.comment not in ('import', 'bank', 'Opening balance (bank)', 'Transfer fees')
  and o.comment not like '%counterpart account deleted';
