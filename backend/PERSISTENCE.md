# JPA Persistence

The PostgreSQL schema in `../database/schema.sql` is the authoritative contract. Hibernate runs with `ddl-auto: validate`: it does not create, update or delete schema objects, and a missing table or column stops the application at start-up.

## Entities and relationships

The `entity` package maps all **15** tables (one entity each): `User`, `UserProfile`, `UserPreferences`, `UserSecurityQuestion`, `PasswordResetToken`, `RecoveryRateLimit`, `LifeGoal`, `GoalMilestone`, `GoalDependency`, `ScheduleEvent`, `IncomeEntry`, `ExpenseEntry`, `WhatIfScenario`, `ScenarioModification`, `AuditLog`.

* `UserProfile` and `UserPreferences` use shared primary keys with `@MapsId`.
* User-owned records use lazy, unidirectional `ManyToOne` associations to `User`; `ScenarioModification` references `WhatIfScenario`; `GoalMilestone` and `GoalDependency` reference `LifeGoal`.
* `AuditLog.user` is nullable, matching `ON DELETE SET NULL`, so audit history survives account deletion without personal data.
* `WhatIfScenario.modifications` is an inverse (`mappedBy`) collection with **no cascade and no orphan removal**; deletion of children relies on the database `ON DELETE CASCADE`. Consequently a scenario must be deleted **without** loading its children (`WhatIfScenarioService.delete` loads it through the locking query, which has no fetch join). Loading the children first made Hibernate fail at flush with `TransientPropertyValueException` (a 500) before this was fixed.
* There is no `@Version`; concurrent writers are serialized with pessimistic locks (`findByIdForUpdate`-style queries on users, goals, scenarios and recovery rate-limit rows).

Repositories: one Spring Data interface per table, with owner-scoped finders and a few locking / fetch-join queries.

## Transactions

Services carry the transactions (`@Transactional`, `readOnly = true` for reads); controllers do not. Open-in-view is off, so a controller may only read data a service already loaded (for example, scenario responses are built from a collection the service initialised explicitly).

## PostgreSQL-specific mappings

`audit_logs.metadata` uses Jackson `JsonNode` with `@JdbcTypeCode(SqlTypes.JSON)` and a `jsonb` column definition; `audit_logs.ip_address` uses `InetAddress` with `SqlTypes.INET`. Numeric columns use `BigDecimal`, UUIDs use `UUID`, `timestamptz` uses `Instant`, `date` uses `LocalDate`, `time` uses `LocalTime`.

Three text columns (`life_goals.description`, `users.password_hash`, `user_security_questions.answer_hash`) are `text` in the database but carry no `columnDefinition` in the entity (Hibernate infers `varchar(255)`). `validate` compares column types, not lengths, so start-up passes and nothing is truncated; the annotation would only matter if schema generation were ever enabled.

## Application API

The complete endpoint list is in [../docs/API_CONTRACTS.md](../docs/API_CONTRACTS.md); module and data-flow descriptions are in [../docs/ARCHITECTURE.md](../docs/ARCHITECTURE.md) and [../docs/DATA_FLOW.md](../docs/DATA_FLOW.md).

## Testing

The database-backed tests run against a dedicated `*_test` database, never the application database, and clean up through the public API. See [../docs/TESTING.md](../docs/TESTING.md). Hibernate validation of all 15 entities against a database built from `schema.sql` is exercised by `LifeSimulatorApplicationTests` on every full run.
