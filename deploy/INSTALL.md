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
| `SERVER_ADMIN_EMAILS` | Your e-mail. Server administrators create workspaces; the first one gets a workspace at first sign-in |
| `JWT_SECRET`, `ENCRYPTION_KEY` | Two different values from `openssl rand -base64 48`. Keep `ENCRYPTION_KEY` safe: it decrypts the stored SMTP passwords |
| `IMAGE_TAG` | A released version (e.g. `0.2.0`, published when the `v0.2.0` git tag is pushed) rather than `latest` |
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

[Tailscale](https://tailscale.com) builds a private network (a *tailnet*) between your own devices and gives the PC a name such as `pc-herve.tail1234.ts.net`. `tailscale serve` puts a valid HTTPS certificate in front of the app, reachable only from your devices. Bank synchronisation with Enable Banking needs this (its redirect URL must start with `https://`).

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

1. Open `PUBLIC_URL` and sign in with an e-mail listed in `SERVER_ADMIN_EMAILS`. A first workspace is created for you.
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

The running version is shown under the logo, top left (hover it for the interface and server build dates). A released image shows `0.2.0`; an image built from a commit (`latest` from `main`, or `docker compose up --build` from a clone) shows `0.2.0+<commit>`, e.g. `0.2.0+b465411`. A build without the repository's `.git` shows `0.2.0-dev`.

## 9. Bank synchronisation (setup)

Status: file import with duplicate detection and the Enable Banking connector are available; the Woob connector comes next.

| Institution | Accounts | Connector | What you need |
| --- | --- | --- | --- |
| Crédit Agricole | Current accounts, Livret A, LDDS, Livret Sociétaire | Enable Banking | Your usual online-banking login, once per consent |
| BoursoBank | Current account, savings, Bourso+, term deposit | Enable Banking if listed, else Woob `boursorama` | Client number and password |
| BoursoBank | PEA, life insurance | Woob `boursorama` | Same login |
| Linxea Spirit 2 | Life insurance (insurer Spirica) | Woob `spirica` | Login of the **Spirica** customer area (create it on the Spirica site if you only use Linxea's) |
| CIC Épargne Salariale | PERCO, profit sharing | Woob `cmes` | Login of cic-epargnesalariale.fr |
| Crédit Agricole | Confluence life insurance | File import | Export or statement from the website |
| Management companies | SCPI | File import or manual | Quarterly statements |

### 9.1 Enable Banking (PSD2, free for personal use)

Enable Banking is a licensed account-information provider. Its [terms](https://enablebanking.com/terms) open the production environment to "the personal use of private individuals"; no company and no contract are needed for your own accounts.

1. Get the HTTPS address of the app first (section 5.1).
2. Sign up at [enablebanking.com](https://enablebanking.com) and open **Control Panel › API applications**.
3. Register an application: environment **Production**, a name (e.g. *OpenFinance360 home*), redirect URL `https://<your PUBLIC_URL host>/api/v1/bank-sync/enable-banking/callback`. Let the browser **generate the key**: a file `<application id>.pem` is downloaded. Keep it secret; it cannot be downloaded again ([Control Panel](https://enablebanking.com/docs/api/control-panel/)).
4. Click **Activate by linking accounts**, choose Crédit Agricole (then BoursoBank if it is listed), and approve in your bank's app. The application shows *Restricted* / *Active*: expected, it can read only the accounts you linked ([own accounts](https://enablebanking.com/docs/api/linked-accounts/)).
5. Note the **application ID**. Then give the application to the app, in one of two ways:
   - **In the app (recommended)**: **Bank connections › Enable Banking application › Edit** (workspace administrators). Enter the application ID and upload the `.pem` file. The key is stored encrypted with `ENCRYPTION_KEY` and is never shown again; **Remove the key** deletes it. Each workspace can have its own application; the default country of the bank list is set there too.
   - **On the server** (used by every workspace that has no application of its own): copy the `.pem` file to `deploy/secrets/enable-banking.pem` (that exact name; the folder is ignored by git; on Linux `chmod 644` it, the container runs as uid 10001), set `ENABLE_BANKING_APP_ID=<application id>` in `deploy/.env`, then `docker compose up -d`.
6. A workspace's own application takes precedence over the server's. Consents are tied to the application that created them: after switching to another application, click **Renew consent** on each connection.
7. In the app, **Bank connections** (administrators): **Connect a bank**, choose the bank, approve at the bank. Back in the app, choose for each account the position it goes into (e.g. *Livret A Hervé › LIVRET-A*), or tick **Ignore**, then **Synchronise now**.

The first sync fetches the last 90 days, later ones the last 10 days again; lines already in the app (typed by hand or imported from a file) are recognised and matched rather than duplicated. A sync runs every morning at 06:30. Each run is listed at the bottom of the page.

Your bank password never reaches the app: you sign in on the bank's site, the app receives a token. Banks ask to renew the consent every 90 to 180 days: 15 days before the end the connection shows **To renew**; click **Renew consent** (the account links are kept).

The redirect is followed by your own browser, so a `*.ts.net` address reachable only on your tailnet is fine in principle: Enable Banking only requires `https://`. This has not been tested yet with a `ts.net` address; try it while linking the first account.

### 9.2 Woob (life insurance, PEA, employee savings)

[Woob](https://gitlab.com/woob/woob) is an open-source library (LGPL) that signs in to the bank's website for you. It will run as an extra container of this Compose file; nothing to install on the PC.

- Each login is stored **encrypted** in the database with `ENCRYPTION_KEY` from `.env` (already required). Back this key up separately (password manager): without it, stored logins are lost and must be typed again.
- Banks sometimes ask for an SMS or app confirmation; the app will show the request and wait for the code.
- When a bank redesigns its website, its module can break until the Woob community fixes it; file import stays available meanwhile.

### 9.3 File import (always available)

**Account page › Operations › Import**: CSV (with a saved column mapping per institution), QIF or OFX. Lines already imported are recognised by their transaction id or fingerprint; a line that matches an operation typed by hand can be **matched** to it instead of imported twice.

## 10. Troubleshooting

- `docker compose logs backend` shows sign-in, price update and e-mail errors.
- Sign-in loops back to the login page: check `PUBLIC_URL` (scheme and host) and that the proxy sends `X-Forwarded-Proto https`.
- "This e-mail has not been invited": an administrator must add the user first.
- Prices: the Yahoo connector runs on the schedule set in **Server**; failures are listed on the dashboard and in **Assets and prices**.
