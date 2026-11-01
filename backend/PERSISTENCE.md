# JPA Persistence

The PostgreSQL schema in `../database/schema.sql` is the authoritative
contract. Hibernate runs with `ddl-auto: validate`; it does not create,
update, or delete schema objects.

## Entities and relationships

The `entity` package maps all eleven tables. `UserProfile` and
`UserPreferences` use shared primary keys with `@MapsId`. User-owned records
use lazy, unidirectional `ManyToOne` associations to `User`. Scenario
modifications reference `WhatIfScenario`, and `AuditLog.user` is nullable to
preserve the schema's `ON DELETE SET NULL` behavior. No broad cascades or
orphan removal are configured.

The `repository` package contains one `JpaRepository` per table and only
schema-supported lookup methods, including owner-scoped queries.

## Application API status

The backend includes session-based Spring Security authentication and `/api/v1`
endpoints for registration, login, logout, the authenticated user's
profile/preferences, and ownership-scoped life-goal CRUD. The session cookie is
HTTP-only and is sent by the frontend API client using `credentials: include`;
access tokens are not stored in browser storage.

Schedule, financial entries, dashboard/conflict calculations, scenario
calculation, password recovery, and security-question recovery remain deferred
until their service and endpoint contracts are implemented. The frontend's
existing demo state remains available and is not silently discarded.

## PostgreSQL-specific mappings

`audit_logs.metadata` uses Jackson `JsonNode` with
`@JdbcTypeCode(SqlTypes.JSON)` and an explicit `jsonb` column definition.
`audit_logs.ip_address` uses `InetAddress` with
`@JdbcTypeCode(SqlTypes.INET)`. Numeric columns use `BigDecimal`, UUIDs use
`UUID`, `timestamptz` uses `Instant`, `date` uses `LocalDate`, and `time` uses
`LocalTime`.

## Testing

Run the PostgreSQL-backed tests from `backend`:

```powershell
.\mvnw.cmd test
```

The test process must have the existing `LIFESIMULATOR_DB_URL`,
`LIFESIMULATOR_DB_USERNAME`, and `LIFESIMULATOR_DB_PASSWORD` environment
variables available. Tests use transactions and rollback to isolate records;
they do not create or modify the schema.
