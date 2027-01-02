<p align="center">
  <img src="docs/brand/logo-mark.svg" alt="OpenFinance360 logo" width="96">
</p>

<h1 align="center">OpenFinance360</h1>

<p align="center">
  Self-hosted, open-source personal finance tracker in the spirit of Finary.<br>
  Kotlin / Spring Boot backend · React frontend · PostgreSQL · Docker
</p>

---

> **Status: version 0.3.0.** The first release, 0.0.1, covered the whole "Version 1" scope of the [specification](INITIAL-PROMPT.md)
> (investments and savings, on-premise with Docker Compose). Version 0.3.0 adds bank synchronisation,
> current accounts and budget categories, real estate and loans, net worth and detailed projections (see [below](#new-in-030)).
> Every change: [CHANGELOG.md](CHANGELOG.md).

## Demo

A 10-minute tour of version 0.3.0 with fictitious data, in 7 chapters: dashboard and net worth, custom dashboards, a PEA with a buy, prices and DCA, a current account with its budget, real estate and loans, projections, detailed view and settings.

<p align="center">
  <a href="https://youtu.be/NI2yhCQ3sVk"><img src="docs/demo/demo-poster-0.3.0-fr.png" alt="OpenFinance360 0.3.0 demo video, in French (10 min), on YouTube" width="800"></a>
</p>

| Language | Video |
| --- | --- |
| French | Version 0.3.0, 10 min: [YouTube](https://youtu.be/NI2yhCQ3sVk) or [MP4](docs/demo/openfinance360-demo-0.3.0-fr.mp4) |
| English | First version, 5 min: [YouTube](https://youtu.be/Xm6M1ugZ3SA) or [MP4](docs/demo/openfinance360-demo-en.mp4). The 0.3.0 tour in English is coming. |

The data and the recording are scripted: see [scripts/demo/](scripts/demo/README.md).

## Goal

This project was made to **learn Kotlin / Spring Boot (backend) and React (frontend) by building a real application with [Claude Code](https://claude.com/claude-code)**: specification, design, code, tests and deployment are done together with Claude. The way it was specified and designed is told in [docs/JOURNEY.md](docs/JOURNEY.md), and how each version is built [below](#how-it-is-built-with-claude).

The application itself replaces a personal Excel workbook and a few Python scripts used to follow investments: accounts, operations, daily prices, interest on savings accounts, gains by period and a weekly summary e-mail. The target is a clean web application that several households can share on one server, each in its own isolated workspace.

## Documentation

| Document | Content |
| --- | --- |
| [INITIAL-PROMPT.md](INITIAL-PROMPT.md) | Full v1 functional and technical specification (source of truth) |
| [CHANGELOG.md](CHANGELOG.md) | Changes per release, and those not released yet |
| [docs/brand/](docs/brand/) | Logo, colours, typefaces |
| [docs/design/](docs/design/) | Approved v1 UI mock-up and design rules |
| [docs/JOURNEY.md](docs/JOURNEY.md) | Project journal: how the project was framed, step by step (in French) |
| [deploy/INSTALL.md](deploy/INSTALL.md) | Installation with Docker Compose, OAuth setup per provider, HTTPS, backups |
| [PRIVACY.md](PRIVACY.md), [TERMS.md](TERMS.md) | Privacy policy and terms of use |
| [docs/DEBUG-WINDOWS.md](docs/DEBUG-WINDOWS.md) | Running, debugging and testing on a Windows development PC |
| [docs/demo/](docs/demo/) | Demo videos and their posters: [0.3.0 in French](https://youtu.be/NI2yhCQ3sVk) (10 min), [first version in English](https://youtu.be/Xm6M1ugZ3SA) (5 min); seed and recording scripts in [scripts/demo/](scripts/demo/README.md) |

## Features

### Version 1 scope (release 0.0.1)

**Scope: investments and savings only.** Life insurance, PEA, brokerage account (CTO), savings accounts (livrets), retirement and employee savings plans, term deposits, cash.

**Workspaces, users and permissions**
- Multi-tenant **workspaces**: each household or person is fully isolated, with its own admin, users, lists and parameters (including SMTP).
- A **server admin** (`SERVER_ADMIN_EMAILS`) creates workspaces, and gets a default one at sign-in when they have none; a **workspace admin** manages everything inside one.
- Roles per workspace: `ADMIN`, `USER`, `READER`.
- **Holder (owner) is distinct from user**: an account belongs to a holder (a person, or "Joint") who does not need to log in. Default owner is the current user, changeable from a list.
- Only an admin creates or deletes accounts; the owner can then edit them. Per-account `READ` / `WRITE` grants; dashboards only add up what the user can see.
- Login with **OAuth 2.0 / OpenID Connect**: Google, Microsoft, Facebook, LinkedIn, generic OIDC, each enabled in parameters. Authorization Code + PKCE, short-lived JWT, refresh token in an `HttpOnly` cookie.

**Accounts, assets and operations**
- **Assets** defined once per workspace (name, short code, ISIN, price key, class, family, tags) and reused by every account that holds them. A **position** is one asset in one account.
- Two valuation modes: **market price** (quantity × price) or **balance** (last statement + later flows + accrued interest).
- **Everything is an operation**, statements included. Amounts and quantities are **signed** in the database; the form shows a positive amount with an **In / Out toggle** pre-set by the operation type.
- Operation date and **value date** (used for interest).
- **Transfers** between two positions or two accounts create two operations linked by a `transfer_id`: neutral on workspace net deposits, correct gain on each side.
- **Income paid to another position** (e.g. SCPI rent credited to a euro fund): one action records a dividend on the source, then a linked transfer to the destination. Default destination and recurring templates pre-fill it.

**Prices and interest**
- Price history per asset, manual entry, and a pluggable **price connector** interface. v1 ships a **Yahoo Finance** connector, with a daily job and backfill.
- **Interest method configurable per asset** (overridable per position): `DAILY` (rate / 365 from the value date, euro funds), `FORTNIGHT` (French regulated savings rule), `NONE`.
- Rate history per position, estimated interest gross and net of social charges until the real interest is credited.

**Calculations and dashboards**
- Value, net deposits, realised and unrealised gain (weighted average cost), total gain.
- Withdrawals reduce net deposits; the capital share and gain share of each withdrawal are also computed (pro rata, life-insurance rule).
- **Daily history** per position, recomputed from the date of any change. **Gain over a period = sum of stored daily gains.**
- **Time-weighted return (TWR)** so that large deposits don't distort performance; gain ÷ average balance beside every gain, and XIRR on details.
- Global dashboard with period selector (1D … YTD … All, or custom), key figures, gains table by period, value vs net deposits chart, gain by class, allocation, value and gain per position.
- Detailed dashboard by asset or family, and custom dashboards chosen from a dropdown on the dashboard.

**Other**
- **Multilingual**: English (default), French, Spanish, German, picked from the browser and overridable. Generic: a new language is only translation files. List values (account types, classes, operation types) are translated too.
- Currencies: workspace default plus an editable list (EUR, GBP, USD). No conversion in v1, model ready for exchange rates.
- Import operations from CSV (with saved column mapping), OFX/QFX, QIF, with preview and duplicate detection; export to CSV / JSON.
- **Weekly summary e-mail** (day and frequency configurable, SMTP per workspace, "send now").
- Light and dark themes, responsive, WCAG AA, gains and losses shown with sign and arrow, not colour alone.

### Since 0.3.0 (not released yet)

- **Contract fees spread over holdings**: a fee or tax of a life insurance or pension contract recorded once for several holdings, in proportion to their values or as a quarter of the yearly rate, with the units removed from each unit of account.
- **Reports**: a menu for reports, starting with the wealth report: every account, card, property and loan compared between two dates, with interest and dividends apart from capital gains, returns, and printing, PDF, Excel/Sheets and CSV export.
- **Deferred debit cards**: one account per card, attached to the current account that pays it once a month, with its statements, the debit recorded or matched with the bank's line in one click, and the current account's forecast balance net of what the cards will take.
- **Synchronisation from Microsoft Money**: a button reads the Money file (`.mny`, password stored encrypted) sent from the browser (deleted once read, or kept encrypted) or placed in a folder of the server, and adds only the new operations, with their categories and splits. The first time, the app shows what it will add; operations already there are recognised, even redated by hand. Setup: [deploy/INSTALL.md](deploy/INSTALL.md), section 9.3.

### New in 0.3.0

**Bank synchronisation**
- **Bank connections through [Woob](https://woob.tech)** (new `woob` container): online-banking logins stored encrypted, SMS or app validation asked in the page, each bank account linked to an account of the app or created from it (balance only, or transactions on a chosen position, when the account has several), transactions fetched every morning or on demand. Setup: [deploy/INSTALL.md](deploy/INSTALL.md), section 9.
- **Duplicate detection line by line** (institution transaction id and fingerprint), matching with operations typed by hand, an **opening balance** from the bank, and the bank account's identity (masked IBAN, holders) on the account.

**Current accounts and budget**
- **Bank details (RIB)** of an account in one click, to copy: the IBAN the bank gives, or the IBAN and BIC typed by hand.
- Current accounts show the **balance**, a **forecast balance** and a **running balance** in the operations list.
- Operations have a **payee** apart from the comment, each in its own column, filled by file imports and bank synchronisation.
- **Operation categories with splits**, as in Microsoft Money: Income / Expense > Category > Subcategory, expense families, QIF and Money `CAT.csv` category import.
- **Operation entry by keyboard**: calculations in the amount fields (`45.90+12*2`), categories found by typing their first letters, `N` for a new operation, Enter to save and Ctrl+Enter to save and enter the next one.
- On an account page, the account name, its balance and a **New operation** button stay in view while scrolling.
- An account with **a single position** (current account, Livret A…) shows its operations, rates and DCA plan directly on the account page.
- Operations lists show each **operation type as a coloured icon** (name in the tooltip), and the position column only when there are several.

**Prices**
- The asset list shows each asset's **price change over the display period**, chosen as on the dashboard.
- An asset's **price history follows the display period** chosen on the dashboard (1D to All, or since a date), with the change over the period.
- A **trend line** can be drawn over an asset's prices and over the dashboard and account value charts, to see the evolution without the day-to-day moves: long term by default, or short term, medium term, a straight line or none, set in Parameters and, if needed, per account and per asset.
- **Zoom by selection**: drag the mouse across a chart (dashboard, account, price history, detailed view, projections) to zoom on the dates selected; the button showing the dates, or a double click, goes back to the whole period.

**Net worth**
- **Real estate and loans** page: properties (main residence, second home, rental with rent, charges and yields), loans with their amortisation schedule, insurance and early repayments.
- **Custom dashboards on the Dashboard page**: a dropdown switches between the default dashboard and your own; *Manage* adds, edits and deletes them.
- **Hide any block or row of the dashboard**, from the crossed-out eye beside it or from the *Display* button, which also shows them again.
- **Dashboard in net worth, gross wealth or financial wealth**: properties added, capital still due on loans deducted.

**Projections**
- Wealth projections from today's wealth, **gross, net and excluding real estate**, with **4 scenarios read as percentiles** (P10, P25, P50, P75) and a horizon of 1 to 50 years.
- **Predefined asset types** (Livret A, LDDS, LEP, fonds euros, ETF, SCPI, gold, bitcoin…) with the official rates of regulated savings.
- **DCA per year** per support, **one-off income and expenses**, DCA simulation with the amount per payment.
- **Fees**: management fee on units of account of a contract and ongoing charges (TER) of a fund or ETF, taken from the projected value.

**Interface**
- **Total gain in amount and in %** of the average balance, so it stays meaningful after withdrawals: dashboard, detailed view, accounts and positions.
- **Save and Cancel in the header of every form dialog**, next to the close button, so they stay visible in long forms.
- **Asset types and operation categories are tabs of Lists**, with the other reference lists.
- **Icons on every button**; in lists, the row actions (edit, delete…) are icons with a tooltip.

### How it is built with Claude

The project is also an experiment, shared for educational purposes: what does it take to build a real application with an AI? Version 0.3.0 is 47 pull requests merged between 14 and 24 December 2026, each made the same way:

1. **One short request, on one subject**, usually born from using the app for real.
2. **Claude proposes, Hervé decides**: Claude asks when a choice belongs to the user, then builds on a branch with a readable name.
3. **Tests and a changelog line in the same pull request**: backend, frontend, end-to-end and bank bridge tests run on each one.
4. **Nothing is merged without Hervé's approval.**
5. **Using the result leads to the next request.**

What the iterations changed:

- **A correct figure can be useless** ([#71](https://github.com/hc-soft/openfinance360/pull/71)): the gain read several hundred percent on a savings account partly emptied. It is now relative to the average balance.
- **A label can mislead** ([#57](https://github.com/hc-soft/openfinance360/pull/57)): a running total was read as a yearly amount in Projections. The table now shows the year, with the total below.
- **An attempt can be dropped** ([#35](https://github.com/hc-soft/openfinance360/pull/35), [#38](https://github.com/hc-soft/openfinance360/pull/38)): the first bank connector, Enable Banking, was replaced by Woob.
- **The demo is a test** ([#73](https://github.com/hc-soft/openfinance360/pull/73), [#74](https://github.com/hc-soft/openfinance360/pull/74), [#75](https://github.com/hc-soft/openfinance360/pull/75)): playing the scenario of the video revealed 8 bugs, fixed before the video was recorded again.

The full story, step by step, is in [docs/JOURNEY.md](docs/JOURNEY.md) (in French).

### Roadmap

| Version | Feature | Status |
| --- | --- | --- |
| v2 | Investment plan (DCA): scheduled deposits | Done (DCA plans, DCA per year in projections); target allocation still to do |
| v2 | Cloud deployment (GCP Cloud Run first, then Scaleway, Azure, AWS) | To do |
| v2 | Full multi-currency with exchange rates | To do |
| v2 / v3 | Full net worth: real estate, vehicles, loans, gross vs net worth | Done for real estate and loans; vehicles to do |
| v3 | Configurable content of the summary e-mail | To do |
| v3 / v4 | Budget, taxes, salary, projections | Projections and budget categories done; budgets, taxes and salary to do |
| Later | Direct bank connections | Done, through Woob |
| Later | Synchronisation from Microsoft Money | Done |

## Architecture

```mermaid
flowchart LR
    user([Browser])

    subgraph compose[Docker Compose]
        direction LR
        front["frontend<br/>React 19 + TypeScript (Vite)<br/>served by nginx"]
        back["backend<br/>Kotlin + Spring Boot 4<br/>REST API /api/v1"]
        db[("database<br/>PostgreSQL 18<br/>Flyway migrations")]
        jobs["@Scheduled jobs<br/>prices · daily history · e-mail · bank sync"]
        woob["woob<br/>Python bridge to Woob<br/>(internal only)"]
    end

    idp["OAuth / OIDC providers<br/>Google, Microsoft, Facebook,<br/>LinkedIn, generic OIDC"]
    yahoo["Yahoo Finance<br/>(PriceConnector plug-in)"]
    smtp["SMTP server<br/>(per workspace)"]
    banks["Bank websites"]
    money["Microsoft Money file<br/>(sent, or folder)"]

    user -->|HTTPS| front
    front -->|JSON + JWT| back
    user -.->|login, PKCE| idp
    back -.->|validate tokens| idp
    back --> db
    back --- jobs
    jobs -->|daily close| yahoo
    jobs -->|weekly summary| smtp
    back -->|bank sync| woob
    woob -->|online banking| banks
    back -.->|on demand| money
```

```mermaid
erDiagram
    WORKSPACE ||--o{ ACCOUNT : contains
    WORKSPACE ||--o{ ASSET : defines
    WORKSPACE ||--o{ USER_ROLE : grants
    HOLDER ||--o{ ACCOUNT : owns
    ACCOUNT ||--o{ ACCOUNT_PERMISSION : "READ / WRITE"
    ACCOUNT ||--o{ POSITION : holds
    ASSET ||--o{ POSITION : "held as"
    ASSET ||--o{ ASSET_PRICE : "price history"
    POSITION ||--o{ OPERATION : "signed flows"
    POSITION ||--o{ POSITION_RATE : "rate history"
    POSITION ||--o{ DAILY_POSITION_VALUE : "daily history"
    OPERATION }o--o| OPERATION : "transfer_id"
```

Key points:
- Every business table carries a `workspace_id`; isolation is enforced in the backend and covered by tests.
- No separate batch container: price refresh, daily history, e-mails and the morning bank sync run inside the backend and are idempotent (safe to re-run, catch up after downtime). The `woob` container only signs in to the banks on the backend's request and is not published on the network.
- No cloud-specific code in the backend, so a managed database can be plugged in later through configuration only.

## Tech stack

| Layer | Choice |
| --- | --- |
| Backend | Kotlin 2.x, Spring Boot 4.1.x, JDK 25 LTS, Gradle Kotlin DSL |
| Database | PostgreSQL 18, Flyway |
| Frontend | React 19, TypeScript, Vite, Node 24 LTS |
| Auth | OAuth 2.0 / OpenID Connect, JWT |
| Packaging | 4 Docker images: `frontend` (nginx), `backend`, `database`, `woob` (bank bridge) |
| CI | GitHub Actions: build, test, publish images to GitHub Container Registry |
| Tests | JUnit, Testcontainers, regression dataset, frontend component and end-to-end tests |

## Repository layout

```text
INITIAL-PROMPT.md     v1 specification
CHANGELOG.md          changes per release
PRIVACY.md, TERMS.md  privacy policy and terms of use
docs/brand/           logo and palette
docs/design/          approved UI mock-up
docs/JOURNEY.md       project journal
docs/DEBUG-WINDOWS.md development and debug guide (Windows)
backend/              Spring Boot application (Kotlin, JdbcClient, Flyway)
frontend/             React application (Vite, TanStack Query, Recharts, i18next)
woob-bridge/          bank synchronisation bridge (Python, Woob), the `woob` container
deploy/               Docker Compose, .env.example, INSTALL.md, backup.sh, restore.sh, openfinance360.bat
scripts/demo/         demo seed data and scripted recording
```

## Installation

Version 0.3.0 targets **on-premise** deployment with Docker Compose. Full guide, including the OAuth registration for each provider and the HTTPS reverse proxy: [deploy/INSTALL.md](deploy/INSTALL.md).

```bash
git clone https://github.com/hc-soft/openfinance360.git
cd openfinance360/deploy
cp .env.example .env        # public URL, database password, secrets, server admin e-mail, OAuth clients, SMTP
docker compose up -d --wait # starts database, backend, frontend and the woob bank bridge
```

Then open the public URL and sign in with the server admin account: a default workspace is created for you.

**Backup and restore**: `deploy/backup.sh` and `deploy/restore.sh` wrap `pg_dump` / `pg_restore`.

**Cloud** (v2): one install script per cloud, starting with GCP Cloud Run.

## Development

Requirements: JDK 25, Node 24, Docker. Step-by-step setup for a Windows PC (IntelliJ IDEA, breakpoints, Swagger, tests): [docs/DEBUG-WINDOWS.md](docs/DEBUG-WINDOWS.md).

```bash
# database
docker run -d --name of360db -e POSTGRES_DB=openfinance360 -e POSTGRES_USER=openfinance360 \
  -e POSTGRES_PASSWORD=openfinance360 -p 5432:5432 postgres:18
# backend on :8080 (dev login: sign in with any e-mail, never in production; debug profile: Swagger UI)
cd backend && DEV_LOGIN_ENABLED=true COOKIE_SECURE=false SERVER_ADMIN_EMAILS=you@example.org \
  SPRING_PROFILES_ACTIVE=debug ./gradlew bootRun
# frontend on :5173 (forwards /api to the backend)
cd frontend && npm install && npm run dev
```

Tests: `./gradlew test` in `backend` (unit and integration tests with Testcontainers), `npm test` (Vitest) and `npm run e2e` (Playwright) in `frontend`.

## Design

<p>
  <img src="docs/brand/logo-mark.svg" alt="" width="40" align="left">
  Logo "Chandeliers en élan": three rising candlesticks leaning forward with speed trails.
  Navy <code>#0B2545</code>, cobalt accent <code>#1D5FD8</code>, sky <code>#5AA9F0</code>; Inter for the UI, Space Grotesk for the wordmark.
</p>

Calm, data-first, Finary-like interface: off-white ground, thin dividers, one accent colour, green and orange-red only for gains and losses. It must not look AI-generated (no purple gradients, glassmorphism or emoji icons). See [docs/design/README.md](docs/design/README.md).

## License

[Apache License 2.0](LICENSE)
