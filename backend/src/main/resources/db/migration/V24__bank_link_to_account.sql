-- A bank account is linked to an account of the app (external_account.account_id), no longer to a position.
-- position_id becomes the balance position its transactions are recorded on; null = only the balance is followed
-- (life insurance, PEA and other accounts with several positions, unless one is chosen).
update external_account e set account_id = p.account_id
from position p, bank_connection c
where p.position_id = e.position_id and c.bank_connection_id = e.bank_connection_id and c.connector <> 'FILE';

-- Bank lines carry an amount but no quantity: they mean nothing on a position valued at a market price.
update external_account e set position_id = null, reconcile_pending = false
from position p, asset a, bank_connection c
where p.position_id = e.position_id and a.asset_id = p.asset_id and a.valuation_mode = 'MARKET_PRICE'
  and c.bank_connection_id = e.bank_connection_id and c.connector <> 'FILE';

create index ix_external_account_account on external_account (account_id) where account_id is not null;
