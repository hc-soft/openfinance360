-- Enable Banking application per workspace (set in the app by a workspace administrator).
-- The server-wide ENABLE_BANKING_APP_ID / key file stay the fallback when a workspace has none.
create table bank_sync_settings (
    workspace_id          bigint primary key references workspace (workspace_id) on delete cascade,
    enable_banking_app_id varchar(100),
    -- PKCS#8 PEM private key, encrypted with ENCRYPTION_KEY (common.Crypto); never sent back to the browser.
    enable_banking_key_enc text,
    country               varchar(2),
    created_at            timestamptz not null default now(),
    created_by            varchar(320) not null default 'system',
    updated_at            timestamptz not null default now(),
    updated_by            varchar(320) not null default 'system'
);
