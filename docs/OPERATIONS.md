# Life Simulator: Operations

How to start, configure and run the application, and the limitations that remain. Commands are for Windows PowerShell from the repository root. Statements marked **(verified)** were executed on 2026-11-08 and their results are in [ENGINEERING_REPORT.md](ENGINEERING_REPORT.md).

## 1. Requirements

| Tool | Version | Notes |
|---|---|---|
| Java | 25 | JAVA_HOME was `jdk-25.0.2` |
| PostgreSQL | 15 or newer | developed on 18 |
| Node.js | 20.19+ or 22.12+ | required by Vite 8 (22 pinned in `frontend/.mise.toml`) |
| pnpm | 10+ | the lockfile is pnpm's; there is no `package-lock.json` |
| Maven | wrapper included | `backend\mvnw.cmd` |

## 2. Start order

1. **Database**: create it once with `.\scripts\init-database.ps1 -Database <your_database>` (`-Database` is required; details: [DATABASE_SETUP.md](../DATABASE_SETUP.md)).
2. **Backend** (`http://localhost:8080`): set `LIFESIMULATOR_DB_URL`, `LIFESIMULATOR_DB_USERNAME` and `LIFESIMULATOR_DB_PASSWORD` in the session, then `.\scripts\start-backend.ps1`. **There is no default database**: without the URL and the user the script refuses, and the application itself stops at start-up with "APPLICATION FAILED TO START: The database is not configured ... (LIFESIMULATOR_DB_URL)" before any connection pool exists. The script prints the database it will use (without any query string). Health: `GET /actuator/health` -> `{"status":"UP"}`.
3. **Frontend** (`http://localhost:5500`): `.\scripts\start-frontend.ps1` (runs `pnpm install` if `node_modules` is missing, then `pnpm dev`; the port is fixed with `strictPort`, so it fails if 5500 is taken).

The demo workspace needs only step 3.

## 3. Configuration reference

Backend (`backend/src/main/resources/application.yaml`):

| Variable | Default | Meaning |
|---|---|---|
| `LIFESIMULATOR_DB_URL` | **none; required** | **Application** datasource. Start-up fails without it. Tests ignore it. |
| `LIFESIMULATOR_DB_USERNAME` | **none; required** | Database user. |
| `LIFESIMULATOR_DB_PASSWORD` | empty | |
| `LIFESIMULATOR_DB_POOL_MAX` | 12 | |
| `SERVER_PORT` | 8080 | |
| `LIFESIMULATOR_SESSION_COOKIE_SECURE` | false | set `true` behind HTTPS |
| `LIFESIMULATOR_CORS_ALLOWED_ORIGINS` | empty | extra browser origins, comma separated, exact (no wildcard); the local development origins are always allowed |
| `LIFESIMULATOR_FORWARD_HEADERS_STRATEGY` | `none` | `none` ignores `X-Forwarded-*`. Use `framework` only behind a reverse proxy that overwrites those headers, so clients cannot spoof their address or scheme |
| `LIFESIMULATOR_RECOVERY_DECOY_SECRET`, `LIFESIMULATOR_RECOVERY_IDENTIFIER_SECRET` | random per start in dev | **Production start fails without both** (profile `prod`/`production`, or `lifesimulator.production=true`): at least 32 characters each, and different |
| `LIFESIMULATOR_RECOVERY_MAX_ATTEMPTS` (5), `_LOCKOUT_MINUTES` (15), `_WINDOW_MINUTES` (30), `_IP_LIMIT_PER_MINUTE` (30), `_CLEANUP_RETENTION_DAYS` (7), `_CLEANUP_CRON` (`0 0 3 * * *`) | as shown | Password recovery throttling |
| `LIFESIMULATOR_AI_PROVIDER` | blank | Platform ("System AI") provider type: `openrouter`, `gemini`, `lm-studio` or `openai-compatible`. **Blank means: `openrouter` when `OPENROUTER_API_KEY` is set, otherwise `gemini`.** A value that is not one of the four names (a typo) never selects another provider: the system provider is reported as not configured, the start-up log says why and no request is sent anywhere until it is fixed. Used by the LifeSimulatorAgent ([AGENT_ARCHITECTURE.md](AGENT_ARCHITECTURE.md)). Without a usable provider the app still runs; only the conversation and AI-worded explanations are unavailable and say so. The old `/assistant` parser never calls a provider. |
| `OPENROUTER_API_KEY` | empty | The key of the platform's OpenRouter account. Environment only: it is never logged, never returned by an API and never stored in the database. |
| `OPENROUTER_MODEL` | `nvidia/nemotron-3.5-lightning:free` | The ONE fixed model System AI uses. A router id (anything starting with `openrouter/`, such as `openrouter/free`) is refused at start-up (the provider is reported unusable in the log) and when an administrator saves it. The application never picks another model and never silently switches to another provider. |
| `OPENROUTER_BASE_URL` | `https://openrouter.ai/api/v1` | Must be `https` (or loopback for tests); checked like every provider address. |
| `OPENROUTER_TIMEOUT_SECONDS` | `300` | How long one request to the System AI may take, from sending it until the whole answer has arrived (a provider that answers early and then keeps the connection open is cut off at this time too, and its slot on the shared key is freed). The fixed free model is a slow reasoning model: in the real conversation check of 2026-11-20 single answers took between 6 and 74 seconds (one System AI call took 59.8 s), so the general 60 s default would have cut some off. A chat message makes two requests (the reply and the reading of the message), one after the other. |
| `LIFESIMULATOR_AI_PLATFORM_CALLS_PER_MINUTE` (15), `_PLATFORM_CONCURRENT` (2), `_PLATFORM_CALLS_PER_DAY` (0 = off), `_PLATFORM_WAIT_SECONDS` (20) | | Protection of the shared OpenRouter key, for every account together ([AGENT_ARCHITECTURE.md](AGENT_ARCHITECTURE.md) section 2). After the provider answers 429 or 402 all calls are paused for the time it asked (else 30 s for a rate limit, 10 min for a used-up quota). A refused request answers `429 AI_PLATFORM_BUSY`. Only for the system provider of type `openrouter`; a person's own provider is not counted. In memory: reset on restart, per instance. |
| `LIFESIMULATOR_AI_BASE_URL`, `_MODEL`, `_TIMEOUT_SECONDS` (60) | blank, blank | For the other provider types (a person's own provider has its own timeout, 60 s unless they change it). Blank address = the type's standard address; blank model = the type's default (Gemini) or the loaded model (LM Studio). They do not apply to `openrouter`, which has its own variables above. |
| `LIFESIMULATOR_AI_API_KEY`, `GEMINI_API_KEY` | empty | Environment keys for the other platform provider types (`GEMINI_API_KEY` for the `gemini` type, which is kept and still works). Never logged or returned by an API. |
| `LIFESIMULATOR_AI_ALLOW_LOCAL_URLS` (true), `LIFESIMULATOR_AI_ALLOWED_HOSTS` | | Loopback over `http` for a local server; external hosts always need `https`; private-network and metadata addresses are always refused. The optional host list restricts which external hosts may be used. In production consider setting `ALLOW_LOCAL_URLS=false` and an allow-list. |
| `LIFESIMULATOR_AI_ADMIN_EMAILS` | empty | Comma-separated administrators who may change the platform provider in Settings. Empty means nobody can. |
| `LIFESIMULATOR_SECRET_KEY` | empty | Base64 of 32 random bytes. **Needed to store API keys entered in the app** (AES-256-GCM). Without it such keys are refused (`503 SECRET_STORAGE_UNAVAILABLE`), never stored in clear text. Do not change it casually: stored keys become unreadable and their owners must enter them again. Back it up with your other secrets. |
| `LIFESIMULATOR_AI_RETRY_ATTEMPTS` (1), `_RETRY_BACKOFF_MILLIS` (700) | | One retry after a 5xx and nothing else: a rate limit, a used-up quota, a bad key, an unknown model, a timeout and an unusable answer are reported at once, because retrying them only burns quota. |
| `LIFESIMULATOR_AI_MAX_CALLS_PER_MINUTE` | 30 | Requests one account may send to any AI provider per minute (chat messages, analyses worded by AI, connection tests, model lists). **A chat message makes two requests** (the extraction and the reply), so 30 is 15 messages. Kept in memory, so it resets on restart. The next request answers `429 AI_USAGE_LIMIT` without contacting any provider; calculations and saved data are unaffected. This protects the platform provider's key and quota from one account. |
| `LIFESIMULATOR_LIVE_OPENROUTER` | unset | Set to `1` (the helper does this for `-Live`) to let the live OpenRouter test run. It sends at most four requests, two of them deliberately refused, and is skipped otherwise. |

### OpenRouter free tier

Observed on 2026-11-20 with the platform key: `GET /key` reports the free tier with a limit of 50 requests a day for `:free` models (and about 20 a minute). A chat message needs two requests, so the shared key serves about 25 messages a day. When OpenRouter answers a limit the guard pauses all calls for the time it asked and the interface reports "busy" with the reason; saved data, the decision input table and every calculation keep working without any AI. For more than a demonstration, add credits to the OpenRouter account (which raises the daily limit) or let each person add their own provider under Settings > AI providers. The start-up log line `ai_system_provider` shows which provider, model and key state the server resolved (never the key).

Test variables (`LIFESIMULATOR_TEST_DB_*`): [TESTING.md](TESTING.md).

Frontend: `VITE_LIFE_SIMULATOR_API_BASE_URL` (default `http://localhost:8080/api/v1`), `PORT` (default 5500). The dev server listens on all interfaces by default (`FIGMA_DEV_SERVER_HOST` defaults to `0.0.0.0`); set it to `localhost` if the machine is on an untrusted network.

## 4. Building

### Host build (Windows PowerShell)

```powershell
cd backend;  .\mvnw.cmd clean package              # runs all tests first (needs the test database), builds target\life-simulator-0.0.1-SNAPSHOT.jar
cd ..\frontend; pnpm build                          # output in frontend\dist (static files)
java -jar backend\target\life-simulator-0.0.1-SNAPSHOT.jar
```

`mvn package` also runs the Asciidoctor plugin bound to `prepare-package`; no `.adoc` sources exist, so it is a no-op.

### Local containerized run (`docker-compose.yml`)

[docker-compose.yml](../docker-compose.yml) builds and runs three isolated services (`db`, `backend`, `frontend`) on loopback ports without touching host PostgreSQL on `5432`:

```powershell
$env:DOCKER_DB_PASSWORD = '<strong_local_password>'   # required; compose fails fast if unset
docker compose up --build -d
```

* **`db` (`postgres:17-alpine`)**: `127.0.0.1:${DOCKER_DB_PORT:-5433}:5432`, initializes `life_simulator_docker` once from `../database/schema.sql` (`:ro`) into named volume `ls_docker_pgdata`.
* **`backend` (`backend/Dockerfile`)**: `127.0.0.1:${BACKEND_PORT:-8080}:8080`, connects to `jdbc:postgresql://db:5432/life_simulator_docker`, defaults `LIFESIMULATOR_FORWARD_HEADERS_STRATEGY` to `framework` behind the Nginx proxy, and accepts `LIFESIMULATOR_CORS_ALLOWED_ORIGINS`, `LIFESIMULATOR_SESSION_COOKIE_SECURE`, `LIFESIMULATOR_SECRET_KEY`, and `LIFESIMULATOR_RECOVERY_*_SECRET`.
* **`frontend` (`frontend/Dockerfile` + `frontend/nginx.conf`)**: `127.0.0.1:${FRONTEND_PORT:-3000}:80`, compiles the Vite bundle with `VITE_LIFE_SIMULATOR_API_BASE_URL=/api/v1` (build arg) and runs Nginx (`PORT=80`, `API_UPSTREAM=http://backend:8080`) with `location /api/` proxying to `${API_UPSTREAM}`, `location /` (`try_files $uri $uri/ /index.html;`) for SPA routing, and `location = /50x.html`. `/actuator/` is not proxied by Nginx and is accessed directly on the backend container port (`127.0.0.1:${BACKEND_PORT:-8080}`).

## 5. Security notes for deployment

* HTTPS and `LIFESIMULATOR_SESSION_COOKIE_SECURE=true`.
* CORS allows the local development origins plus whatever `LIFESIMULATOR_CORS_ALLOWED_ORIGINS` names (exact origins, for example `https://app.example.com`). The CSRF cookie is host-scoped, so the API and the web app must share a registrable host for the double-submit scheme to work.
* Leave `LIFESIMULATOR_FORWARD_HEADERS_STRATEGY=none` unless a reverse proxy is the only way in and it overwrites `X-Forwarded-For/Proto/Host`. With `none`, the recovery rate limiter and the audit log see the proxy's address.
* Upgrading an existing database: `scripts/init-database.ps1 -Database <name> -UpgradeOnly` now applies every file in `database/migrations` (001 to 008), all idempotent. Back up first (`pg_dump`).
* Set both recovery secrets (section 3).
* **Login is not rate limited** (only password recovery is). Put a gateway limiter in front, or add one, before public exposure.
* Sessions: unlimited concurrent sessions per user are allowed by design; a password change, a password reset and an account deletion expire all of a user's sessions.
* Actuator exposes only `health` and `info`, without details.
* Do not commit `.env` files; `.env.example` is a template and is now trackable (`!.env.example` in `.gitignore`).

## 6. Backups

Application data lives only in PostgreSQL. Back up with `pg_dump -U postgres -Fc <your_database> > backup.dump` and restore with `pg_restore`. Take a backup before applying migrations to a database that holds real data.

## 7. Known operational limitations

* No migration runner or schema version table (see ADR-007).
* `CurrentUserService` resolves the user with a database query on every call, so a planning request performs several small user lookups; fine at this scale, worth caching later.
* The conflict engine times out after 5 s and then returns `500` (it never happens with realistic data volumes).
* A full `localStorage` quota in demo mode is ignored silently; demo data is per browser and per tab (last write wins).
* **Hook logging (Kiro IDE)**: the four hooks in `.kiro/hooks/*.json` start `.kiro/hooks/log-event.ps1` with `powershell -File`. This replaced the original commands (PowerShell source run by `cmd.exe`), which printed `Test-Path was unexpected at this time.` and logged nothing. `.kiro/logs` is still empty, so it is not yet confirmed that the real Kiro runner writes log lines. `docs/proposed-hooks/` is an older copy of the same fix with absolute local paths, kept as a record only: do **not** copy it over `.kiro/hooks/` (see [ENGINEERING_REPORT.md](ENGINEERING_REPORT.md), section 7.1).
