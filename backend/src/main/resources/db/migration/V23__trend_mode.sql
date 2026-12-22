-- Trend line of the charts: how much it is smoothed (see TrendMode). The workspace sets the default,
-- an account (value chart) or an asset (price chart) can have its own; null = as the workspace.
alter table workspace add column trend_mode text not null default 'LONG'
    check (trend_mode in ('OFF', 'SHORT', 'MEDIUM', 'LONG', 'LINEAR'));
alter table account add column trend_mode text
    check (trend_mode in ('OFF', 'SHORT', 'MEDIUM', 'LONG', 'LINEAR'));
alter table asset add column trend_mode text
    check (trend_mode in ('OFF', 'SHORT', 'MEDIUM', 'LONG', 'LINEAR'));
