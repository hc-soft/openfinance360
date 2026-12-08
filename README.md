# OpenFinance360

Self-hosted tracker for investments and savings, in the spirit of Finary: life insurance, PEA, brokerage accounts,
savings accounts (livrets), employee savings, term deposits and cash, for a household or a small group.

- Accounts, assets, operations (deposits, withdrawals, buys, sells, transfers, income, fees, statements), prices and interest rates.
- Daily history of every position: value, net deposits, gain, time-weighted return (TWR) and XIRR.
- Interest estimated day by day (euro funds) or by fortnight (French regulated savings).
- Dashboards over any period, a detailed view and your own dashboards; amounts can be hidden.
- Automatic prices through a pluggable connector (Yahoo Finance for now).
- Import CSV / QIF / OFX, export CSV and JSON, weekly or monthly summary e-mail.
- Workspaces, users, holders and per-account permissions; sign-in with Google, Microsoft, Facebook, LinkedIn or OpenID Connect.
- English, French, Spanish and German.

The full specification is in [INITIAL-PROMPT.md](INITIAL-PROMPT.md).

## Install

See [deploy/INSTALL.md](deploy/INSTALL.md) (Docker Compose, HTTPS reverse proxy, OAuth, backups).

## Develop

Requirements: JDK 25, Node 24, Docker.

```sh
# Database
docker run -d --name of360db -e POSTGRES_DB=openfinance360 -e POSTGRES_USER=openfinance360 \
  -e POSTGRES_PASSWORD=openfinance360 -p 5432:5432 postgres:18

# Backend on :8080 (dev login lets you sign in with any e-mail, never in production)
cd backend
DEV_LOGIN_ENABLED=true COOKIE_SECURE=false SERVER_ADMIN_EMAILS=you@example.org ./gradlew bootRun

# Frontend on :5173 (proxies /api to the backend)
cd frontend && npm install && npm run dev
```

The `debug` Spring profile exposes the OpenAPI description and Swagger UI at `/swagger-ui.html`. Do not use it in production.

Tests:

```sh
cd backend && ./gradlew test          # unit and integration tests (Testcontainers, needs Docker)
cd frontend && npm test               # component and unit tests (Vitest)
cd frontend && npm run e2e            # end-to-end (Playwright) against E2E_BASE_URL, default http://localhost:5173
```

## Layout

| Path | Content |
|---|---|
| `backend/` | Kotlin, Spring Boot 4, PostgreSQL with Flyway, JdbcClient |
| `frontend/` | React 19, Vite, TanStack Query, Recharts, i18next |
| `deploy/` | Docker Compose, `.env.example`, install guide, backup and restore scripts |
| `docs/brand/`, `docs/design/` | Logo, colours and the approved mock-up |

## Licence

See [LICENSE](LICENSE).
