# Windows Local Setup & Execution Guide

## Step 1: Prerequisites

Verify in Windows PowerShell:

```powershell
java -version      # Java 25
psql --version     # PostgreSQL 15+ (18 was used for development); the scripts also find psql under C:\Program Files\PostgreSQL
node -v            # Node.js 20.19+ or 22.12+ (required by Vite 8); 22 is pinned in frontend/.mise.toml
pnpm -v            # pnpm 10+ (the frontend uses pnpm; there is no package-lock.json)
```

If PowerShell refuses to run `.ps1` files ("running scripts is disabled on this system"), start the scripts like this instead of changing the machine policy:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\init-database.ps1
```

`pnpm` itself is a `.ps1` shim on some machines; use `pnpm.cmd` or `cmd /c pnpm ...` in that case.

## Step 2: Configure the environment and create the database

Open PowerShell in the repository root (the folder that contains `backend`, `frontend` and `database`):

```powershell
$env:LIFESIMULATOR_DB_URL      = "jdbc:postgresql://localhost:5432/<your_database>"
$env:LIFESIMULATOR_DB_USERNAME = "<your_database_user>"
$env:LIFESIMULATOR_DB_PASSWORD = "your_postgres_password"

.\scripts\init-database.ps1 -Database <your_database>
```

There is **no default database**: the application and `start-backend.ps1` refuse to start unless the URL and the user are set, and `init-database.ps1` refuses to run without `-Database`. `init-database.ps1` creates the database and applies `database/schema.sql`. For an existing database add `-UpgradeOnly` (see [DATABASE_SETUP.md](DATABASE_SETUP.md)).

Recovery secrets are optional in development (random in-memory values are generated). In production both `LIFESIMULATOR_RECOVERY_DECOY_SECRET` and `LIFESIMULATOR_RECOVERY_IDENTIFIER_SECRET` are mandatory, at least 32 characters each and different from each other; see `.env.example`.

## Step 3: Start the backend

In the same PowerShell window:

```powershell
.\scripts\start-backend.ps1
```

Check health in another terminal or browser: `http://localhost:8080/actuator/health` returns `{"status":"UP"}`.

## Step 4: Start the frontend

Open a second PowerShell window in the repository root:

```powershell
.\scripts\start-frontend.ps1
```

Open `http://localhost:5500`. The Vite dev server listens on all interfaces by default; set `$env:FIGMA_DEV_SERVER_HOST = 'localhost'` first if you do not want other machines on your network to reach it. The demo workspace works without the backend.

## Step 5: Run the automated tests (isolated test database)

Tests never use the variables above; they use a separate `*_test` database (see [docs/TESTING.md](docs/TESTING.md)). The reset script below **drops and recreates** that test database, so it must not hold anything you want to keep:

```powershell
.\scripts\reset-test-database.ps1          # creates / rebuilds life_simulator_test from schema.sql
cd backend
.\mvnw.cmd test                            # 686 @Test/@ParameterizedTest/@RepeatedTest methods across 65 *Tests.java classes (last full run on 2026-11-21 executed 807 parameterized/expanded cases across 62 suites; see docs/TESTING.md)
cd ..\frontend
pnpm typecheck; pnpm test; pnpm build      # static count: 18 Vitest test/live files with 234 it()/test() declarations (207 unit + 27 live), plus domain.test.mjs (0 it()/test() declarations); see docs/TESTING.md for recorded run history
```

## Alternative: Local Container Stack with Docker Compose

If you prefer isolated local containers instead of installing Java 25, PostgreSQL, and Node/pnpm directly on your host, use [docker-compose.yml](docker-compose.yml):

```powershell
$env:DOCKER_DB_PASSWORD = "<strong_local_password>"
docker compose up --build
```

- **Frontend (Nginx + API reverse proxy):** `http://localhost:3000` (binds `127.0.0.1:3000 -> 80`, proxies `/api/` to `backend:8080`)
- **Backend API & Health:** `http://localhost:8080/actuator/health`
- **Isolated PostgreSQL 17 container:** `127.0.0.1:5433` (initializes `life_simulator_docker` from `./database/schema.sql:ro` in Docker volume `ls_docker_pgdata`; does not touch host PostgreSQL on port `5432`)

See [docs/OPERATIONS.md](docs/OPERATIONS.md) for container environment options and reverse-proxy settings.

You do **not** need to set `LIFESIMULATOR_DB_URL` for the tests: it is ignored on purpose. Use `LIFESIMULATOR_TEST_DB_URL` only if your test database is not `life_simulator_test` on localhost.
