# Life Simulator — Technology Steering

## Versions in use

| Component | Technology | Version |
|-----------|-----------|---------|
| Backend language | Java | 25.0.2 (LTS) |
| Backend framework | Spring Boot | 4.0.9 |
| Build tool | Apache Maven (via wrapper) | 3.10.0 |
| Persistence | Spring Data JPA / Hibernate | (managed by Spring Boot 4.0.9) |
| Database | PostgreSQL | 15+ (any version supporting pgcrypto) |
| Security | Spring Security | 7.x (managed by Spring Boot 4.0.9) |
| Validation | Jakarta Bean Validation | (managed by Spring Boot) |
| Serialization | Jackson | (managed by Spring Boot) |
| Boilerplate reduction | Lombok | (annotation processing only) |
| Frontend | Vanilla JavaScript (ES5 IIFE) | No build toolchain |

## Backend structure

- Package root: `com.novaris.lifesimulator`
- Entry point: `LifeSimulatorApplication`
- No microservices. Single deployable JAR.
- `ddl-auto: validate` — Hibernate validates schema on startup; it does not create or alter tables.
- `open-in-view: false` — Lazy loading is disabled at the web layer.
- No Flyway or Liquibase. Schema migrations are manual SQL.

## Database

- Engine: PostgreSQL with the `pgcrypto` extension.
- Primary keys: UUID (`gen_random_uuid()`).
- All timestamps: `timestamptz` (UTC-aware).
- Enum-like columns use `CHECK` constraints (not PostgreSQL enum types).
- `database/schema.sql` is the authoritative schema. Do not alter it without a corresponding migration plan.
- 11 tables: `users`, `user_profiles`, `user_preferences`, `life_goals`, `schedule_events`, `income_entries`, `expense_entries`, `what_if_scenarios`, `scenario_modifications`, `user_security_questions`, `audit_logs`.

## Security principles

These are non-negotiable.

1. **Session-based authentication.** HTTP session with `JSESSIONID` (HttpOnly, SameSite=Lax). Session timeout: 30 minutes. No JWT.
2. **CSRF protection.** `CookieCsrfTokenRepository` with `httpOnly=false` so the JavaScript client can read `XSRF-TOKEN` and send it in the `X-XSRF-TOKEN` request header.
3. **SPA CSRF handler.** A custom `SpaCsrfTokenRequestHandler` resolves the token from the `X-XSRF-TOKEN` header (plain) or form field (XOR-masked).
4. **BCrypt password hashing.** Passwords are never stored or logged in plain text.
5. **Ownership enforcement.** Every data-access method verifies that the authenticated user owns the requested resource.
6. **CORS locked to local origins.** Production deployment requires updating `SecurityConfig.corsConfigurationSource()`.

## Testing approach

- **Integration tests** (`@SpringBootTest` + `@AutoConfigureMockMvc`) are the primary test style.
- **No H2 or Testcontainers** are configured. Tests require a live PostgreSQL instance at `localhost:5432/life_simulator`.
- Test credentials are provided via environment variables: `LIFESIMULATOR_DB_URL`, `LIFESIMULATOR_DB_USERNAME`, `LIFESIMULATOR_DB_PASSWORD`.
- Use `SecurityMockMvcRequestPostProcessors.csrf()` in tests to inject a valid CSRF token.

## Running the project

```powershell
# From the backend directory
.\mvnw.cmd compile        # compile only
.\mvnw.cmd test           # compile and run all tests (requires PostgreSQL)

# Serve the frontend from any static file server on port 5500
```

Environment variables:
```
LIFESIMULATOR_DB_URL=jdbc:postgresql://localhost:5432/life_simulator
LIFESIMULATOR_DB_USERNAME=postgres
LIFESIMULATOR_DB_PASSWORD=<your password>
LIFESIMULATOR_SESSION_COOKIE_SECURE=false   # set true in production (HTTPS)
```
