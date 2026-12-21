# Changelog

All notable changes to OpenFinance360 are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).
"Version 1" is the name of the specification scope (and of the `/api/v1` API), not a release number.

## [Unreleased]

### Changed

- **Build time in the app version**: builds other than releases now show their build time in UTC instead of the commit, e.g. `0.2.0+20261221-1130`; the commit moves to the tooltip and stays in `GET /api/v1/version`.

### Added

- **Loan changes over time** (migration V20): on a loan, dated changes apply from the first instalment on or after their date, on the capital still due: a new rate (renegotiation), a new total duration or a new instalment (rescheduling, *modulation*), a new monthly insurance, with their fees. The rate change either keeps the end date (instalment recomputed) or keeps the instalment (duration recomputed). The amortisation schedule shows the rate of each instalment; the loan shows the rate, instalment and insurance in force; projections and net worth follow the changes. Checked against a real bank schedule (2004 mortgage rescheduled in 2006 and renegotiated in 2015): every capital due matches to the cent. API: `/api/v1/loans/{id}/changes`.
- **Account name kept in view**: on an account's page, once the header has scrolled away, a slim bar pinned to the top of the screen shows the account name, its balance (hidden on narrow phones) and a *New operation* button, on computer and mobile. The operations tab also gets a *New operation* button next to *Recurring operations*. [#48](https://github.com/hc-soft/openfinance360/pull/48)
- **Net worth on the dashboard**: a selector *Net worth / Gross wealth / Financial wealth* (remembered in the browser, net by default) adds the properties (share held of their latest value, the purchase price before the first valuation) and deducts the capital still due on every loan (share borne). Key figures show the net or gross total with its real estate, loans and financial parts; the value chart draws its history with the financial part dashed; the class allocation gets a *Properties* slice; a *Real estate and loans* card lists them. A position already recording a property counts once, as real estate. Properties and loans belong to no account or holder, so with a filter the dashboard shows the financial wealth alone. API: `netWorth` in `GET /api/v1/dashboard/global`. [#47](https://github.com/hc-soft/openfinance360/pull/47)
- **Fees in projections** (migration V19): a yearly **management fee on units of account** on the account (life insurance, retirement plan: e.g. 0.75 % or 0.5 %) and the yearly **ongoing charges** (TER) of a fund or ETF on the asset. Projections take both from the value each month, so the expected return is net of fees; the euro fund is left alone, its served rate being already net. The by-position table shows the fees deducted. Past performance is unchanged: prices already include ongoing charges, and contract fees count when recorded as a Fee operation with the units taken. [#46](https://github.com/hc-soft/openfinance360/pull/46)
- **DCA per year** in Projections (migration V17): an amount a year on a support, over a range of years, with its frequency; for those years it replaces the support's DCA plans (0 stops them), split over its lines by value. **One-off income and expenses** (a car in 2030, an inheritance): into or out of a line, or spread over the wealth in proportion to each line. Both are saved in the workspace (`/api/v1/projection-plan`) and can be left out of a projection. [#44](https://github.com/hc-soft/openfinance360/pull/44)
- **Real estate and loans** (new page *Real estate and loans*, migration V16): properties as main residence, second home or rental investment, with the share held, a value year by year and a yearly change per scenario; for rentals, rent, indexation, vacancy, management and charges, with gross and net yield (on the current value and on the cost) and the cash flow after the loan. Loans (mortgage, car, consumer) with the amortisation schedule by year or month, insurance, the share borne, and early repayments that shorten the loan or lower the instalment (with their fees). A property can replace a position that already records it, so it is not counted twice. [#43](https://github.com/hc-soft/openfinance360/pull/43)
- **Projections from today's wealth, gross, net and excluding real estate**: the properties grow with their scenario, net rents are paid into a chosen position (or kept as cash), loan instalments are taken from a chosen position (or paid from income); figures, chart and a new year-by-year table show the gross wealth, the capital still due, the net wealth and the wealth without real estate, for the 4 scenarios. The horizon can also be typed (1 to 50 years) and is remembered. [#43](https://github.com/hc-soft/openfinance360/pull/43)
- **Money categories from `CAT.csv`** (written by `mny2qif --categories`): the Categories page imports Money's category table with its real hierarchy (`hcatParent`, `nLevel`; income or expense from the Money root) and leaves out the categories hidden in Money (its unused built-in list), or imports them inactive on request. Admins can **delete all categories** at once (`DELETE /categories?confirm=true`): operations are kept and only become uncategorised. [#42](https://github.com/hc-soft/openfinance360/pull/42)
- **Operation categories with splits**, as in Microsoft Money (migration V15): a Categories page with Income / Expense > Category > Subcategory, an expense family per category (a subcategory takes its category's when empty; families are a new list, `EXPENSE_FAMILY`), deletion that moves the lines to another category, and import of a QIF category list (`!Type:Cat`, e.g. from Money). An operation gets one category, or is split over several lines with an amount each; a negative line goes the other way (a refund within a purchase). Categories are optional and only offered on account types marked for it in Lists (current accounts, savings, cash, term deposits, real estate, other; not life insurance, PEA, brokerage, retirement or employee savings). QIF imports read the category (`L`) and split lines (`S`/`E`/`$`) and create the missing categories; the operations CSV export gets a `categories` column; `GET /operations?categoryId=` filters by category and its subcategories. Importing a file again can **fill the categories of operations already recorded** (matched lines, operations without categories only), e.g. after re-exporting accounts from Money with categories. [#41](https://github.com/hc-soft/openfinance360/pull/41)
- **Current accounts** (balance without interest): the account and line pages show the **Balance** and a **Forecast balance** (after the operations dated in the future) instead of net deposits, gains, returns and interest; the chart draws the balance alone. [#40](https://github.com/hc-soft/openfinance360/pull/40)
- **Running balance** in the operations list of current and savings accounts; operations dated after today are marked as planned. [#40](https://github.com/hc-soft/openfinance360/pull/40)
- **Which bank account is it**: bank connections show the masked IBAN, the number, the holders, the relationship (joint holder, power of attorney) and the opening date the bank gives (Woob bridge + migration V14); the app account shows them read-only (header and edit form). [#40](https://github.com/hc-soft/openfinance360/pull/40)
- **History to import** when creating an account from a bank account: 1 month to 5 years, everything the bank gives, or from a date (default: 3 months). [#40](https://github.com/hc-soft/openfinance360/pull/40)
- **Opening balance from the bank**: an account created from a bank account gets, after its first sync, an operation dated before the first one that brings it to the bank's balance (the bank only sends the last months); for other linked accounts, the page shows the gap and **Add the opening balance** (migration V13). [#39](https://github.com/hc-soft/openfinance360/pull/39)
- **Privacy policy and terms of use** (`PRIVACY.md`, `TERMS.md`). [#36](https://github.com/hc-soft/openfinance360/pull/36)
- **Predefined asset types** in every workspace: Livret A, LDDS, LEP, Livret Jeune, CEL, PEL, fonds euros, ETF MSCI World / S&P 500 / Europe / emerging markets, SCPI, gold, bitcoin and more, with assumptions per scenario and the official dated rates of regulated savings (checked 2026-12-14). Existing types with the same name or an alias (e.g. `LIVRET-A`, `LDD`) are kept as they are (migration V8). [#30](https://github.com/hc-soft/openfinance360/pull/30)
- **Select all / deselect all** in the multi-select filters (accounts, assets, categories), and a checkbox on each group header (Accounts, Positions, Families, Assets, each category) that selects or deselects the whole group; the column picker gets a "Show all" button. [#31](https://github.com/hc-soft/openfinance360/pull/31)

- **Bank connections with Woob** (new `woob` container): add a bank (Crédit Agricole, BoursoBank, Spirica/Linxea, CIC Épargne Salariale) with its online-banking login, stored encrypted; the page asks for the SMS code or app validation the bank wants; each bank account is linked to a position, or the account and asset are **created** from what the bank sent; the transactions are fetched every morning (06:30) or on demand. Lines already in the app are recognised by their fingerprint or matched to operations typed by hand; interest is recognised by its label; the bank balance is shown. A first Enable Banking (PSD2) connector was dropped before release: it only exposed current accounts (migrations V10 to V12). Setup in `deploy/INSTALL.md`, section 9. [#35](https://github.com/hc-soft/openfinance360/pull/35), [#37](https://github.com/hc-soft/openfinance360/pull/37), [#38](https://github.com/hc-soft/openfinance360/pull/38)
- **Smarter duplicate detection on import**: the institution's transaction id (OFX `FITID`, or an optional CSV column) and a fingerprint of each line are kept on the operation, so a statement imported twice is recognised line by line, even with two identical lines on the same day. A line that matches an operation typed by hand (same day, or same amount up to 3 days apart) can be **matched** to it instead of imported again. The preview shows why each line matched and offers Import / Match / Skip. [#32](https://github.com/hc-soft/openfinance360/pull/32)
- **Bank synchronisation groundwork** (migration V9): connections to institutions, the accounts they expose, and a log of every import; an OFX account number is remembered and the preview warns when the file was imported into another position last time. [#32](https://github.com/hc-soft/openfinance360/pull/32)

### Changed

- **Dialog title and close button always visible**: in every dialog (forms, confirmations, enlarged charts), the header with the title, its buttons and the close cross stays at the top while only the content scrolls, on computer and mobile (the dialog height also follows the visible screen on mobile browsers). [#50](https://github.com/hc-soft/openfinance360/pull/50)
- **DCA amounts are per payment**: in *DCA per year* and *DCA simulation*, the amount is now what is paid in at each payment, following the frequency (*Amount a month*, *a quarter*, *a half-year*, *a year*), with the yearly total shown below; it used to be a yearly total split over the payments, which read oddly next to a monthly frequency. Saved DCA years are converted (migration V18) and simulations kept in the browser too, so projections do not change. API: `amount` replaces `yearlyAmount` in `POST /projection-plan/dca` (the answer gives both) and in the `dca=` parameter of `/projection`. [#45](https://github.com/hc-soft/openfinance360/pull/45)
- **Projections shows the chart first**: *Horizon and options*, *DCA per year*, *One-off income and expenses* and *DCA simulation* are folded by default, each with a one-line summary (horizon and options, number of supports or events, simulated amount a year); whether each one is open is remembered in the browser. [#45](https://github.com/hc-soft/openfinance360/pull/45)
- **Projections: 4 scenarios read as percentiles** (pessimistic P10, prudent P25, central P50 median, optimistic P75) and the average annualised return of each scenario on the Projections page; existing values keep their place (migration V7 adds the pessimistic values). [#29](https://github.com/hc-soft/openfinance360/pull/29)

## [0.2.0] - 2026-12-14

### Added

- **Compound interest simulator** in Projections: initial amount, yearly rate, regular contribution and its frequency, duration; final value, paid in, interest, chart and year-by-year table, computed in the browser only. [#28](https://github.com/hc-soft/openfinance360/pull/28)
- **App version under the logo**, with the interface and server build dates on hover; release builds show the version, other builds add the commit. [#18](https://github.com/hc-soft/openfinance360/pull/18), [#25](https://github.com/hc-soft/openfinance360/pull/25)
- **Column picker** for the per-asset table of the detailed view, remembered in the browser. [#25](https://github.com/hc-soft/openfinance360/pull/25)
- **Asset types**: a type such as *Livret A*, *LDD* or *ETF World* holds the projection assumptions and dated interest rates once; its assets follow it for every value they leave empty and can still override one. Real interest also uses the type's rates (position, then asset, then type). Existing asset assumptions move to a type named after the asset (migration V6). [#26](https://github.com/hc-soft/openfinance360/pull/26)
- **DCA plans**: a DCA plan card on each position page (pause, resume, add), half-yearly frequency and an optional end date on recurring operations; projections repeat the plans until their end date. [#26](https://github.com/hc-soft/openfinance360/pull/26)
- **DCA simulation** in Projections: a yearly amount and a frequency on an asset class or on one market asset, kept in the browser only. [#26](https://github.com/hc-soft/openfinance360/pull/26)
- **Wealth projections**: estimate the wealth in 5, 10 and 15 years (up to 30), by asset class, with three scenarios (prudent, central, optimistic). Assumptions are entered per asset on the asset page: dated past and future rates plus a long-term rate for balances (livrets, euro funds, term deposits), yearly price change and distribution rate for market assets (ETF, funds, stocks, SCPI). Defaults per asset class are editable; recurring operations are repeated, with an optional extra monthly amount. ([#20](https://github.com/hc-soft/openfinance360/pull/20))
- **Asset categories**: tag assets by category with several dimensions (templates *Purpose* and *Risk level*, translated EN/FR/ES/DE), with an optional override per position. New dashboard card "Allocation by category", category filter on the dashboard and the detailed view, and a custom-dashboard widget. ([#13](https://github.com/hc-soft/openfinance360/pull/13))
- **Social charges rate per asset**: each asset can have its own rate (e.g. 0 % for Livret A, LDDS and LEP); empty uses the workspace rate. Net interest is now summed per position. ([#14](https://github.com/hc-soft/openfinance360/pull/14))
- **Enlarge charts**: every curve chart can open in a large dialog or in the browser's full screen. ([#15](https://github.com/hc-soft/openfinance360/pull/15))
- **Y axis from zero**: toggle to start value and price charts at zero, remembered in the browser. ([#19](https://github.com/hc-soft/openfinance360/pull/19))
- **Windows launcher** `deploy/openfinance360.bat`: installs Docker Desktop if needed, creates a local `.env`, pulls or builds the images and starts the stack; `rebuild`, `stop` and `logs` actions. ([#11](https://github.com/hc-soft/openfinance360/pull/11))
- **Automatic update in the Windows launcher**: backs up the database (last 30 kept), runs `git pull --ff-only`, rebuilds the images when new commits arrived, then starts the stack; new `noupdate` action. ([#21](https://github.com/hc-soft/openfinance360/pull/21))
- **QIF import date order**: select Automatic / Day-month-year / Month-day-year; the order is detected once for the whole file. ([#10](https://github.com/hc-soft/openfinance360/pull/10))
- **Demo**: 5-minute demo videos in French and English (also on YouTube), fictitious seed data and a scripted recording in `scripts/demo/`. ([#5](https://github.com/hc-soft/openfinance360/pull/5), [#7](https://github.com/hc-soft/openfinance360/pull/7), [#8](https://github.com/hc-soft/openfinance360/pull/8))
- **VS Code debug setup**: launch configurations, tasks and a development database compose file. ([#4](https://github.com/hc-soft/openfinance360/pull/4))

### Changed

- Dashboard: allocation by class shown as a donut; gain by asset class as one stacked chart, right under the value chart. [#25](https://github.com/hc-soft/openfinance360/pull/25), [#28](https://github.com/hc-soft/openfinance360/pull/28)
- Dashboard and detailed view charts are 25 % taller. [#25](https://github.com/hc-soft/openfinance360/pull/25)
- The per-asset performance table fits the screen and shows the % per period. [#12](https://github.com/hc-soft/openfinance360/pull/12)
- The Windows launcher rebuilds the images whenever the source changed since the last build, whoever ran `git pull`. [#22](https://github.com/hc-soft/openfinance360/pull/22)
- **Exact operation amounts**: operations show the exact amount with cents, quantities up to 8 decimals and unit prices up to 6; other amounts stay rounded to the unit. ([#17](https://github.com/hc-soft/openfinance360/pull/17))
- **Operations menu removed**: operations are managed from each account. Import and recurring operations moved to the account's *Operations* tab, due recurring operations to the dashboard and the account tab, exports to the Accounts page. ([#17](https://github.com/hc-soft/openfinance360/pull/17))
- Net interest is labelled "net of social charges and tax". ([#16](https://github.com/hc-soft/openfinance360/pull/16))
- The CI retries the Docker image build up to 3 times when the Maven registry rate-limits it. ([#21](https://github.com/hc-soft/openfinance360/pull/21))
- Specification, mock-ups and tests use fictitious example names. ([#9](https://github.com/hc-soft/openfinance360/pull/9))

### Fixed

- ETF prices missed while the server was stopped or asleep are caught up at startup and every hour, and missing weekdays are filled. [#24](https://github.com/hc-soft/openfinance360/pull/24)
- System values in the lists no longer show a dot under their code. [#27](https://github.com/hc-soft/openfinance360/pull/27)
- Confirming a recurring operation (DCA) on a market-priced position now records the units, from the quantity entered, the unit price entered or the last known price; it was recording the amount only. ([#6](https://github.com/hc-soft/openfinance360/pull/6))
- QIF import read French dates such as `06/01/2024` as month/day. ([#10](https://github.com/hc-soft/openfinance360/pull/10))
- Holder dialog title when editing, singular labels ("1 position") in the four languages, and overlapping month labels on the value chart axis. ([#10](https://github.com/hc-soft/openfinance360/pull/10))

## [0.0.1] - 2026-12-08

First release, covering the whole "Version 1" scope of the [specification](INITIAL-PROMPT.md): investments and savings, on-premise with Docker Compose. ([#1](https://github.com/hc-soft/openfinance360/pull/1), [#2](https://github.com/hc-soft/openfinance360/pull/2), [#3](https://github.com/hc-soft/openfinance360/pull/3))

### Added

- Repository structure (`backend/`, `frontend/`, `deploy/`), Docker Compose stack, CI (build, tests, end-to-end, container images).
- PostgreSQL schema with Flyway and translated seed lists (EN/FR/ES/DE).
- Authentication with OAuth 2.0 / OpenID Connect (Google, Microsoft, Facebook, LinkedIn, generic OIDC), PKCE, short-lived JWT and rotating `HttpOnly` refresh cookie, CSRF protection and rate limiting.
- Multi-tenant workspaces, users and roles, holders distinct from users, per-account read/write permissions.
- Lists, assets and prices, with a pluggable price connector (Yahoo Finance) and a scheduled price job.
- Accounts, positions and operations (signed amounts, transfers, income to another position), rate history and recurring operations.
- Calculation engine: values, daily or fortnightly interest, gains, weighted average cost, TWR and XIRR performance, daily history with a recompute queue.
- Global dashboard, detailed view, custom dashboards, account, position and asset pages, privacy mode, light and dark themes.
- Import (CSV with saved mappings, QIF, OFX), export (CSV, JSON) and a weekly or monthly summary e-mail.
- React interface in English, French, Spanish and German.
- Install guide with OAuth setup per provider (`deploy/INSTALL.md`), Windows debug guide (`docs/DEBUG-WINDOWS.md`), backup and restore scripts, project journal (`docs/JOURNEY.md`).

[Unreleased]: https://github.com/hc-soft/openfinance360/compare/v0.2.0...HEAD
[0.2.0]: https://github.com/hc-soft/openfinance360/compare/v0.0.1...v0.2.0
[0.0.1]: https://github.com/hc-soft/openfinance360/releases/tag/v0.0.1
