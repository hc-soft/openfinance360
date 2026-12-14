-- Projections move from 3 to 4 scenarios, read as percentiles of the long-run annualised return:
-- pessimistic = P10 (new), prudent = P25, central = P50 (median), optimistic = P75.
-- The values already entered keep their meaning and their place (prudent stays prudent, and so on);
-- the new pessimistic value starts empty: it then follows the type, then the class default, and never
-- goes above the prudent value in use.
alter table asset_projection
    add column growth_pessimistic numeric(9,6),
    add column yield_pessimistic  numeric(9,6);

alter table asset_type
    add column growth_pessimistic numeric(9,6),
    add column yield_pessimistic  numeric(9,6);
