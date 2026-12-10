You are a senior Kotlin / Spring Boot and React developer. Build the web application described below: **OpenFinance360**, a self-hosted personal finance tracker in the spirit of Finary.

The features come from an existing Excel workbook (`Suivi patrimoine.xlsx`) and its Python scripts, which this application replaces. The workbook only defines *what* the app must do. Do not import or reproduce its data for now.

---

# 1. Scope

## Version 1 (this prompt)
- Investments and savings only: life insurance, PEA, brokerage account (CTO), savings accounts (livrets), employee and retirement savings, term deposits, cash.
- Multi-workspace, multi-user, OAuth login, permissions.
- Accounts, assets, operations, prices, rates, daily history, dashboards.
- Weekly summary e-mail.
- On-premise deployment with Docker Compose.

## Later versions (do NOT build now, but keep the data model open to them)
| Version | Feature |
| --- | --- |
| v2 | Investment plan (DCA): scheduled deposits and target allocation |
| v2 | Cloud deployment (GCP Cloud Run first, then Scaleway, Azure, AWS) |
| v2 | Full multi-currency with exchange rates |
| v2+ | Complex import formats if too costly in v1 (see Import) |
| v2 / v3 | Full net worth: real estate, vehicles, loans (outstanding capital, schedule), gross vs net worth |
| v3 | Configurable content of the summary e-mail |
| v3 / v4 | Budget, taxes, salary, projections |
| Later | Direct bank connections |

---

# 2. Technology

Pin every version. Use the current stable releases that are compatible with each other, and record them in a single place (Gradle version catalog, `package.json`, `.env`). Baseline at the time of writing:

| Layer | Choice |
| --- | --- |
| Backend | Kotlin 2.x (version managed by the Spring Boot BOM), Spring Boot 4.1.x, JDK 25 LTS, Gradle Kotlin DSL |
| Database | PostgreSQL 18, schema migrations with Flyway |
| Frontend | React 19, TypeScript, Vite, Node 24 LTS |
| Auth | OAuth 2.0 / OpenID Connect |
| Packaging | 3 Docker images: `frontend` (static build served by nginx), `backend`, `database` |
| CI | GitHub Actions: build, test, publish images to GitHub Container Registry |

No separate Python container: scheduled jobs (price refresh, daily history, e-mail) run inside the backend with Spring `@Scheduled` and must be idempotent (safe to re-run, safe if the server was down).

## Deployment
- **v1: on-premise only.** Provide `docker-compose.yml`, a `.env.example`, a short install guide, and a backup/restore script for PostgreSQL (`pg_dump`).
- PostgreSQL runs as a container so on-premise and cloud stay identical. Keep the backend free of cloud-specific code so a managed database (Cloud SQL…) can be plugged in later through configuration only.
- v2: one install script per cloud, starting with GCP Cloud Run.

---

# 3. Cross-cutting rules

## Workspaces (multi-tenant)
- Every business record belongs to exactly one **workspace** (`workspace_id` on every table except global ones). A workspace is a fully isolated household or person: two workspaces never see each other's data.
- Each workspace has at least one **workspace admin** who manages everything inside it (users, accounts, lists, parameters).
- A **server admin** (configured at install time) creates workspaces and manages server-level parameters only.
- Enforce isolation in the backend on every query (repository filter or PostgreSQL row-level security), and cover it with tests.

## Users, holders and permissions
- **User** = a person who can log in. Created on first OAuth login (if invited or if self-registration is enabled) or added by the workspace admin. Fields: `user_id`, `email`, `name`, `locale`, `role`, `active`.
- **Role** in a workspace: `ADMIN`, `USER`, `READER`.
- **Holder (owner)** = the person who legally owns an account (e.g. Alex, Camille, Joint). A holder is not necessarily a user. When creating an account, the default owner is the current user, but it can be changed from a list of the workspace's users and holders.
- **Only a workspace ADMIN can create or delete accounts.** The owner of an account can then edit it.
- **Account permissions**: per account, a list of `user_id` + access level (`READ`, `WRITE`). Rules:
  - ADMIN: everything in the workspace.
  - USER: sees and edits accounts where they are owner or have `WRITE`; sees accounts where they have `READ`.
  - READER: read-only, only on accounts granted to them.
- Dashboards and totals only include accounts the user can see.
- The backend exposes the effective permissions so the frontend can hide or disable actions.

## Authentication
- Support Google, Microsoft, Facebook, LinkedIn and generic OpenID Connect. Each provider is enabled or disabled in server parameters (client id/secret from environment variables). Only enabled providers appear on the login page.
- The frontend is a single-page application: it cannot be "the only allowed client" by itself. Secure the API this way:
  - Authorization Code flow with PKCE; the backend issues or validates a signed JWT access token (short lifetime) with a refresh token in an `HttpOnly`, `Secure`, `SameSite=Strict` cookie.
  - Every API call requires a valid token; CORS restricted to the frontend origin; CSRF protection on cookie-based endpoints; rate limiting on auth endpoints.
  - A `debug` profile (disabled by default, never in production) may open Swagger UI / OpenAPI to authenticated admins.

## Internationalisation
- UI languages: English (default), French, Spanish, German. Default language = browser language, falling back to English; the user can override it in their profile.
- Make it generic: adding a language must only require adding translation files and list translations, no code change.
- **List values are translated too** (account types, asset classes, operation types…): store a stable `code` plus one label per locale.
- Format numbers, dates and currencies with the user's locale.

## Currencies
- A workspace has a default currency, used as the default for new accounts and assets; each account can use another one.
- v1 manages a small editable list of currencies (EUR €, GBP £, USD $) with a screen to manage them. All amounts store their currency code.
- v1 does not convert between currencies; totals are only computed for same-currency data and the UI says so. Design the model so that exchange rates (a `fx_rate` table by date) can be added in v2 without migration pain.

## Data model conventions
- Table and column names: lower case, words separated by `_` (snake_case).
- Primary key: `<table_name>_id` (e.g. `account_id`, `asset_id`).
- Types and other enumerations live in list tables (`list_type`, `list_value`, `list_value_label` for translations) referenced by id. Seed them with the values in this document.
- Every table has `created_at`, `created_by`, `updated_at`, `updated_by`.
- Monetary amounts: `numeric(19,4)`; quantities: `numeric(24,8)`; rates: `numeric(9,6)`.

## Parameters
- **Server level** (server admin): enabled OAuth providers, self-registration on/off, default SMTP (optional), price connector settings and schedule, list of available languages.
- **Workspace level** (workspace admin): default currency, default locale, SMTP settings (override the server default), e-mail summary settings, enabled price connectors, timezone.

## Quality
- Unit tests for every calculation (values, interest, gains, performance, transfers) and every permission rule.
- Integration tests on the API with Testcontainers PostgreSQL.
- Regression tests: a fixed reference dataset (accounts, operations, prices, rates) with expected values, gains and performance at given dates, run in CI.
- Frontend: component tests and at least one end-to-end test (login stub, create account, add operation, see dashboard).

---

# 4. Domain

## 4.1 Account types (list, translated)
Life Insurance · PEA · Brokerage Account (CTO) · Savings Account (livret) · Cash · Retirement Savings Plan (PER) · Employee Savings Plan (PEE / PERCO) · Term Deposit · Real Estate (v2+) · Other.

PEA and CTO are separate types.

## 4.2 Asset classes (list, translated)
| Code | Label (EN) | Unit-linked (UC) |
| --- | --- | --- |
| EURO_FUND | Euro Fund | No |
| SAVINGS | Regulated savings (livret) | No |
| CASH | Cash | No |
| ETF_EQUITY | Equity ETF | Yes |
| ETF_MONEY_MARKET | Money-market ETF | Yes |
| FUND | Fund / UCITS | Yes |
| STOCK | Stock | Yes |
| BOND | Bond | Yes |
| SCPI | Real estate fund (SCPI) | Yes |
| REAL_ESTATE | Real estate | No |
| CRYPTO | Cryptocurrency | Yes |
| EMPLOYEE_SAVINGS | Employee savings | Yes |
| TERM_DEPOSIT | Term deposit | No |
| PRECIOUS_METALS | Precious metals | Yes |
| LOAN | Loan | No |
| OTHER | Other | No |

"Unit-linked" is a boolean attribute of the class, not part of its name. The list stays editable by the workspace admin.

## 4.3 Assets
An asset is a security or support, defined once per workspace and reused by every account that holds it (no duplicated info).

| Field | Meaning |
| --- | --- |
| `asset_id` | Internal id |
| `name` | Full name, e.g. "Amundi MSCI World UCITS ETF Acc" |
| `code` | Short display label, e.g. "MSCI World" |
| `isin` | ISIN when it exists (optional for euro funds, savings, SCPI) |
| `price_key` | Key used by the price connector to fetch the price (e.g. Yahoo symbol `MWRD.PA`, `SUSW.AS`, `CSH2.PA`); for manual prices, a free key such as `SCPI-EFIMMO` |
| `asset_class_id` | See 4.2 |
| `valuation_mode` | `MARKET_PRICE` (value = quantity × price) or `BALANCE` (value = statement balance + later flows + accrued interest) |
| `price_source` | Connector used (`YAHOO`, `MANUAL`, …); `MANUAL` means prices are entered by hand |
| `currency` | Quotation currency |
| `family` | Free grouping for dashboards, e.g. "ETF MSCI World" grouping several World ETFs; list defined later when data is loaded |
| `tags` | Free tags |
| categories | One value per category dimension (workspace list `TAG_DIMENSION`, values in list `TAG`), e.g. Purpose = Emergency fund / Investment, Risk level = Defensive / Aggressive. A position can override its asset's value per dimension. Dashboards show the allocation per category and can filter on category values |
| `url` | Optional link to the asset's page |
| `interest_method` | For `BALANCE` assets only, see 4.6 |
| `last_price`, `last_price_date` | Read-only, derived from the price history |

### Price history (`asset_price`)
- One row per asset and date: `price`, `price_date`, `source` (connector name or `MANUAL`), `comment` (e.g. "withdrawal value; subscription price 172 €").
- Screen with filters (asset, ISIN, key, source, date range), manual add/edit/delete.
- For SCPI the stored price is the **withdrawal value** (valeur de retrait); keep the subscription price in the comment or a second field.

### Price connectors
- A connector interface (`PriceConnector`: `fetchLatest(keys)`, `fetchHistory(key, from, to)`) so other sites can be added later as plug-ins. v1 ships only the **Yahoo Finance** connector (daily close, quoted in the asset currency).
- Daily job: fetch latest prices for every asset with an automatic source; on failure, keep the last known price, log it and show a warning in the UI.
- Backfill: recompute missing or old prices for an asset over a date range (button in the asset screen and an admin endpoint).
- Yahoo has no official API: isolate it, throttle calls, and never let a failure block the app.

## 4.4 Accounts
| Field | Meaning |
| --- | --- |
| `account_id` | Internal id |
| `name` | e.g. "Alpha Vie (Alex)" |
| `holder_id` | Owner (see Users, holders and permissions) |
| `institution` | Bank or insurer, e.g. "Banque Alpha / Assureur Beta" |
| `account_type_id` | See 4.1 |
| `currency` | Default: workspace currency |
| `opening_date` | Date of first deposit |
| `permissions` | Users and access level |
| `connection_info` | Reserved for a future bank connection (not used in v1) |
| `closed` | Closed accounts stay visible in history |

Calculated per account: value, net deposits, gain/loss, performance, allocation %.

## 4.5 Positions (account assets)
A position is one asset held in one account (the workbook calls it a "line": `Account › Asset`).

| Field | Meaning |
| --- | --- |
| `position_id` | Internal id |
| `account_id`, `asset_id` | Links |
| `display_name` | Computed: "Account name › Asset code" |
| `rate_cycle` | For `BALANCE` assets with interest, see 4.6 |
| `closed` | Position fully sold (quantity ≈ 0); hide by default, keep history |

Calculated (never stored as user input): quantity (sum of operation quantities), price, value, net deposits, accrued interest, unrealised gain, realised gain, performance, allocation %.

Positions with a residual quantity under a configurable threshold (e.g. 0.001 unit) after a full sale are treated as closed.

## 4.6 Interest rates and interest calculation
- **Rate history** per position (`position_rate`): `annual_rate`, `effective_date`, optional `end_date`, `comment` (e.g. "5 % bonus until 31/03"). CRUD screen. A rate change applies from its effective date.
- **Interest method** is configured on the asset and can be overridden on the position:
  - `DAILY`: simple interest per calendar day, `rate / 365`, from each operation's **value date**. Typical for euro funds.
  - `FORTNIGHT`: regulated savings rule (livret A, LDDS…): interest runs by fortnight (1st–15th, 16th–end of month); a deposit earns from the next fortnight start, a withdrawal stops earning from the start of the current fortnight.
  - `NONE`: no interest (market-price assets).
- **Capitalisation**: interest accrued during the year is credited on the anniversary or on 31 December (parameter on the asset). Until then it is shown as "estimated interest". When the real interest is credited (Interest operation), it replaces the estimate for that period.
- Show estimated interest gross and net of French social charges and tax. The rate is set per asset (e.g. 0 % for Livret A, LDDS and LEP); an asset without its own rate uses the workspace parameter (default 17.2 %).

## 4.7 Operations
Every movement is an **operation**. Statements and valuations are operations too (no separate table).

| Field | Meaning |
| --- | --- |
| `operation_id` | Internal id |
| `position_id` | Position affected |
| `operation_date` | Trade date |
| `value_date` | Value date for interest (defaults to `operation_date`) |
| `operation_type_id` | See below |
| `amount` | **Signed**: + money into the position, − money out |
| `quantity` | **Signed** units: + bought, − sold (market-price assets) |
| `unit_price` | Optional, computed as amount / quantity when both are known |
| `fees` | Optional fees included in the operation |
| `transfer_id` | Links the two (or more) operations of one transfer (see below) |
| `comment` | Free text |
| `source` | `MANUAL`, `IMPORT` (+ file name), `SYSTEM` |

### Operation types (list, translated) and their effect
| Type | Sign | Counts as deposit? | Notes |
| --- | --- | --- | --- |
| Deposit | + | Yes | New money from outside the workspace |
| Withdrawal | − | Yes (negative) | Money leaving to outside the workspace |
| Transfer | + / − | No (internal) | Between two positions of the same account (arbitrage) or two accounts of the workspace; always two linked operations sharing a `transfer_id` |
| Buy | + | No | Cash position → security inside one account (linked to the cash position like a transfer) |
| Sell | − | No | Security → cash position |
| Interest | + | No | Interest actually credited |
| Dividend / Distribution | + | No | Income (SCPI rent, dividends, coupons) |
| Fee | − | No | Management, entry, arbitrage fees |
| Tax | − | No | Social charges, withholding tax |
| Capital gain / loss | + / − | No | Realised result posted by the institution |
| Valuation (statement) | n/a | No | Sets the balance of a `BALANCE` position at a date; later value = this balance + later flows + accrued interest |
| Manual adjustment | + / − | No | Correction, always with a comment |

### Entering amounts
- Store signed amounts. In the form, show an **amount always positive plus an In / Out toggle**, pre-set from the operation type (Deposit → In, Fee → Out…). The user can flip it for unusual cases (fee refund).
- For market-price assets, entering two of amount / quantity / unit price computes the third.

### Transfers between own positions and accounts
- Arbitrage inside a contract, or a move from a savings account to a life insurance: one **Transfer** action in the UI that creates two linked operations (out on the source, in on the destination) with the same `transfer_id`, optional fees.
- Transfers are neutral on workspace-level net deposits; on each position they count as money in/out so that each position keeps a correct gain.
- Deleting or editing one side updates the other.

### Income paid into another position (e.g. SCPI rent credited to the euro fund)
Proposed handling, every quarter in practice:
- One action **"Income paid to another position"** that records, in one step:
  1. a **Dividend** operation on the source position (the SCPI): this income counts in the SCPI's gain and performance;
  2. an automatic **Transfer** of the same amount from the SCPI to the destination position (the euro fund), linked by `transfer_id`.
- Result: the SCPI shows its real return (price change + rent), the euro fund receives money without counting it as interest or as a new external deposit.
- Each position can define a default destination for its income, so the action is pre-filled.
- Recurring operation templates (e.g. quarterly rent) can pre-fill the date and amount; the user confirms each occurrence.

## 4.8 Deposits, gains and performance (definitions)
- **Net deposits** (of a position, account or workspace) = Deposits − Withdrawals. Transfers count at position and account level, but cancel out at workspace level when both sides are in scope. Buys and sells do not change net deposits.
- **Value** = quantity × price (market price) or balance (see Valuation) + accrued interest.
- **Unrealised gain** = value − cost basis of the units still held. **Realised gain** is recorded on sells and transfers out using the weighted average cost method.
- **Total gain** = value − net deposits (= realised + unrealised + income − fees − taxes).
- **Withdrawals**: the full amount reduces net deposits (standard practice, as in Finary or brokers). For information, also compute the capital share and the gain share of a withdrawal **pro rata to the gain at that date** (French life-insurance tax rule): share of gain = withdrawal × total gain / value.
- **Gain over a period** = sum of the daily gains in that period, where daily gain = value(d) − value(d−1) − net flows(d). Store the daily gain in the history so any period can be summed quickly.
- **Performance**: time-weighted return (TWR), chaining daily returns, so large deposits do not distort it. Also show the simple return (total gain / net deposits) and the money-weighted return (XIRR) on account and position details.

## 4.9 Daily history
- Table `daily_position_value`: one row per position per day with `value`, `quantity`, `price`, `net_deposits`, `cumulative_net_deposits`, `accrued_interest`, `daily_gain`, `cumulative_gain`, `daily_return`, flag `estimated`.
- Computed every day after the price job; days without a price (weekends, holidays) reuse the last known price.
- When an operation, a price or a rate is added, changed or deleted, recompute from its date (or value date, whichever is earlier) to today, in the background.
- Missed days (server off) are filled in on the next run.
- Aggregates per account, holder, class, family and workspace are computed on the fly or cached; they respect permissions.

## 4.10 Import / export
- Import operations from files: CSV with a column-mapping screen (saved per institution), OFX/QFX, QIF (Money, Quicken). Show a preview with duplicates detected before saving. Formats too costly for v1 move to v2.
- Export accounts, positions and operations to CSV and JSON; full workspace export for backup.

## 4.11 Weekly summary e-mail
- Default: one e-mail per week (day configurable, default Friday) to chosen users of the workspace, with: total value, net deposits, total gain and %, gain over 1 day / 1 week / 1 month / YTD, per account value and gain, estimated interest gross and net of social charges, failed price updates.
- Settings per workspace: enabled, frequency (weekly, monthly), day, recipients, SMTP server (falls back to the server default). Passwords are stored encrypted, never returned by the API. "Send now" button for testing.
- If the server was down on the scheduled day, send on the next run.

---

# 5. Backend API

REST, JSON, OpenAPI documented, versioned under `/api/v1`. Provide:
- CRUD for every list, workspace, user, holder, account, permission, asset, price, rate, operation, recurring template, parameter.
- Transfer and "income paid to another position" actions as single endpoints (atomic).
- Dashboard endpoints: totals, time series, breakdowns, gains by period, with filters (period, accounts, positions, holders, classes, families).
- Current user endpoint: profile, role, workspaces, effective permissions.
- Import (upload, preview, confirm), export.
- Admin endpoints: run price job, backfill prices, recompute history from a date, send e-mail now.

---

# 6. Frontend

## 6.1 Design direction
- A modern, premium personal-finance look in the spirit of **Finary**, Trade Republic, Revolut or Linear: calm, data-first, generous spacing, large clear numbers, few colours.
- It must **not look AI-generated**. Avoid: purple/indigo gradients, glassmorphism, emoji icons, glowing cards, rounded-everything with heavy shadows, generic hero banners, "✨" style copy, identical card grids.
- Prefer: one neutral base (off-white or near-black), one accent colour, green/red only for gains and losses, a tabular-figure typeface for numbers, thin dividers instead of boxes, subtle charts without 3D or heavy gridlines.
- Light and dark themes. Responsive: desktop first, usable on a phone.
- Accessible: WCAG AA contrast, keyboard navigation, gains/losses not shown by colour alone (sign and arrow too).
- The visual design is validated on a clickable mock-up before implementation.
- Brand: use the logo, colours and typefaces in `docs/brand/` (candlestick logo, navy `#0B2545`, cobalt accent `#1D5FD8`, sky `#5AA9F0`, Inter for the UI, Space Grotesk for the wordmark).

## 6.2 Layout
- Left sidebar: workspace switcher, Dashboard, Accounts, Assets, Operations, Lists, Parameters, user menu (language, theme, logout). Collapsible.
- Top bar: global period selector and privacy toggle (hide amounts).

## 6.3 Screens
- **Login**: buttons for enabled OAuth providers only.
- **Accounts**: list grouped by type with value, gain and performance; add (ADMIN), edit (owner/WRITE), delete with confirmation, one at a time.
  - **Account detail**: header (value, net deposits, gain, performance), value chart, positions table, operations, permissions tab.
  - **Position detail**: asset info and link, calculated figures, rate history (BALANCE), operations list with add/edit/delete, Transfer and Income-to-another-position actions.
  - Adding a position: pick an existing asset or create one in place.
- **Assets**: list, detail with price chart and price history, manual price entry, backfill.
- **Operations**: all operations with filters (account, position, type, date range), import and export.
- **Global dashboard** (default):
  - Period selector: 1D, 1W, 1M, 3M, 6M, YTD (default), 1Y, 3Y, 5Y, 10Y, All, or a custom start date. It drives every widget.
  - Multi-select filter on accounts and positions.
  - Key figures: total value, net deposits, gain over the period (€ and %), total gain.
  - Gains table: 1D, 1W, 1M, 3M, 6M, YTD, 1Y, 3Y, 5Y, 10Y, All.
  - Line chart: value, net deposits and cumulative gain over the period.
  - Stacked area chart: gain by asset class over the period.
  - Horizontal bars: value and net deposits per position (current situation, not filtered by period, filtered by selection).
  - Horizontal bars: total gain per position (current situation).
  - Allocation donut or bar by class and by account.
- **Detailed dashboard**:
  - Same period selector; multi-select on assets or families (e.g. Amundi MSCI World, STOXX 600, iShares MSCI World).
  - Stacked area chart of value by family.
  - Table per asset, grouping the same asset held in several accounts: value, weight, net deposits, gain/loss for each period (1D, 1W, 1M, 3M, 6M, YTD, 1Y, 3Y, 5Y, 10Y, All), total gain, performance.
- **Custom dashboards**: users can create, rename and arrange dashboards from the available widgets and filters.
- **Lists**: one screen per list (account types, asset classes, operation types, currencies, families, tags) with translations.
- **Users and holders** (ADMIN): list, invite or add user, edit role, deactivate; holders list.
- **Parameters**: workspace parameters; server parameters for the server admin.

---

# 7. Deliverables and order of work
1. Repository structure (`backend/`, `frontend/`, `deploy/`), Docker Compose, CI.
2. Database schema with Flyway and seed lists (translated).
3. Auth, workspaces, users, holders, permissions.
4. Lists, assets, prices and Yahoo connector.
5. Accounts, positions, operations, transfers, rates.
6. Calculation engine (value, interest, gains, TWR) and daily history, with the regression dataset.
7. Dashboards API and UI.
8. Import / export, weekly e-mail.
9. Install guide and backup script.
