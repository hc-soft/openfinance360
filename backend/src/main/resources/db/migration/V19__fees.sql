-- Yearly management fee of an envelope (life insurance, PER) on its units of account, as a fraction
-- (0.0075 = 0.75 %). The euro fund's rate is already net of it. Null = none. Used by the projections.
alter table account add column management_fee_rate numeric(9,6)
    check (management_fee_rate is null or (management_fee_rate >= 0 and management_fee_rate <= 0.2));

-- Yearly ongoing charges of a fund or ETF (TER), as a fraction (0.002 = 0.20 %). Past prices already
-- include them; the projections deduct them from the expected return. Null = none.
alter table asset add column ongoing_charges_rate numeric(9,6)
    check (ongoing_charges_rate is null or (ongoing_charges_rate >= 0 and ongoing_charges_rate <= 0.2));
