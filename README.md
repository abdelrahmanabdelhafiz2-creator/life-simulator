# Life Simulator

Life Simulator is a personal planning application that helps individuals align their time, budget, and goals into a coherent, actionable plan. It surfaces conflicts between commitments and goals and lets users simulate "what if" scenarios to explore feasible adjustments.

## Features

### Implemented

- **Authentication** — Registration, login, logout with BCrypt password hashing and session management.
- **User profile & preferences** — Full name, planning focus, theme (light/dark), language, capacity hours, savings target.
- **Life goals** — Full CRUD with priority, status, progress, target date, required hours, and estimated budget.
- **Budget tracking** — Income and expense entries with monthly/weekly frequency. Weekly entries normalized using 52/12.
- **Conflict detection** — Time deficits, budget constraints, past deadlines, overlapping fixed commitments.
- **What-If simulation** — Client-side scenario exploration.
- **Demo workspace** — Fully functional offline mode using localStorage.

### Not implemented

- Schedule events backend (entity exists, no service/controller)
- What-If scenarios backend (entity exists, no service/controller)
- Goals backend sync in personal mode (frontend manages localStorage-only)
- Password change, security questions, recovery (UI exists, backend not implemented)
- Audit logging (entity exists, no writer)
- Account deletion
- Brute-force rate limiting

## Architecture

**Modular Monolith:**
- Frontend: HTML, CSS, Vanilla JavaScript (no build toolchain)
- Backend: Java 25, Spring Boot 4.0.9, Maven
- Database: PostgreSQL
- Framework: Spring Data JPA (Hibernate), Spring Security

## Repository structure

```
Life-Simulator/
├── backend/          Spring Boot application
├── frontend/         Static HTML/CSS/JS
├── database/         PostgreSQL schema and documentation
└── .kiro/            Kiro IDE configuration (specs, steering)
```

## Technology stack

| Component | Technology | Version |
|-----------|-----------|---------|
| Backend | Java | 25.0.2 |
| Framework | Spring Boot | 4.0.9 |
| Build | Maven | 3.10.0 |
| Database | PostgreSQL | 15+ |
| Security | Spring Security | 7.x |

## Getting started

### Prerequisites

- Java 25.0.2 or later
- PostgreSQL 15+ with `pgcrypto` extension

### Database setup

1. Create a database: `CREATE DATABASE life_simulator;`
2. Run the schema: `psql -d life_simulator -f database/schema.sql`

### Backend

```powershell
cd backend
.\mvnw.cmd compile
.\mvnw.cmd test
```

Environment variables:
- `LIFESIMULATOR_DB_URL`
- `LIFESIMULATOR_DB_USERNAME`
- `LIFESIMULATOR_DB_PASSWORD`

### Frontend

Serve `frontend/` from a local web server (e.g., VS Code Live Server on port 5500).

## Running tests

```powershell
cd backend
.\mvnw.cmd test
```

Integration tests require a live PostgreSQL instance. See `database/schema.sql` for the schema.

## Configuration

The backend uses environment variables:

- `LIFESIMULATOR_DB_URL` (default: `jdbc:postgresql://localhost:5432/life_simulator`)
- `LIFESIMULATOR_DB_USERNAME` (default: `postgres`)
- `LIFESIMULATOR_DB_PASSWORD` (default: empty — must be set for real DB)
- `LIFESIMULATOR_SESSION_COOKIE_SECURE` (default: `false` — set to `true` in production with HTTPS)

## API documentation

All routes are under `/api/v1`:

- `POST /auth/register` — Register a new user
- `POST /auth/login` — Authenticate and start a session
- `GET /auth/csrf` — Bootstrap CSRF token (public)
- `POST /auth/logout` — Invalidate the session
- `GET/PUT /users/me` — Profile CRUD
- `GET/PUT /users/me/preferences` — Preferences CRUD
- `GET/POST/PUT/DELETE /goals` — Life goals CRUD
- `GET/POST/PUT/DELETE /income` — Income entries CRUD
- `GET/POST/PUT/DELETE /expenses` — Expense entries CRUD
- `GET /budget/summary` — Monthly budget summary

Authentication uses HTTP session cookies. All state-changing requests require CSRF protection.

## License

This project is not yet licensed. A license will be added for the Kiroween 2026 submission.

## Contributing

This is a hackathon project. For now, all changes are managed by the core team.
