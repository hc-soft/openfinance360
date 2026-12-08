# Installing OpenFinance360 (on-premise, Docker Compose)

OpenFinance360 runs as three containers: PostgreSQL, the Spring Boot backend and the React frontend (nginx).
Only the frontend is published; it forwards `/api` and the OAuth callbacks to the backend.

## 1. Requirements

- A Linux host (or a NAS) with Docker Engine 27+ and the Compose plugin.
- A domain name and an HTTPS reverse proxy in front of the frontend (Caddy, Traefik, nginx…).
  Sign-in cookies are `Secure`: the application must be served over HTTPS.
- At least one OAuth application (Google, Microsoft, Facebook, LinkedIn or any OpenID Connect provider).

## 2. Configure

```sh
git clone https://github.com/hc-soft/openfinance360.git
cd openfinance360/deploy
cp .env.example .env
chmod 600 .env
```

Edit `.env`:

| Variable | What to set |
|---|---|
| `PUBLIC_URL` | The HTTPS address users open, e.g. `https://finances.example.org` |
| `HTTP_PORT` | Host port of the frontend container, the one your reverse proxy targets (default 8080) |
| `DB_PASSWORD` | A long random password |
| `SERVER_ADMIN_EMAILS` | Your e-mail. Server administrators create workspaces; the first one gets a workspace at first sign-in |
| `JWT_SECRET`, `ENCRYPTION_KEY` | Two different values from `openssl rand -base64 48`. Keep `ENCRYPTION_KEY` safe: it decrypts the stored SMTP passwords |
| `IMAGE_TAG` | A released version (e.g. `1.0.0`) rather than `latest` |
| `*_CLIENT_ID`, `*_CLIENT_SECRET` | The providers you use. A provider with an empty client id is disabled |
| `SMTP_*` | Default mail server for the summary e-mail (each workspace can override it) |

Never set `DEV_LOGIN_ENABLED=true` in production: it lets anyone sign in with any e-mail.

## 3. Register the OAuth applications

At each provider, create a web application with this redirect URI:

```
${PUBLIC_URL}/login/oauth2/code/<provider>
```

where `<provider>` is `google`, `microsoft`, `facebook`, `linkedin` or `oidc`.
For example `https://finances.example.org/login/oauth2/code/google`.

- **Google**: Google Cloud console › APIs & Services › Credentials › OAuth client ID (Web application). Scopes: `openid`, `email`, `profile`.
- **Microsoft**: Entra ID › App registrations › Web platform. Set `MICROSOFT_TENANT` to your tenant id, or keep `common` for personal and work accounts.
- **Generic OpenID Connect** (Keycloak, Authentik, Authelia…): set `OIDC_ISSUER_URI` and `OIDC_NAME`.

Once signed in, the server administrator can turn each configured provider on or off in **Server**.

## 4. Start

```sh
docker compose pull
docker compose up -d --wait
docker compose ps
```

The database schema is created and migrated automatically at backend start.

## 5. Reverse proxy (HTTPS)

Forward everything to `http://<host>:${HTTP_PORT}` and keep the `Host` and `X-Forwarded-*` headers. Examples:

**Caddy**

```
finances.example.org {
    reverse_proxy localhost:8080
}
```

**nginx**

```nginx
server {
    listen 443 ssl;
    server_name finances.example.org;
    # ssl_certificate / ssl_certificate_key …
    location / {
        proxy_pass http://127.0.0.1:8080;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto https;
    }
}
```

## 6. First sign-in

1. Open `PUBLIC_URL` and sign in with an e-mail listed in `SERVER_ADMIN_EMAILS`. A first workspace is created for you.
2. In **Users and holders**, add the other people by e-mail and choose their role (Administrator, User, Reader).
   They can sign in with any enabled provider that gives the same e-mail.
3. In **Parameters**, set the summary e-mail and the social charges rate.

## 7. Backups

```sh
./backup.sh                 # writes backups/openfinance360-<date>.dump, keeps the last 30 (KEEP=30)
./restore.sh backups/openfinance360-20270101-030000.dump   # replaces all data, asks for confirmation
```

Schedule the backup with cron and copy the `backups` folder off the host:

```
30 3 * * * /opt/openfinance360/deploy/backup.sh >> /var/log/openfinance360-backup.log 2>&1
```

Each workspace can also export its data (CSV and JSON) from **Operations › Export**.

## 8. Update

```sh
./backup.sh
# set IMAGE_TAG to the new version in .env
docker compose pull && docker compose up -d --wait
```

## 9. Troubleshooting

- `docker compose logs backend` shows sign-in, price update and e-mail errors.
- Sign-in loops back to the login page: check `PUBLIC_URL` (scheme and host) and that the proxy sends `X-Forwarded-Proto https`.
- "This e-mail has not been invited": an administrator must add the user first.
- Prices: the Yahoo connector runs on the schedule set in **Server**; failures are listed on the dashboard and in **Assets and prices**.
