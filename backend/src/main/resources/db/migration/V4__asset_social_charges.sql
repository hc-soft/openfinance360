-- Social charges rate per asset (support), as a fraction (0.172 = 17.2 %).
-- Null = the workspace rate. Livret A, LDDS and LEP are exempt: set 0.
alter table asset add column social_charges_rate numeric(9,6)
    check (social_charges_rate is null or (social_charges_rate >= 0 and social_charges_rate <= 1));
