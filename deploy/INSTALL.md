# Installing OpenFinance360 (on-premise, Docker Compose)

OpenFinance360 runs as three containers: PostgreSQL, the Spring Boot backend and the React frontend (nginx).
Only the frontend is published; it forwards `/api` and the OAuth callbacks to the backend.

## Quick start on a Windows PC

For a single PC (no domain, no HTTPS), double-click `deploy\openfinance360.bat` in your clone of the repository. It:

1. installs Docker Desktop with `winget` if it is missing (and WSL 2 if needed; Windows may then ask for a restart: run the script again afterwards);
2. starts Docker Desktop and waits for the engine;
3. creates `deploy\.env` if there is none, asking only for your e-mail. That file is for local use: `PUBLIC_URL=http://localhost:8080`, the port bound to
   `127.0.0.1` only, e-mail sign-in (`DEV_LOGIN_ENABLED=true`, `COOKIE_SECURE=false`) and random secrets. An existing `.env` is never changed;
4. when the folder is a git clone: backs up the database to `deploy\backups` (the last 30 dumps are kept, same format as `backup.sh`),
   then runs `git -c http.sslBackend=schannel pull --ff-only` (schannel uses the Windows certificate store). If new commits arrived,
   the images are rebuilt from the source. They are also rebuilt whenever the commit of the clone differs from the one the images
   were last built from (kept in `deploy\.built-commit`), for example after a `git pull` run by hand. A failed backup or pull is
   reported and the current version starts;
5. otherwise pulls the images, or, when the registry refuses (private images, no network), uses the images already on the PC or builds them from the source;
6. starts the stack (`docker compose up -d --wait`) and opens the application in the browser.

Other commands, from a terminal in `deploy`:

| Command | Does |
|---|---|
| `openfinance360.bat rebuild` | Same as a double-click, but always rebuilds the images |
| `openfinance360.bat noupdate` | Starts without the backup and the `git pull` |
| `openfinance360.bat stop` | Stops the containers; the data is kept |
| `openfinance360.bat logs` | Follows the backend log |

The data stays in the Docker volume `openfinance360_db-data`: the script never runs `docker compose down -v` or deletes a volume.
The containers restart with Docker Desktop, so after a reboot the application is back once Docker Desktop is running.
Keep `deploy\.env`: it holds the database password and the key that encrypts the stored SMTP passwords.

The rest of this guide is for a server open to other people.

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
| `SERVER_ADMIN_EMAILS` | Your e-mail. Server administrators create workspaces; one who has none gets a default workspace at sign-in |
| `JWT_SECRET`, `ENCRYPTION_KEY` | Two different values from `openssl rand -base64 48`. Keep `ENCRYPTION_KEY` safe: it decrypts the stored SMTP passwords |
| `IMAGE_TAG` | A released version (e.g. `0.3.0`, published when the `v0.3.0` git tag is pushed) rather than `latest` |
| `*_CLIENT_ID`, `*_CLIENT_SECRET` | The providers you use. A provider with an empty client id is disabled |
| `SMTP_*` | Default mail server for the summary e-mail (each workspace can override it) |

Never set `DEV_LOGIN_ENABLED=true` in production: it lets anyone sign in with any e-mail.

## 3. Register the OAuth applications

Users sign in with an external account; OpenFinance360 stores no password. Configure at least one provider.

### 3.1 How it works

- A provider is **registered** when its client id is set in `.env` (an empty client id disables it).
- A registered provider is **shown** on the login page when it is ticked in **Server › Enabled sign-in providers** (all are ticked by default).
- After sign-in, the user is matched **by e-mail**: the e-mail given by the provider must be the one an administrator added in **Users and holders** (or one of `SERVER_ADMIN_EMAILS`). A user can therefore use Google one day and Microsoft the next if both give the same e-mail.
- Every provider needs the same **redirect URI** (also called callback URL), with the provider id at the end:

| Provider | Id | Redirect URI to register | `.env` variables |
|---|---|---|---|
| Google | `google` | `${PUBLIC_URL}/login/oauth2/code/google` | `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET` |
| Microsoft | `microsoft` | `${PUBLIC_URL}/login/oauth2/code/microsoft` | `MICROSOFT_CLIENT_ID`, `MICROSOFT_CLIENT_SECRET`, `MICROSOFT_TENANT` |
| Facebook | `facebook` | `${PUBLIC_URL}/login/oauth2/code/facebook` | `FACEBOOK_CLIENT_ID`, `FACEBOOK_CLIENT_SECRET` |
| LinkedIn | `linkedin` | `${PUBLIC_URL}/login/oauth2/code/linkedin` | `LINKEDIN_CLIENT_ID`, `LINKEDIN_CLIENT_SECRET` |
| OpenID Connect | `oidc` | `${PUBLIC_URL}/login/oauth2/code/oidc` | `OIDC_CLIENT_ID`, `OIDC_CLIENT_SECRET`, `OIDC_ISSUER_URI`, `OIDC_NAME` |

With `PUBLIC_URL=https://finances.example.org`, the Google redirect URI is `https://finances.example.org/login/oauth2/code/google`.
The URI must match exactly: scheme (`https`), host, no trailing slash. For a development PC, also register
`http://localhost:5173/login/oauth2/code/<id>` (see [docs/DEBUG-WINDOWS.md](../docs/DEBUG-WINDOWS.md)).

After changing `.env`, apply it with `docker compose up -d` (the backend restarts).

### 3.2 Google

1. Open the [Google Cloud console](https://console.cloud.google.com/) and create a project (for example "OpenFinance360").
2. Go to **Google Auth Platform** (APIs & Services › OAuth consent screen) and click **Get started**:
   - **App information**: app name "OpenFinance360", your support e-mail.
   - **Audience**: **External**.
   - **Contact information**: your e-mail. Accept the policy and create.
3. **Audience**: while the app is in **Testing**, only the accounts listed under **Test users** can sign in (up to 100). Add the household's Google addresses there, or click **Publish app**. The app only asks for `openid`, `email` and `profile`, which do not need Google's verification.
4. **Clients › Create client**: application type **Web application**, name "OpenFinance360".
   - **Authorized redirect URIs**: `https://finances.example.org/login/oauth2/code/google` (and `http://localhost:5173/login/oauth2/code/google` for development).
   - Leave **Authorized JavaScript origins** empty.
5. Click **Create** and copy the **Client ID** and **Client secret** into `GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET`. Download the JSON now: Google shows the secret only once.

### 3.3 Microsoft (personal accounts, Microsoft 365, Entra ID)

1. Open the [Microsoft Entra admin center](https://entra.microsoft.com/) (or the Azure portal) › **Applications › App registrations › New registration**. A free personal Microsoft account is enough to create one.
2. **Name**: "OpenFinance360". **Supported account types**:
   - *Accounts in any organizational directory and personal Microsoft accounts*: keep `MICROSOFT_TENANT=common`.
   - *Personal Microsoft accounts only*: set `MICROSOFT_TENANT=consumers`.
   - *Accounts in this organizational directory only*: set `MICROSOFT_TENANT` to the **Directory (tenant) ID** shown on the overview page.
3. **Redirect URI**: platform **Web**, `https://finances.example.org/login/oauth2/code/microsoft`. Register.
   Add the development URI later under **Authentication › Web › Add URI**.
4. Copy the **Application (client) ID** into `MICROSOFT_CLIENT_ID`.
5. **Certificates & secrets › Client secrets › New client secret**: copy the **Value** (not the Secret ID) into `MICROSOFT_CLIENT_SECRET`.
   A secret expires (24 months at most): note the date and create a new one before it ends.
6. **API permissions**: check that Microsoft Graph delegated permissions `openid`, `profile` and `email` are listed (add them with **Add a permission › Microsoft Graph › Delegated** if not). No admin consent is needed for these.
7. Work accounts without a mailbox may have no e-mail claim: in **Token configuration › Add optional claim › ID**, add `email`.

### 3.4 Facebook

1. Open [Meta for Developers](https://developers.facebook.com/apps/) › **Create app**.
2. Use case **Authenticate and request data from users with Facebook Login**; no business portfolio is needed.
3. In the use case **Customize** page, make sure the **email** permission is added (next to `public_profile`).
4. **Facebook Login › Settings**: keep **Client OAuth login** and **Web OAuth login** on, **Enforce HTTPS** on, and add
   `https://finances.example.org/login/oauth2/code/facebook` to **Valid OAuth Redirect URIs**. (`http://localhost` redirects are accepted while the app is in development mode.)
5. **App settings › Basic**: copy the **App ID** into `FACEBOOK_CLIENT_ID` and the **App secret** into `FACEBOOK_CLIENT_SECRET`. Fill in a privacy policy URL (any page of yours) to be allowed to publish.
6. In **Development** mode only people with a role on the app (**App roles › Roles**) can sign in. To let others sign in, switch the app to **Live**.
7. Facebook gives the e-mail only if the user has a confirmed one on their profile; otherwise the sign-in is refused with "The provider did not share your e-mail address".

### 3.5 LinkedIn

1. Open [LinkedIn Developers](https://www.linkedin.com/developers/apps) › **Create app**. LinkedIn requires a **LinkedIn Page** to attach the app to; create a simple company page if you have none.
2. **Products** tab: request **Sign In with LinkedIn using OpenID Connect** (granted at once).
3. **Auth** tab:
   - **Authorized redirect URLs for your app**: add `https://finances.example.org/login/oauth2/code/linkedin` (and the localhost one for development).
   - Copy the **Client ID** into `LINKEDIN_CLIENT_ID` and the **Primary Client Secret** into `LINKEDIN_CLIENT_SECRET`.
   - The scopes `openid`, `profile` and `email` appear under **OAuth 2.0 scopes** once the product is added.

### 3.6 Any OpenID Connect server (Keycloak, Authentik, Authelia, Zitadel…)

Useful when you already run an identity server at home. Create a **confidential** client using the authorization code flow, then:

- `OIDC_ISSUER_URI`: the issuer URL; OpenFinance360 reads `${OIDC_ISSUER_URI}/.well-known/openid-configuration` at start-up: the backend container must be able to reach it, otherwise the backend does not start.
- `OIDC_CLIENT_ID`, `OIDC_CLIENT_SECRET`: the client credentials.
- `OIDC_NAME`: the button label on the login page, e.g. `Authentik`.

Examples:

- **Keycloak**: realm › **Clients › Create client** (OpenID Connect), **Client authentication** on, **Standard flow** on, **Valid redirect URIs** `https://finances.example.org/login/oauth2/code/oidc`. Issuer: `https://keycloak.example.org/realms/<realm>`. Secret in the **Credentials** tab.
- **Authentik**: **Applications › Create with provider** › OAuth2/OpenID Provider, client type **Confidential**, redirect URI as above (strict). Issuer: `https://authentik.example.org/application/o/<application-slug>/`.
- **Authelia**: add a client under `identity_providers.oidc.clients` with `redirect_uris` as above, `scopes: [openid, profile, email]`, `authorization_policy: two_factor`. Issuer: `https://auth.example.org`.

The server must return the `email` claim (from the ID token or the userinfo endpoint).

### 3.7 Check

1. `docker compose up -d`, then open `PUBLIC_URL`: each configured provider has a button.
2. If a button is missing: the client id is empty or the provider is unticked in **Server**. If the backend does not start, `docker compose logs backend` names the cause (for example an OpenID Connect issuer it cannot reach).
3. If the provider shows an error such as `redirect_uri_mismatch`: the registered URI differs from `${PUBLIC_URL}/login/oauth2/code/<id>`, often `http` instead of `https` because the reverse proxy does not send `X-Forwarded-Proto https`.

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

### 5.1 HTTPS on a home PC with Tailscale (no domain, nothing opened to the internet)

[Tailscale](https://tailscale.com) builds a private network (a *tailnet*) between your own devices and gives the PC a name such as `pc-herve.tail1234.ts.net`. `tailscale serve` puts a valid HTTPS certificate in front of the app, reachable only from your devices.

1. Create a free Tailscale account and install Tailscale on the PC and on every device that will open the app (phone, laptop). Sign in with the same account on each.
2. In the [admin console](https://login.tailscale.com/admin/dns), page **DNS**: keep **MagicDNS** on, then under **HTTPS Certificates** select **Enable HTTPS**. Machine names end up in a public certificate log: rename the PC first if its name says too much ([Tailscale: Enabling HTTPS](https://tailscale.com/docs/how-to/set-up-https-certificates)).
3. On the PC, in a terminal: `tailscale serve --bg 8080` (8080 = `HTTP_PORT`). It prints the address, e.g. `https://pc-herve.tail1234.ts.net`. `tailscale serve status` shows it, `tailscale serve reset` removes it ([Tailscale Serve](https://tailscale.com/docs/features/tailscale-serve)).
4. Set `PUBLIC_URL=https://pc-herve.tail1234.ts.net` in `.env`, then `docker compose up -d`.
5. Add `https://pc-herve.tail1234.ts.net/login/oauth2/code/<provider>` as a redirect URI at each sign-in provider (section 3), next to the old one.

Do not use `tailscale funnel`: it publishes the app on the internet.

**Alternatives**

| Tool | What it does | Reach | HTTPS certificate | Fits here when |
| --- | --- | --- | --- | --- |
| Tailscale (`serve`) | WireGuard mesh, hosted control server | Your devices only | Yes, `*.ts.net`, automatic | Default choice: nothing exposed, no domain to buy |
| [Headscale](https://github.com/juanfont/headscale) | Self-hosted Tailscale control server, same clients | Your devices only | Bring your own | You refuse any hosted control server; needs a small public server |
| [NetBird](https://netbird.io) | Open-source WireGuard mesh, hosted or self-hosted | Your devices only | Not built in (add Caddy + a domain) | You want an open-source stack end to end |
| [ZeroTier](https://www.zerotier.com) | Virtual LAN between devices | Your devices only | Not built in | You already use it |
| [Cloudflare Tunnel](https://developers.cloudflare.com/cloudflare-one/connections/connect-networks/) | Outbound tunnel to Cloudflare's edge | **Public** (add Cloudflare Access to restrict) | Yes, on your own domain | You need access without a VPN app, and own a domain |
| [ngrok](https://ngrok.com) | Public tunnel | **Public** | Yes, ngrok domain | Quick tests only |
| Caddy / nginx + own domain | Reverse proxy (section 5) | LAN, or public with port forwarding | Yes (Let's Encrypt) | A server with a domain |

## 6. First sign-in

1. Open `PUBLIC_URL` and sign in with an e-mail listed in `SERVER_ADMIN_EMAILS`. If you have no workspace yet, a default one is created with you as its administrator.
2. In **Users and holders**, add the other people by e-mail and choose their role (Administrator, User, Reader).
   They can sign in with any enabled provider that gives the same e-mail.
3. In **Parameters**, set the summary e-mail and the default social charges rate (each asset can have its own, e.g. 0 % for Livret A, LDDS and LEP).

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

The running version is shown under the logo, top left (hover it for the interface and server build dates). A released image shows `0.3.0`; an image built from a commit (`latest` from `main`, or `docker compose up --build` from a clone) shows `0.3.0+<commit>`, e.g. `0.3.0+b465411`. A build without the repository's `.git` shows `0.3.0-dev`.

## 9. Bank synchronisation (setup)

The app signs in to your banks' websites with [Woob](https://woob.tech), an open-source library (LGPL) maintained by a community and used by French account aggregators. It runs in the `woob` container of this Compose file: nothing to install on the PC, nothing published on the network (only the backend talks to it).

| Institution | Accounts | Woob module | Login to enter |
| --- | --- | --- | --- |
| Crédit Agricole | Current accounts, Livret A, LDDS, Livret Sociétaire; Confluence balance only (no fund detail) | `cragr` | Regional bank, 11-digit identifier, 6-digit personal code |
| BoursoBank | Current account, savings, PEA, life insurance | `boursorama` | Client number and password |
| Linxea Spirit 2 | Life insurance (insurer Spirica) | `spirica` | Login of the **Spirica** customer area (create it on the Spirica site if you only use Linxea's) |
| CIC Épargne Salariale | PERCO, profit sharing | `cmes` | Login of cic-epargnesalariale.fr |
| Management companies | SCPI | File import or manual | Quarterly statements |

### 9.1 Connect a bank

1. `docker compose up -d --build` builds and starts the `woob` container with the others.
2. In the app, **Bank connections** (workspace administrators): **Add a bank**, choose it, type the login asked for, then **Sign in**.
3. If the bank asks for a code (SMS, e-mail) the page shows a field: type the code and **Send**. If it asks for a validation in its app, validate there, then click **I validated it**.
4. The bank's accounts are listed with their balance. For each one, choose where it is recorded (e.g. *Livret A Hervé › LIVRET-A*), or **Create** the account and asset from what the bank sent (name, type and currency prefilled; choose the holder, and reuse an asset such as the shared Livret A if you want), or tick **Ignore**.
5. **Synchronise now**. The first sync reads the last 90 days, later ones the last 10 days again; lines already in the app (typed by hand or imported from a file) are recognised and matched rather than duplicated. A sync runs every morning at 06:30 and each run is listed at the bottom of the page.

**Logins and security.** Each login is stored **encrypted** in the database with `ENCRYPTION_KEY` from `.env` and is never shown again (**Login** on a connection replaces it; empty fields keep the stored value). Back `ENCRYPTION_KEY` up separately (password manager): without it, stored logins are lost and must be typed again. The website session (cookies that make the bank trust the device) is kept encrypted too, so codes are asked for rarely. Optional: set `WOOB_BRIDGE_TOKEN` in `.env` (e.g. `openssl rand -hex 32`) so that only the backend can call the `woob` container.

**When the bank asks again.** The morning sync cannot type a code: when the bank wants one, the connection shows **Confirmation needed**; click **Synchronise now** and follow the request.

**When a module breaks.** Banks redesign their websites; the module then fails (the error is shown on the connection) until the Woob community fixes it. To pick up fixes, set a newer commit of [gitlab.com/woob/woob](https://gitlab.com/woob/woob/-/commits/master) in `WOOB_REF` (`woob-bridge/Dockerfile`), then `docker compose build woob && docker compose up -d`. File import stays available meanwhile.

### 9.2 Why not PSD2 (Enable Banking)

An Enable Banking connector was tried first (licensed PSD2 provider, no password stored). With Crédit Agricole it only exposed current accounts: PSD2 obliges banks to open payment accounts only, not savings, life insurance or PEA. It was removed in favour of Woob.

### 9.3 Microsoft Money

The app reads a Microsoft Money file (`.mny`, with or without a password) and adds the operations it does not have yet. Nothing to set up on the server: the file is sent from the browser.

1. Close Money, so that the file holds your last changes.
2. **Bank connections › Link Microsoft Money** (workspace administrators): choose the file (100 MB at most) and type its password.
3. Choose what happens to it **after the synchronisation**: *delete it from the server* (the next synchronisation asks for the file again) or *keep it* encrypted, to synchronise again without sending it, for instance after linking another account. List the accounts to leave out, if any (part of their name is enough; they are then never listed nor read).
4. Link each Money account to an account of the app, or **Create** it. Accounts closed in Money start as ignored; nothing is read from an account that is not linked.
5. **Synchronise from Money**. For an account never synchronised, the app first shows what it will add. Check the list, and the date before which missing lines are left out, then confirm.

The synchronisation runs only when you click. Operations already in the app are never modified: when one is changed in Money later, the log at the bottom of the page says so and you correct it by hand. The password is stored encrypted with `ENCRYPTION_KEY`, like the bank logins; so is the file while it is on the server. A database backup made in the meantime contains it too. Behind your own reverse proxy, allow requests of 100 MB.

**Without sending the file each time.** The app can read it in a folder of the server instead: set `MONEY_DIR` in `deploy/.env` to the folder that holds it (on Windows with forward slashes: `MONEY_DIR=C:/Users/me/Documents/Money`; `deploy/money` by default), run `docker compose up -d` or `openfinance360.bat`, then choose *In the server's folder* when linking it. The folder is mounted **read-only**: that file is never changed nor deleted. A file in OneDrive must be available on this device.

### 9.4 File import (always available)

**Account page › Operations › Import**: CSV (with a saved column mapping per institution), QIF or OFX. Lines already imported are recognised by their transaction id or fingerprint; a line that matches an operation typed by hand can be **matched** to it instead of imported twice.

## 10. Troubleshooting

- `docker compose logs backend` shows sign-in, price update and e-mail errors.
- Sign-in loops back to the login page: check `PUBLIC_URL` (scheme and host) and that the proxy sends `X-Forwarded-Proto https`.
- "This e-mail has not been invited": an administrator must add the user first.
- Prices: the Yahoo connector runs on the schedule set in **Server**; failures are listed on the dashboard and in **Assets and prices**.
