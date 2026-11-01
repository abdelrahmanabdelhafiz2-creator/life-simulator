# Life Simulator

Life Simulator is a personal planning application that helps individuals align their time, budget, and goals into a coherent, actionable plan. It surfaces conflicts between commitments and goals and lets users simulate "what if" scenarios to explore feasible adjustments.

## Features

### Implemented

- **Authentication** — Registration, login, logout with BCrypt password hashing and session management.
- **User profile & preferences** — Full name, planning focus, theme (light/dark), language, capacity hours, savings target.
- **Life goals** — Full CRUD with priority, status, progress, target date, required hours, and estimated budget.
- **Budget tracking** — Income and expense entries with monthly/weekly frequency. Weekly entries normalized using 52/12.
- **Schedule events** — Create, read, update, delete schedule events with day, time, duration, and recurrence.
- **What-If scenarios** — Create and manage scenarios with modifications to simulate plan changes.
- **Conflict detection** — Time deficits, budget constraints, past deadlines, overlapping fixed commitments (backend authoritative).
- **What-If simulation** — Backend-driven scenario exploration with conflict analysis.
- **Password recovery** — Secure recovery flow with security questions.
- **Security questions** — Configure exactly three security questions per account.
- **Audit logging** — Track registration, login, logout, and other security events.
- **Demo workspace** — Fully functional offline mode using localStorage.

### Not implemented

- Account deletion (backend endpoint not implemented)
- Brute-force rate limiting (deferred to production)
- AI natural language understanding (requires provider API key)
- Frontend password change UI (backend endpoint exists, frontend integration pending)
- Frontend security question setup UI (backend endpoints exist, frontend integration pending)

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
- Maven 3.10.0+ (wrapper included)

### Database setup

1. Create a database: `CREATE DATABASE life_simulator;`
2. Run the schema: `psql -d life_simulator -f database/schema.sql`
3. Apply migration: `psql -d life_simulator -f database/migrations/001_add_password_reset_tokens.sql`
4. Enable extension: `psql -d life_simulator -c "CREATE EXTENSION IF NOT EXISTS pgcrypto;"`

### Backend

```powershell
cd backend

# Set environment variables
$env:LIFESIMULATOR_DB_URL="jdbc:postgresql://localhost:5432/life_simulator"
$env:LIFESIMULATOR_DB_USERNAME="postgres"
$env:LIFESIMULATOR_DB_PASSWORD="your_password"

# Compile
.\mvnw.cmd compile

# Run tests (requires PostgreSQL)
.\mvnw.cmd test

# Run application
.\mvnw.cmd spring-boot:run
```

Environment variables:
- `LIFESIMULATOR_DB_URL` (default: `jdbc:postgresql://localhost:5432/life_simulator`)
- `LIFESIMULATOR_DB_USERNAME` (default: `postgres`)
- `LIFESIMULATOR_DB_PASSWORD` (required for database access)
- `LIFESIMULATOR_SESSION_COOKIE_SECURE` (default: `false` — set to `true` in production with HTTPS)

### Frontend

Serve `frontend/` from a local web server (e.g., VS Code Live Server on port 5500).

```powershell
# Install Live Server extension in VS Code
# Right-click index.html → "Open with Live Server"
```

---

## Deployment

### Production Checklist

1. Set `LIFESIMULATOR_SESSION_COOKIE_SECURE=true`
2. Update CORS allowed origins in `SecurityConfig`
3. Configure HTTPS
4. Enable rate limiting (deferred to production)
5. Configure logging levels
6. Set up monitoring
7. Configure health checks

### Building for Production

```powershell
cd backend
.\mvnw.cmd clean package -DskipTests
java -jar target/life-simulator-0.0.1-SNAPSHOT.jar
```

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

### Authentication
- `POST /auth/register` — Register a new user
- `POST /auth/login` — Authenticate and start a session
- `GET /auth/csrf` — Bootstrap CSRF token (public)
- `POST /auth/logout` — Invalidate the session
- `POST /auth/change-password` — Change user password (requires authentication)

### User
- `GET /users/me` — Get profile
- `PUT /users/me` — Update profile
- `GET /users/me/preferences` — Get preferences
- `PUT /users/me/preferences` — Update preferences

### Goals
- `GET /goals` — List goals
- `GET /goals/{id}` — Get goal
- `POST /goals` — Create goal
- `PUT /goals/{id}` — Update goal
- `DELETE /goals/{id}` — Delete goal

### Budget
- `GET /income` — List income entries
- `GET /income/{id}` — Get income entry
- `POST /income` — Create income entry
- `PUT /income/{id}` — Update income entry
- `DELETE /income/{id}` — Delete income entry
- `GET /expenses` — List expense entries
- `GET /expenses/{id}` — Get expense entry
- `POST /expenses` — Create expense entry
- `PUT /expenses/{id}` — Update expense entry
- `DELETE /expenses/{id}` — Delete expense entry
- `GET /budget/summary` — Monthly budget summary

### Schedule
- `GET /schedule-events` — List schedule events
- `GET /schedule-events/{id}` — Get schedule event
- `POST /schedule-events` — Create schedule event
- `PUT /schedule-events/{id}` — Update schedule event
- `DELETE /schedule-events/{id}` — Delete schedule event

### What-If Scenarios
- `GET /scenarios` — List scenarios
- `GET /scenarios/{id}` — Get scenario
- `POST /scenarios` — Create scenario
- `PUT /scenarios/{id}` — Update scenario
- `DELETE /scenarios/{id}` — Delete scenario
- `POST /scenarios/{id}/modifications` — Add scenario modification
- `GET /scenarios/{id}/modifications` — Get scenario modifications

### Conflict Detection
- `GET /conflicts` — List conflicts
- `GET /conflicts?type={type}` — Filter conflicts by type
- `POST /conflicts/detect` — Detect conflicts with custom parameters

### Password Recovery
- `POST /auth/recovery/start` — Start recovery flow and get security questions
- `POST /auth/recovery/verify` — Verify security questions and get reset token
- `POST /auth/recovery/reset-password` — Reset password with valid token

### Security Questions
- `POST /security-questions` — Save security questions
- `GET /security-questions` — Get user's security questions

Authentication uses HTTP session cookies. All state-changing requests require CSRF protection.

## License

MIT License

## Contributing

This is a hackathon project. For now, all changes are managed by the core team.
