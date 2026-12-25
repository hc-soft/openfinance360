# Running and debugging OpenFinance360 on a Windows PC

This guide sets up a development PC on Windows 10/11 to run the application locally, set breakpoints in the
backend (Kotlin) and the frontend (React), and run the tests. Production installation is in
[deploy/INSTALL.md](../deploy/INSTALL.md).

Local layout:

| Part | Runs | Address |
|---|---|---|
| PostgreSQL 18 | Docker container | `localhost:5432` |
| Backend (Spring Boot) | IntelliJ IDEA or Gradle | `http://localhost:8080` |
| Frontend (Vite dev server) | Node | `http://localhost:5173`, the address you open. It forwards `/api` and the OAuth URLs to the backend |

## 1. Install the tools

Open **PowerShell** (no administrator rights needed for winget, it asks when needed) and run:

```powershell
winget install --id Git.Git -e
winget install --id EclipseAdoptium.Temurin.25.JDK -e
winget install --id OpenJS.NodeJS.LTS -e          # Node 24 LTS
winget install --id Docker.DockerDesktop -e
winget install --id Microsoft.VisualStudioCode -e # optional, for the frontend
```

Then:

1. **Docker Desktop**: start it once, accept the terms, keep **Use the WSL 2 based engine** ticked (Settings › General).
   If Windows asks to install or update WSL, accept and restart. Check in a new PowerShell: `docker run --rm hello-world`.
2. **IntelliJ IDEA**: download it from [jetbrains.com/idea](https://www.jetbrains.com/idea/download/?section=windows). The free edition is enough
   (Kotlin and Gradle are built in).
3. Close and reopen PowerShell so that `java`, `node` and `git` are on the `PATH`, then check:

```powershell
java -version    # openjdk 25…
node -v          # v24…
git --version
docker version
```

If `java -version` shows another version, set `JAVA_HOME` to the Temurin 25 folder
(System settings › Environment variables), for example `C:\Program Files\Eclipse Adoptium\jdk-25…-hotspot`.
Gradle downloads JDK 25 by itself if it cannot find one, so the build works either way.

## 2. Get the code

```powershell
cd $HOME\source          # any folder without spaces or accents is safest
git clone https://github.com/hc-soft/openfinance360.git
cd openfinance360
```

The repository's `.gitattributes` keeps Unix line endings for `gradlew` and the `.sh` scripts, which run in Linux containers.

## 3. Start the database

With Docker Compose (also what the VS Code setup uses):

```powershell
docker compose -f deploy/docker-compose.dev.yml up -d --wait
```

or with a plain container:

```powershell
docker run -d --name of360db --restart unless-stopped `
  -e POSTGRES_DB=openfinance360 -e POSTGRES_USER=openfinance360 -e POSTGRES_PASSWORD=openfinance360 `
  -p 5432:5432 -v of360db:/var/lib/postgresql postgres:18
```

The backend's defaults point to this database (`localhost:5432`, user and password `openfinance360`), so no setting is needed.
The schema is created at the first backend start (Flyway). Later: `docker start of360db` / `docker stop of360db`.
To look at the data, use IntelliJ's **Database** tool window or `docker exec -it of360db psql -U openfinance360`.

## 4. Run the backend in debug from IntelliJ IDEA

1. **File › Open** and choose the `backend` folder (not the repository root). Trust the project; IntelliJ imports the Gradle build
   (the first import downloads the dependencies, a few minutes).
2. **File › Project Structure › Project**: SDK = 25 (Temurin). **Settings › Build, Execution, Deployment › Build Tools › Gradle**:
   Gradle JVM = Project SDK.
3. Open `src/main/kotlin/com/openfinance360/OpenFinance360Application.kt`, click the green arrow next to `fun main` ›
   **Modify Run Configuration…**, and set:
   - **Active profiles**: `debug` (if the field is not shown: **Modify options › Add VM options** and type `-Dspring.profiles.active=debug`).
   - **Environment variables** (click the icon at the end of the field to paste one per line):

     ```
     DEV_LOGIN_ENABLED=true
     COOKIE_SECURE=false
     SERVER_ADMIN_EMAILS=you@example.org
     PRICE_JOB_ENABLED=false
     ```

4. Click the **Debug** button (the bug icon). The backend is ready when the console shows `Started OpenFinance360ApplicationKt`.
   Breakpoints in any Kotlin file now stop the request.

What the settings do:

| Variable | Effect |
|---|---|
| `DEV_LOGIN_ENABLED=true` | Adds an e-mail-only login form, so you need no OAuth application to work. **Never in production.** |
| `COOKIE_SECURE=false` | Lets the sign-in cookie work over plain `http://localhost`. |
| `SERVER_ADMIN_EMAILS` | The e-mail you will type in the dev login. A server administrator without a workspace gets one at sign-in. |
| `PRICE_JOB_ENABLED=false` | Optional: stops the scheduled Yahoo price update while you debug. Prices can still be fetched from the UI. |
| profile `debug` | Enables Swagger UI at http://localhost:8080/swagger-ui.html. **Never in production.** |

Without IntelliJ, the same from PowerShell (the JVM waits for a debugger on port 5005 with `--debug-jvm`):

```powershell
cd backend
$env:DEV_LOGIN_ENABLED="true"; $env:COOKIE_SECURE="false"; $env:SERVER_ADMIN_EMAILS="you@example.org"
$env:SPRING_PROFILES_ACTIVE="debug"
.\gradlew.bat bootRun                # or: .\gradlew.bat bootRun --debug-jvm
```

To attach IntelliJ to `--debug-jvm`: **Run › Edit Configurations › + › Remote JVM Debug**, port 5005.

## 5. Run the frontend

```powershell
cd frontend
npm install        # first time, and after each change of package.json
npm run dev
```

Open http://localhost:5173, type the `SERVER_ADMIN_EMAILS` e-mail in **Development login** and sign in.
The page reloads by itself when you save a frontend file.

Debugging the frontend:

- **In the browser**: F12 › **Sources**, press Ctrl+P and type a file name such as `Dashboard.tsx`; breakpoints work on the original TypeScript.
  The **Network** tab shows each API call and its answer.
- **In VS Code**: see [§5b](#5b-debug-everything-from-vs-code).
- **In IntelliJ IDEA Ultimate**: open the repository root, then a **JavaScript Debug** configuration on `http://localhost:5173`.

If the backend runs on another port or machine: `$env:BACKEND_URL="http://localhost:8081"; npm run dev`.

## 5b. Debug everything from VS Code

The repository ships a ready VS Code setup in `.vscode/` (`launch.json`, `tasks.json`, recommended extensions).

1. Install VS Code (step 1), open the **repository root** folder (not `backend` or `frontend`), trust it, and accept the
   recommended extensions: *Extension Pack for Java* (Java debugger), *Gradle for Java*, *Container Tools*.
2. Once: `cd frontend` then `npm install` in the VS Code terminal.
3. Change `SERVER_ADMIN_EMAILS` in `.vscode/tasks.json` (task `backend: run (debug)`) to your e-mail, or keep `you@example.org` and type that in the dev login.
4. **Run and Debug** (Ctrl+Shift+D), choose **Full stack (backend + frontend in Edge)** and press F5. VS Code then:
   - starts PostgreSQL in Docker (`deploy/docker-compose.dev.yml`, task `db: start`);
   - runs `gradlew bootRun --debug-jvm` with the `debug` profile and the dev login (task `backend: run (debug)`) and attaches the Java debugger on port 5005;
   - starts Vite (task `frontend: dev server`) and opens Edge on http://localhost:5173 with the TypeScript debugger.
5. Set breakpoints in `.kt` files (backend) and `.ts` / `.tsx` files (frontend). Shift+F5 stops everything.

Notes:

- The backend JVM waits for the debugger before starting: the first run downloads Gradle dependencies and takes a few minutes.
- `"debug.allowBreakpointsEverywhere": true` in `.vscode/settings.json` lets the Java debugger stop in Kotlin classes. VS Code's Kotlin
  support is lighter than IntelliJ's (completion and refactoring): for heavy backend work, IntelliJ IDEA (step 4) remains more comfortable,
  and both can be used together (VS Code for the frontend, IntelliJ for the backend).
- Single parts: **Backend (Spring Boot, debug)**, **Frontend (Edge)** or **Frontend (Chrome)**, and **Backend (attach to a running JVM on 5005)**
  to attach to a backend started elsewhere with `--debug-jvm`.
- Other tasks (Terminal › Run Task…): `db: stop`, `backend: test`, `frontend: test`.

## 6. Call the API with Swagger

With the `debug` profile, http://localhost:8080/swagger-ui.html lists every endpoint.

1. Sign in on http://localhost:5173.
2. In the browser's F12 › **Network**, select any `/api/v1/…` call and copy the value of its `Authorization` header after `Bearer `
   (an access token lasts 15 minutes).
3. In Swagger, click **Authorize**, paste the token, and fill **X-Workspace-Id** in each call
   (the id is in the answer of `GET /api/v1/me`, under `workspaces`).

## 7. Test the real OAuth sign-in on the PC (optional)

The dev login is enough for daily work. To try Google, Microsoft and the others locally:

1. Register `http://localhost:5173/login/oauth2/code/<provider>` as a redirect URI in the provider's application,
   following [deploy/INSTALL.md §3](../deploy/INSTALL.md#3-register-the-oauth-applications) (for example `http://localhost:5173/login/oauth2/code/google`).
   Use port 5173 (the Vite server), not 8080: the browser must stay on the same address for the sign-in cookies.
2. Add the provider's variables to the run configuration's environment variables, for example
   `GOOGLE_CLIENT_ID=…` and `GOOGLE_CLIENT_SECRET=…`, and restart the backend.
3. The login page then shows the provider's button above the dev login.

Keep these secrets out of the repository: put them only in the run configuration (stored in `backend\.idea`, which git ignores)
or in your Windows user environment variables.

## 8. Run the tests

```powershell
cd backend
.\gradlew.bat test                        # all backend tests; integration tests start PostgreSQL with Testcontainers (Docker Desktop must run)
.\gradlew.bat test --tests "*PositionCalculatorTest"   # one class
```

In IntelliJ, the green arrows next to each test class or method run or debug it.
The report is in `backend\build\reports\tests\test\index.html`.

```powershell
cd frontend
npm test                                  # Vitest unit and component tests
npx playwright install chromium           # first time only
npm run e2e                               # end-to-end test against http://localhost:5173 (backend and frontend running)
```

The end-to-end test signs in with `e2e-admin@example.com`: add it to `SERVER_ADMIN_EMAILS`
(comma-separated, e.g. `you@example.org,e2e-admin@example.com`) or invite it in **Users and holders**, or set `$env:E2E_EMAIL` to your own dev e-mail.

## 9. Try the full Docker stack on the PC

To check the production images before a release:

```powershell
cd deploy
copy .env.example .env
notepad .env
```

Set `PUBLIC_URL=http://localhost:8080`, `COOKIE_SECURE=false`, `DEV_LOGIN_ENABLED=true`, a `DB_PASSWORD`, your e-mail in
`SERVER_ADMIN_EMAILS`, and any value in `JWT_SECRET` and `ENCRYPTION_KEY`. The stack's database is not published on a port, so it runs
alongside the dev database. Then:

```powershell
docker compose up -d --build --wait
```

`deploy\openfinance360.bat` does all of this in one double-click (see [INSTALL.md](../deploy/INSTALL.md#quick-start-on-a-windows-pc)).

Open http://localhost:8080. `docker compose logs -f backend` shows the backend log; `docker compose down` stops everything
(add `-v` to also delete the data).

## 10. Common problems

| Symptom | Fix |
|---|---|
| `Connection to localhost:5432 refused` at backend start | The database container is stopped: `docker start of360db`. |
| Port 5432, 8080 or 5173 already used | Another PostgreSQL or program uses it. Stop it, or map another port (`-p 5433:5432` and `DB_URL=jdbc:postgresql://localhost:5433/openfinance360`; `SERVER_PORT=8081` with `BACKEND_URL` for Vite). |
| Testcontainers: `Could not find a valid Docker environment` | Start Docker Desktop and wait for "Engine running". |
| Sign-in goes back to the login page | Open the app on http://localhost:5173 (not 8080) and check `COOKIE_SECURE=false`. |
| `This e-mail has not been invited` | The e-mail typed is not in `SERVER_ADMIN_EMAILS` and was not invited. |
| Gradle: `Unsupported class file major version` or toolchain errors | Gradle JVM in IntelliJ must be 25 (step 4.2). |
| `npm install` fails behind a company proxy | `npm config set proxy http://proxy:port` and `npm config set https-proxy http://proxy:port`. |
| `gradlew` fails in the Docker build with `/bin/sh^M` | The file got Windows line endings (clone made before `.gitattributes`): delete `backend\gradlew` and run `git checkout -- backend/gradlew`. |
