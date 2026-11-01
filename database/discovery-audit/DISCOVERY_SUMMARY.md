# Life Simulator data discovery summary

## Scope and evidence

This audit is based on every file currently present in the project. All 9 files were inspectable:

| Area | Files |
|---|---:|
| Frontend | `frontend/index.html`, `frontend/js/app.js`, `frontend/css/style.css` |
| Database design | `database/schema.sql`, `DATABASE_DESIGN_REPORT.md`, `DATA_DICTIONARY.md`, `ER_DIAGRAM.md`, `API_MAPPING.md` |
| Project documentation | `README.md` |

No backend source, build manifest, environment file, JSON data file, test file, migration runner, or database connection implementation was found.

## Findings

- **Active data sources:** one in-memory JavaScript object and browser `localStorage`.
- **LocalStorage keys:** 7 distinct keys: `life-simulator`, `life-simulator-personal-data`, `life-simulator-personal-account`, `life-simulator-demo-session`, `life-simulator-session-mode`, `life-simulator-onboarding-mode`, plus the four storage keys used by reset/log-out paths are included in that count only once.
- **SessionStorage, IndexedDB, cookies:** no usage found.
- **External APIs:** `API_CONFIG.baseUrl` is declared as `http://localhost:8080/api`, but no request is made.
- **Runtime database:** none.
- **Proposed schema:** PostgreSQL DDL only; 11 proposed tables, never executed by this project.
- **Core persisted entities:** goals, commitments, income entries, expense entries, settings, and a frontend account object.
- **Derived entities:** totals, conflicts, dashboard metrics, and What If results.
- **Security-critical issue:** sign-up stores the submitted plaintext password in `life-simulator-personal-account`. This must never be migrated to a backend.

## Readiness assessment

The frontend data model is sufficiently understood to begin backend requirements refinement, but not to safely implement Spring Boot without decisions about ownership/workspaces, recurrence and time zones, money semantics, scenario persistence, progress semantics, deletion, and authentication migration. The existing PostgreSQL proposal is a useful design baseline, not evidence of an installed or populated database.

The complete evidence, field inventory, schema comparison, flow diagrams, and security findings are in the companion reports in this directory.
