# Life Simulator

**Frankenstein: Where AI Reasoning Meets Deterministic Life Simulation.**

Life Simulator is a full-stack decision-support and personal planning application that brings together deterministic time/budget/goal simulation, scenario analysis, and dual-prompt AI assistance (`LifeSimulatorAgent`). It surfaces real resource conflicts, models "what-if" tradeoffs before committing in real life, and tracks multi-provider AI extraction against a persistent decision record where deterministic Java rules calculate every figure.

### Core Capabilities

- **Account & Security Architecture**: BCrypt password and security-question hashing, stateful HTTP sessions, CSRF double-submit protection (`CookieCsrfTokenRepository` + `SpaCsrfTokenRequestHandler`), AES-256-GCM at-rest encryption for user-stored AI provider keys, hard cascade account deletion, and audit logging.
- **Time, Budget & Goal Management**: CRUD for goals (priorities, statuses, milestones, cycle-safe dependencies), weekly schedule commitments, income/expense tracking with `52/12` weekly-to-monthly normalization, and seven server-authoritative conflict detection rules.
- **What-If & Deterministic Decision Engine**: Real-time evaluation of up to five scenario overrides, plus a shared deterministic engine (`SimulationEngine`, `TrajectoryProjector`, `RiskAnalyzer`, `GoalPrioritizer`, `DecisionScorer`) supporting up to 60-month projections, risk sampling, and 8-criterion weighted comparisons.
- **LifeSimulatorAgent & Persistent Decision Input**: Dual-prompt extraction + response flow that records typed user facts with provenance, version history, and conflict resolution (`KNOWN`, `UNKNOWN`, `NOT_APPLICABLE`) while never allowing an LLM to invent calculated outputs (**AI proposes, rules decide**). Supports System AI (OpenRouter fixed free model default, Gemini, LM Studio, OpenAI-compatible) and per-user BYOK providers.
- **Offline Demo vs. Server-Backed Personal Workspaces**: Offline `localStorage` demo mode for core planning (and optional browser-side custom AI or rule-based local assistant) alongside full PostgreSQL-backed personal accounts, decision records, and printable HTML/CSV/JSON reports.

## Features

### Implemented

- **Accounts**: registration with three security questions, login, logout, change password, password recovery (security questions, lock-out and rate limiting), account deletion (removes everything the user owns and ends all their sessions). BCrypt hashing, server-side sessions, CSRF protection.
- **Profile and preferences**: name, planning focus, theme, language, notifications, weekly capacity hours, savings target.
- **Life goals**: CRUD with priority, status, target date, weekly hours, estimated budget, progress; milestones (drive progress) and dependencies (cycle-safe).
- **Schedule**: weekly commitments with recurrence, fixed or flexible, status.
- **Budget**: income and expense entries (monthly or weekly, weekly converted with 52/12), authoritative monthly summary with categories, trends and utilization.
- **Conflict detection**: seven rules (time deficit, competing priorities, budget constraint, goal budget, past deadline, goal dependency, schedule overlap). The server is authoritative.
- **What If? scenarios**: evaluate up to five overridden values against the stored plan without changing anything; save scenarios (name and values saved together in one transaction).
- **Assistant parser** (`/assistant`): a deterministic text parser that drafts goals, events and scenarios and answers questions from your data. It never calls an AI service.
- **LifeSimulatorAgent** (personal accounts): every message you write is read twice, by a structured extraction into a **persistent decision input** (a typed record of what you told it, with where each figure came from, a history, conflicts to decide and an editable table) and by a reply written from that record. **Analyze now** calculates from the latest decision input, never from the last message, runs a partial analysis when something is unknown (a missing figure is shown as unknown, never as 0) and marks a stored analysis outdated when its inputs change. **AI proposes, rules decide**: a model never writes data directly, never runs code, and never supplies a result number. Design: [docs/AGENT_ARCHITECTURE.md](docs/AGENT_ARCHITECTURE.md) and [docs/DECISION_INPUT.md](docs/DECISION_INPUT.md).
- **AI providers**: **System AI** (OpenRouter with one fixed free model by default; also Gemini, LM Studio and OpenAI-compatible servers) and **My Custom AI** (your own provider). Switching between them keeps the same conversation and decision input. API keys are encrypted at rest and write-only. Without a provider everything except the conversation and AI-worded text still works.
- **Decision Lab and engine**: one deterministic engine for an individual, a company or a digital platform: what-if scenarios, month-by-month trajectory, risk and sensitivity, goal prioritisation and multi-criteria comparison.
- **Decisions and reports**: numbered analysis versions, the chosen alternative, recorded outcomes and the accuracy of past plans; JSON, CSV and print-ready HTML reports.
- **Audit log**: security and account events.
- **Demo workspace**: the original app works offline with data in `localStorage`. In the demo the Agent and the Decision Lab run locally: the built-in replies come from a rule-based parser and are labelled "no AI model"; a personal Custom AI entered in the demo AI settings is called from the browser and is named in every reply. Decisions and Companies & Platforms need a personal account and say so in the demo.

### Not implemented or not verified

- Brute-force rate limiting of **login** (password recovery is rate limited).
- Comparison criteria written as formulas by the user (the comparison weighs a catalog of eight exact metrics). A server-side PDF (the HTML report is print-ready).
- A long Agent conversation against a **real** AI provider has not been verified: the automated Agent tests use a scripted provider, and the real OpenRouter model was exercised with one chat reply, one structured extraction through the real prompts and parser, an invalid key and an unknown model. The shared free tier allows about 50 requests a day. See [docs/AI_PLATFORM_VERIFICATION_REPORT.md](docs/AI_PLATFORM_VERIFICATION_REPORT.md), [docs/TESTING.md](docs/TESTING.md) and [docs/ROADMAP.md](docs/ROADMAP.md).

## Architecture

A **modular monolith**: one Spring Boot application, one PostgreSQL database, one React single-page app, talking over REST. See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

```text
Life-Simulator/
├── backend/              Spring Boot 4.0.9 / Java 25 application (Maven wrapper, Dockerfile)
├── frontend/             React 19 + TypeScript + Vite 8 + Tailwind 4 (pnpm, Dockerfile, nginx.conf)
├── database/             schema.sql (32 tables), migrations/ (001..008), reference docs
├── docs/                 Engineering documentation (architecture, API, business rules, testing, operations, roadmap)
├── scripts/              Database, local dev, schema-equivalence, smoke, full-stack, and AI diagnostic scripts
├── docker-compose.yml    Isolated local PostgreSQL 17, Spring Boot backend, and Nginx frontend containers
├── .env.example          Environment variable template (for local PowerShell exports; not read automatically by Spring)
└── .kiro/                Kiro IDE configuration (specs, steering, hooks)
```

| Component | Technology |
|---|---|
| Backend | Java 25, Spring Boot 4.0.9, Spring Security 7, Spring Data JPA (Hibernate 7, 32 entities), Maven wrapper |
| Frontend | React 19, TypeScript 5.9, Vite 8.3, Tailwind CSS 4, Vitest 4.1, pnpm |
| Database | PostgreSQL 18 (15+ supported; Docker Compose uses `postgres:17-alpine`), `pgcrypto`, 32 tables (migration `008_agent_lifecycle.sql` adds `agent_tasks`) |

## Development Tools & Workflow

- **Kiro IDE (Primary Development Environment)**: Used throughout the entire project lifecycle for main implementation, backend and frontend code development, AI platform and deterministic engine work, refinements, testing, and build verification (with specs, steering, and hooks in `.kiro/`).
- **VS Code & IntelliJ IDEA (Initial Preparation Phase Only)**: Used only during initial project preparation to explore, organize, refine structure, and perform preliminary file adjustments before primary development continued in Kiro IDE.
- **Figma (Complementary UI/UX Design Tool)**: Used solely for UI/UX design and visual exploration — not for backend logic, business calculations, or testing.

## Documentation

| Document | Contents |
|---|---|
| [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) | Modules, packages, runtime view, personal vs demo mode |
| [docs/BUSINESS_LOGIC.md](docs/BUSINESS_LOGIC.md) | Every calculation and rule, its single implementation, validation and tests |
| [docs/API_CONTRACTS.md](docs/API_CONTRACTS.md) | Endpoints, DTOs, error catalog |
| [docs/DATA_FLOW.md](docs/DATA_FLOW.md) | How the important operations move through the system |
| [docs/EXTENSION_POINTS.md](docs/EXTENSION_POINTS.md) | Where future features attach |
| [docs/TESTING.md](docs/TESTING.md) | How to run and read every test suite; the test-database rules |
| [docs/DECISIONS.md](docs/DECISIONS.md) | Architecture decision records |
| [docs/OPERATIONS.md](docs/OPERATIONS.md) | Starting, configuring and running the application |
| [docs/ROADMAP.md](docs/ROADMAP.md) | Implementation roadmap for the nine approved future capabilities |
| [docs/ENGINEERING_REPORT.md](docs/ENGINEERING_REPORT.md) | Audit findings, fixes, verification results |
| [docs/DECISION_INPUT.md](docs/DECISION_INPUT.md) | The decision input: the two prompts, the record, the extraction lifecycle, write rules, continuity, Analyze now, what unknown does to the engine |
| [docs/FINAL_ENGINEERING_STATUS.md](docs/FINAL_ENGINEERING_STATUS.md) | **Start here for the current status**: architecture as it is, the nine capabilities classified from code and evidence, test inventory, security and reliability assessment, prioritised defects, completion estimate, verdict |
| [docs/AI_PLATFORM_VERIFICATION_REPORT.md](docs/AI_PLATFORM_VERIFICATION_REPORT.md) | Final report of the OpenRouter, dual-prompt, Decision Input and null-handling work: what is verified, how, and what is not |
| [docs/AGENT_VERIFICATION_REPORT.md](docs/AGENT_VERIFICATION_REPORT.md) | Report of the first Agent platform delivery (superseded where the newer report differs) |
| [DATABASE_SETUP.md](DATABASE_SETUP.md), [LOCAL_SETUP.md](LOCAL_SETUP.md), [SECURITY.md](SECURITY.md) | Setup and security notes |

## Getting started

### Option A: Windows Local Setup

Step-by-step Windows instructions: [LOCAL_SETUP.md](LOCAL_SETUP.md). Short version:

```powershell
# 1. Database (new): schema.sql is applied by the script
$env:LIFESIMULATOR_DB_PASSWORD = '<postgres password>'
.\scripts\init-database.ps1 -Database <your_database>

# 2. Backend (http://localhost:8080)
.\scripts\start-backend.ps1

# 3. Frontend (http://localhost:5500; the backend allows this origin)
.\scripts\start-frontend.ps1
```

### Option B: Docker Compose (Isolated Local Containers)

Runs an isolated PostgreSQL 17 container (`127.0.0.1:5433`), Spring Boot backend (`127.0.0.1:8080`), and Nginx frontend (`127.0.0.1:3000`, proxying `/api/` to `backend:8080`) without touching host PostgreSQL on `5432`:

```powershell
$env:DOCKER_DB_PASSWORD = '<strong_local_password>'
docker compose up --build
```

- Open `http://localhost:3000` in your browser.
- `./database/schema.sql` is mounted read-only (`:ro`) to initialize `life_simulator_docker` on first startup.

Configuration (environment variables; defaults in `backend/src/main/resources/application.yaml` and `docker-compose.yml`):

| Variable | Default | Notes |
|---|---|---|
| `LIFESIMULATOR_DB_URL` | **none (required)** | The application will not start without it; there is deliberately no default database |
| `LIFESIMULATOR_DB_USERNAME` | **none (required)** | |
| `LIFESIMULATOR_DB_PASSWORD` | empty | |
| `LIFESIMULATOR_DB_POOL_MAX` | 12 | |
| `DOCKER_DB_PASSWORD` | **none (required for Compose)** | Enforced via `:?` in `docker-compose.yml` for the isolated `db` and `backend` containers |
| `SERVER_PORT` | 8080 | |
| `LIFESIMULATOR_SESSION_COOKIE_SECURE` | `false` | `true` behind HTTPS |
| `LIFESIMULATOR_CORS_ALLOWED_ORIGINS` | empty | Extra comma-separated exact browser origins (no wildcards); local dev origins are always allowed |
| `LIFESIMULATOR_FORWARD_HEADERS_STRATEGY` | `none` (`framework` in Compose) | Set `framework` only behind a trusted reverse proxy (e.g., Nginx) |
| `LIFESIMULATOR_RECOVERY_DECOY_SECRET`, `LIFESIMULATOR_RECOVERY_IDENTIFIER_SECRET` | random in dev | **Required in production** (profile `prod`/`production` or `lifesimulator.production=true`): at least 32 characters each, and different |
| `LIFESIMULATOR_RECOVERY_*` (max attempts, lock-out, window, IP limit, cleanup) | see `application.yaml` | |
| `LIFESIMULATOR_AI_PROVIDER` (`openrouter`, `gemini`, `lm-studio`, `openai-compatible`), `_BASE_URL`, `_MODEL`, `_API_KEY`, `GEMINI_API_KEY` | blank (`openrouter` if `OPENROUTER_API_KEY` set, else `gemini`) | Platform AI provider for the Agent. Optional. See `.env.example` and [docs/OPERATIONS.md](docs/OPERATIONS.md) |
| `OPENROUTER_API_KEY`, `OPENROUTER_MODEL` (`nvidia/nemotron-3.5-lightning:free`), `OPENROUTER_BASE_URL`, `OPENROUTER_TIMEOUT_SECONDS` (300) | blank key / fixed model defaults | System OpenRouter settings; router IDs like `openrouter/*` are rejected |
| `LIFESIMULATOR_SECRET_KEY` | empty | Base64 of 32 random bytes. Needed to **store** API keys entered in the app (AES-256-GCM); without it such keys are refused, never kept in clear text |
| `LIFESIMULATOR_AI_ADMIN_EMAILS` | empty | Comma-separated administrators who may change the platform provider |
| `VITE_LIFE_SIMULATOR_API_BASE_URL` (frontend) | `http://localhost:8080/api/v1` (`/api/v1` in Docker build) | |

The full template is `.env.example` (it is a template for PowerShell `$env:` exports; Spring does not read a `.env` file).

## Tests

```powershell
.\scripts\reset-test-database.ps1        # creates / rebuilds life_simulator_test (tests never use life_simulator)
cd backend;  .\mvnw.cmd test             # 686 static @Test/@ParameterizedTest/@RepeatedTest annotations in 65 *Tests.java classes (77 Java test files)
cd ..\frontend; pnpm typecheck; pnpm test; pnpm build   # static count: 18 Vitest test/live files with 234 it()/test() declarations (207 unit + 27 live), plus domain.test.mjs (0 it()/test() declarations)
cd ..; .\scripts\run-browser-smoke.ps1   # headless Chrome/Edge, demo workspace, all pages (no backend)
.\scripts\run-fullstack-test.ps1 -ResetDatabase   # real backend on a *_test database + real frontend client
```

Historical full-suite verification recorded in [docs/TESTING.md](docs/TESTING.md) (`2026-11-21` on `ls_repair_verify_test`): backend executed `807` test runs across `62` suites (`0` failures, `0` errors, `6` skipped live provider tests; parameterized tests expand annotations at runtime), and frontend executed `219` Vitest unit tests (`14` files) plus `424 / 424` contract assertions (`tests/domain.test.mjs`). Static declaration counts (`234` frontend `it()`/`test()` declarations = `207` unit + `27` live; `686` backend annotations) are distinct from those historical executed runs, and no test suites were re-executed during this documentation update.

Details, suite descriptions and the database safeguards: [docs/TESTING.md](docs/TESTING.md).

## Calculation rules (summary)

One definition per figure, shared by Overview, Schedule, Life Map, Conflict Center, What If? and the assistant. Hours and money are exact to two decimals (`BigDecimal`, `HALF_UP`); nothing is truncated, floored or passed through floating point. The full catalog is [docs/BUSINESS_LOGIC.md](docs/BUSINESS_LOGIC.md).

| Figure | Rule |
|---|---|
| Committed hours | sum of `minutes / 60 x factor` over events that are not `CANCELLED` (WEEKLY 1, BIWEEKLY 1/2, MONTHLY 12/52, ONCE 0) |
| Available hours | `max(0, capacity - committed)` |
| Required hours | goals not `COMPLETED` (`ON_HOLD` counts) |
| Weekly balance | `available - required`; `TIME_DEFICIT` exactly when required > available |
| Monthly amount | WEEKLY entries `x 52/12`, rounded per entry; balance = income - expenses |
| Savings gap | `balance - savings target`; `BUDGET_CONSTRAINT` when negative |
| Goal funding | total budget of `PLANNING` / `IN_PROGRESS` goals vs. one month of balance (approved rule) |

In personal mode the backend computes all of this and the frontend only displays it: if the server cannot answer, the pages show a dash rather than local numbers. The offline demo workspace uses `frontend/src/lib/calc.ts`, which implements the same rules and is held to the backend by shared golden vectors.

## Production notes

1. `LIFESIMULATOR_SESSION_COOKIE_SECURE=true` and HTTPS.
2. Configure allowed browser origins via `LIFESIMULATOR_CORS_ALLOWED_ORIGINS` (comma-separated exact origins, read by `SecurityConfig` via `lifesimulator.cors.allowed-origins`; local development origins remain built in).
3. Set `LIFESIMULATOR_FORWARD_HEADERS_STRATEGY=framework` only behind a trusted reverse proxy that overwrites `X-Forwarded-*` headers (left as `none` for direct exposure; defaults to `framework` in `docker-compose.yml` behind Nginx).
4. Set both recovery secrets (see above).
5. Build: `cd backend; .\mvnw.cmd clean package` (add `-DskipTests` only if the test database is not available), then `java -jar target/life-simulator-0.0.1-SNAPSHOT.jar`; frontend: `cd frontend; pnpm build` and serve `dist/` (or use `docker-compose.yml`).
6. Login is not rate limited; put a gateway or add a limiter before exposing it publicly.

See [docs/OPERATIONS.md](docs/OPERATIONS.md) for details and known limitations.

## License

MIT License

## Contributing & Author

Built for Kiroween 2026 by [@abdelrahmanabdelhafiz2-creator](https://github.com/abdelrahmanabdelhafiz2-creator). This is a hackathon project; for now, all changes are managed by the project owner.
