# Life Simulator — Structure Steering

## Architecture overview

Life Simulator is a **modular monolith** with a clean frontend/backend separation. There is no shared code between layers. Communication is over HTTP.

```
Life-Simulator/
├── backend/          Spring Boot application (Maven)
├── frontend/         Vanilla JS SPA (static files, no build step)
├── database/         PostgreSQL schema and documentation
└── .kiro/            Kiro IDE configuration (steering, specs, hooks)
```

## Backend package structure

Root: `com.novaris.lifesimulator`

```
com.novaris.lifesimulator/
├── LifeSimulatorApplication.java        Main class (@SpringBootApplication)
├── config/
│   └── SecurityConfig.java              Spring Security configuration
├── controller/                          REST endpoints
├── service/                             Business logic
├── security/                            Authentication and user context
├── entity/                              JPA entities (one per DB table)
├── repository/                          Spring Data JPA repositories
├── dto/                                 Request/response records
└── exception/                           Exception handlers
```

All controllers under `/api/v1`:
- `AuthController` — `/auth/register`, `/auth/login`, `/auth/csrf`, `/auth/logout`
- `UserController` — `/users/me`, `/users/me/preferences`
- `LifeGoalController` — `/goals`
- `IncomeController` — `/income`
- `ExpenseController` — `/expenses`
- `BudgetController` — `/budget/summary`

## Database flow

```
Controller → Service → Repository → JPA/Hibernate → PostgreSQL
```

- Controllers delegate to services.
- Services enforce ownership and business rules.
- Repositories are simple Spring Data interfaces.
- Entities use `@UuidGenerator(style=RANDOM)` and `@CreationTimestamp`/`@UpdateTimestamp`.
- `ddl-auto: validate` — Hibernate validates schema but never creates or alters it.

## Frontend/backend separation

- **Frontend:** Single `index.html` with 7 pages as `<section>` elements. Vanilla JS with no modules or build step.
- **Backend:** Spring Boot 4.0.9, Java 25, PostgreSQL.
- No shared code. No API client code generation.

## Naming conventions

- Entity fields: `snake_case` in database, `camelCase` in Java.
- Controller methods: `camelCase`.
- DTOs: Java `record` types with Bean Validation annotations.
- Tests: `CamelCaseTest.java` with methods `snake_case_with_underscores`.

## Module boundaries

- **No dependency injection across layers** — services depend on repositories, controllers depend on services.
- **Ownership is enforced** — every service method filters by `currentUser.requireUserId()`.
- **Errors are RFC 9457 `ProblemDetail`** — `GlobalExceptionHandler` maps exceptions to structured JSON responses.
