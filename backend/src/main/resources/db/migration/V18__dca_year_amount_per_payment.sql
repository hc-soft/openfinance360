-- DCA per year: the amount is now what is paid in at each payment (per month, quarter, half-year or year,
-- following the frequency) instead of a total for the year. Existing totals are converted, so projections do not change.
alter table projection_dca_year rename column yearly_amount to amount;
update projection_dca_year set amount = round(amount * case frequency
    when 'MONTHLY' then 1 when 'QUARTERLY' then 3 when 'SEMIANNUAL' then 6 else 12 end / 12.0, 2);
