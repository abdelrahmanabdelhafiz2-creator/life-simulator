# LIFE SIMULATOR — LIFE SIMULATOR
# Database Design and Backend Architecture Report

**Status:** Design only. No backend, database, or frontend database simulation is implemented by this deliverable.  
**Evidence source:** `frontend/js/app.js`, `frontend/index.html`, and the current browser-tested frontend behavior.  
**Proposed target:** Spring Boot REST API backed by PostgreSQL.

## 1. Executive summary

The current frontend is a single-page application with one in-memory `data` object. It persists planning data as JSON in browser `localStorage`, using separate keys for the demo workspace and personal workspace. The persisted planning object contains:

```text
goals[]
commitments[]
income[]
expenses[]
settings
```

The frontend also stores a demo session marker, session mode, a frontend-only personal account object, and an onboarding mode marker. What If values are held in a separate in-memory `scenario` object and are deliberately not written to the original plan. Conflict records, dashboard metrics, monthly totals, available time, and upcoming deadlines are calculated at render time.

The proposed relational design preserves those boundaries:

* `users`, `user_profiles`, and `user_preferences` own account and preference data.
* `life_goals`, `schedule_events`, `income_entries`, and `expense_entries` own editable plan data.
* `what_if_scenarios` and `scenario_modifications` persist independently saved scenarios for the future backend, while calculations remain derived.
* Conflicts and dashboard totals are not stored as ordinary mutable facts.
* `user_security_questions` and `audit_logs` are backend security infrastructure; security-question recovery is the selected recovery design.
* Demo isolation is enforced by an owner identity and authorization rules; demo rows never become personal rows.

## 2. Confirmed requirements versus design recommendations

### 2.1 Confirmed by the existing frontend

| Area | Evidence and confirmed behavior |
|---|---|
| Goals | Create, edit, delete, display title, description, category, priority, target date, required weekly hours, estimated budget, status, and progress. |
| Schedule | Create, edit, delete, display title, day, start time, duration, recurrence, type/flexibility, and category. Duration is validated between 0.25 and 24 hours. |
| Budget | Create, edit, delete income and expense entries with title, amount, frequency, and category. Current frequencies are Monthly and Weekly. |
| Preferences | Theme, language, notifications, weekly capacity, savings target, display name, and email exist in the settings object. Theme, language, and notifications are edited in the UI. |
| Sessions | `life-simulator-demo-session` and `life-simulator-session-mode` distinguish active demo and personal frontend sessions. |
| Data isolation | Demo data uses `life-simulator`; personal planning data uses `life-simulator-personal-data`. |
| Authentication UI | Sign in, sign up, forgot password, reset-password, onboarding, logout, and typed `DELETE` confirmation exist, but are explicitly frontend-only. |
| What If | Available hours, monthly income, monthly expenses, and required goal hours can be changed independently without mutating the source plan. |
| Derived calculations | Monthly totals, available hours, goal hours, conflicts, snapshot metrics, and upcoming deadline are calculated from the current plan. |
| AI boundary | The assistant is a demo response only. No external AI request or secret is present. |

### 2.2 Recommended database decisions

| Decision | Rationale |
|---|---|
| Use UUID primary keys | Avoids predictable identifiers and supports distributed Spring Boot deployments. |
| Normalize account, profile, and preferences | Separates identity/security from user-editable profile and planning settings. |
| Use integer minutes for schedule duration | Avoids floating-point duration ambiguity while preserving the UI's quarter-hour validation. |
| Store money as `numeric(12,2)` | Prevents binary floating-point rounding in financial records. |
| Store category as text initially | The frontend has no category CRUD, category IDs, or category metadata. A lookup table would be premature. |
| Keep conflicts derived | Conflict output is deterministic from goals, schedule, budget, and preferences; persisting it would create stale-data risk. |
| Persist saved What If scenarios separately | The current scenario is temporary, but the stated future requirement calls for independent scenarios. |
| Hash security answers | Security questions are verified by the backend; plaintext answers must never be stored or returned. |
| Add audit logs for security events | Recommended for sign-in, reset, deletion, and ownership-sensitive changes, but not a current frontend entity. |

### 2.3 Assumptions requiring confirmation

1. Whether a demo workspace should be represented by a database `users` row or remain entirely ephemeral in a cache/session store.
2. Whether an email may be changed after registration and whether email verification is required.
3. Whether a user may own multiple plans/workspaces. The frontend currently has one plan per session.
4. Whether `day` is always a weekly day or should support calendar dates and time zones.
5. The supported recurrence vocabulary beyond the current default `Weekly`.
6. Whether income and expenses are recurring planning entries only, or eventually require transaction history.
7. Whether goal progress is manually edited, milestone-derived, or both. The current edit form preserves progress but does not expose a progress field.
8. Whether savings target is a monthly amount, a percentage, or another rule. The current code treats it as a numeric monthly threshold.
9. Whether What If scenarios should be saved by users, shared, versioned, or simply calculated on demand.
10. Whether notifications require an event/delivery model. Current frontend behavior stores only an enabled/disabled preference.
11. Whether account deletion is immediate, soft deletion, or an asynchronous compliance workflow.
12. The approved security-question catalog, answer normalization policy, and exact recovery rate limits.

## 3. Data requirements classification

| Frontend data | Classification | Persist? | Proposed storage |
|---|---|---:|---|
| Account email and password credential | Permanent user data | Yes, backend only | `users` (`password_hash`, never plaintext) |
| Full name and planning focus | Permanent user/profile data | Yes | `user_profiles` |
| Theme, language, notifications | User preferences | Yes | `user_preferences` |
| Weekly capacity and savings target | Plan preferences | Yes | `user_preferences` |
| Goals and their editable fields | Permanent user-owned plan data | Yes | `life_goals` |
| Commitments and recurrence | Permanent user-owned plan data | Yes | `schedule_events` |
| Income entries | Permanent user-owned plan data | Yes | `income_entries` |
| Expense entries | Permanent user-owned plan data | Yes | `expense_entries` |
| `life-simulator-demo-session` marker | Temporary session data | No in PostgreSQL by default | Spring session/token or cache |
| `life-simulator-session-mode` | Temporary session data | No as plan data | Authenticated principal/session |
| Demo workspace rows | Demo workspace data | Optional | Same owned tables with `users.account_type = DEMO`, or ephemeral storage |
| `scenario` object | Scenario-specific temporary data | Not in current UI | Request-local calculation; saved future scenarios use scenario tables |
| Scenario modifications | Scenario-specific data | Optional future feature | `what_if_scenarios`, `scenario_modifications` |
| Conflict list | Calculated/derived data | No | Calculate in service layer |
| Dashboard snapshot metrics | Calculated/derived data | No | Calculate in query/service layer; cache only if measured necessary |
| Security questions | Exactly three hashed-answer records for Personal Accounts | Yes | `user_security_questions`; never expose answer hashes |
| Notifications | Only a boolean preference exists | No event table currently | `user_preferences.notifications_enabled` |
| Audit records | Not in frontend | Recommended | `audit_logs` |

**Important current-demo caveat:** the frontend `saveAccount()` path stores the submitted password in the local `life-simulator-personal-account` JSON object. This is a confirmed limitation of the frontend-only demo, not an acceptable backend design. The Spring Boot implementation must migrate to a password hash and must never import, log, return, or persist the plaintext value.

## 4. Frontend-to-database object mapping

| Frontend object/path | Proposed table/column mapping |
|---|---|
| `defaultData.goals[]` | `life_goals`: `id`, `owner_user_id`, `title`, `description`, `category`, `priority`, `target_date`, `required_weekly_hours`, `estimated_budget`, `status`, `progress_percent` |
| `defaultData.commitments[]` | `schedule_events`: `id`, `owner_user_id`, `title`, `day_of_week`, `start_time`, `duration_minutes`, `recurrence`, `event_type`, `category` |
| `defaultData.income[]` | `income_entries`: `id`, `owner_user_id`, `title`, `amount`, `frequency`, `category` |
| `defaultData.expenses[]` | `expense_entries`: `id`, `owner_user_id`, `title`, `amount`, `frequency`, `category` |
| `defaultData.settings.weeklyCapacity` | `user_preferences.weekly_capacity_hours` |
| `defaultData.settings.savingsTarget` | `user_preferences.savings_target` |
| `defaultData.settings.theme` | `user_preferences.theme` |
| `defaultData.settings.language` | `user_preferences.language` |
| `defaultData.settings.notifications` | `user_preferences.notifications_enabled` |
| `defaultData.settings.name` | `user_profiles.full_name` |
| `defaultData.settings.email` | `users.email` |
| `scenario.hours` | A `scenario_modifications` row with `field_name = 'AVAILABLE_WEEKLY_HOURS'` |
| `scenario.income` | `scenario_modifications` with `field_name = 'MONTHLY_INCOME'` |
| `scenario.expenses` | `scenario_modifications` with `field_name = 'MONTHLY_EXPENSES'` |
| `scenario.goalHours` | `scenario_modifications` with `field_name = 'REQUIRED_GOAL_HOURS'` |
| `SESSION_KEY` and session mode | Authenticated session/principal, not owner data |
| `getConflicts()` output | Derived conflict DTO; no base table |
| `totals()` output | Derived dashboard DTO; no base table |

## 5. Proposed entities

### Core confirmed entities

1. **users** — authentication identity and ownership root.
2. **user_profiles** — full name and profile-level information.
3. **user_preferences** — theme, language, notification, capacity, and savings settings.
4. **life_goals** — user-owned goals.
5. **schedule_events** — user-owned recurring/fixed/flexible commitments.
6. **income_entries** — user-owned recurring income assumptions.
7. **expense_entries** — user-owned recurring expense assumptions.

### Future but justified entities

8. **what_if_scenarios** — named saved scenario containers, if scenario saving is approved.
9. **scenario_modifications** — independent modifications to a scenario's source plan.
10. **user_security_questions** — exactly three distinct question positions with backend-only answer hashes.
11. **audit_logs** — recommended security and compliance trace.

### Deliberately excluded entities

* **Goal milestones:** no milestone object or milestone CRUD exists.
* **Budget:** income and expenses are independent arrays; no separate budget aggregate exists.
* **Financial category:** categories are free-text values and have no management UI.
* **Conflict:** conflicts are recalculated from source data and should not become stale rows.
* **Notification:** only a preference flag exists, not notification records or deliveries.
* **Security question:** explicitly excluded by the current recovery requirements.
* **Password recovery attempt:** security-question verification and short-lived recovery sessions are handled by backend services; attempts can be represented in `audit_logs` unless abuse analytics later require a dedicated table.

## 6. Relational schema summary

The authoritative executable DDL is in [schema.sql](./schema.sql). The following summarizes its constraints.

| Table | Primary key | Owner | Important constraints |
|---|---|---|---|
| `users` | `id uuid` | N/A | Lowercase email unique; `account_type` PERSONAL/DEMO; password hash required for personal users |
| `user_profiles` | `user_id uuid` | `users` | One-to-one, cascade delete |
| `user_preferences` | `user_id uuid` | `users` | One-to-one; theme/language checks; non-negative numeric settings |
| `life_goals` | `id uuid` | `owner_user_id` | Priority/status checks; non-negative hours/budget; progress 0–100 |
| `schedule_events` | `id uuid` | `owner_user_id` | Day 0–6; duration 15–1440 minutes; recurrence/type checks |
| `income_entries` | `id uuid` | `owner_user_id` | Non-negative money; Monthly/Weekly frequency |
| `expense_entries` | `id uuid` | `owner_user_id` | Non-negative money; Monthly/Weekly frequency |
| `what_if_scenarios` | `id uuid` | `owner_user_id` | Unique scenario name per owner |
| `scenario_modifications` | `id uuid` | via scenario | One value per supported field per scenario; non-negative value |
| `user_security_questions` | `id uuid` | `user_id` | Three distinct positions/questions; hashed answers; cascade on user deletion |
| `audit_logs` | `id uuid` | optional `user_id` | Append-oriented event record |

## 7. Relationship and deletion behavior

* `users` to `user_profiles`: one-to-one, `ON DELETE CASCADE`.
* `users` to `user_preferences`: one-to-one, `ON DELETE CASCADE`.
* `users` to goals, schedule events, income, expenses, security questions, scenarios, and audit logs: one-to-many.
* `what_if_scenarios` to `scenario_modifications`: one-to-many, `ON DELETE CASCADE`.
* User-owned planning records use `owner_user_id NOT NULL`; no record is ownerless.
* Deleting a user cascades personal planning and scenario data. Production account deletion may instead use a service workflow or soft-delete policy; that decision must be confirmed.
* `audit_logs.user_id` uses `ON DELETE SET NULL` so security history can remain after an account is removed.
* Demo rows are isolated by their demo owner. They must never be reassigned to a personal owner during sign-in or onboarding.

## 8. Calculation and storage strategy

### Goals and time

Store goal hours, schedule event durations, capacity, and goal status. Calculate:

```text
committed_hours = SUM(schedule_events.duration_minutes) / 60
available_hours = MAX(0, weekly_capacity_hours - committed_hours)
required_goal_hours = SUM(non-completed life_goals.required_weekly_hours)
```

The current frontend uses hours and a weekly schedule. The backend should calculate in minutes and expose hours in response DTOs.

### Budget

Store each income and expense assumption. Convert Weekly to monthly using a documented policy. The frontend currently uses `amount * 4.33`; this conversion must be made an explicit backend rule or replaced with a configurable financial convention.

```text
monthly_income = SUM(normalize(income_entries))
monthly_expenses = SUM(normalize(expense_entries))
monthly_balance = monthly_income - monthly_expenses
monthly_savings_after_target = MAX(0, monthly_balance - savings_target)
```

### Conflicts

Calculate conflict DTOs on demand:

* weekly time deficit when required goal hours exceed available hours;
* savings/budget threshold issue when balance is below savings target;
* goal budget exceeds available funds when goal budgets exceed current balance;
* past target dates;
* overlapping fixed schedule events.

The exact conflict title and severity are current presentation details, not persisted facts. A future backend may define typed rules and stable codes.

### What If

The current browser scenario is temporary. For a saved scenario, persist only the owner's scenario metadata and modifications. Reuse the owner's current goals, schedule, income, expenses, and preferences as the base plan at calculation time unless snapshot/version semantics are approved. Do not copy all plan rows into every scenario without a clear audit requirement.

### Dashboard

Return a calculated dashboard DTO. Do not persist `active_conflicts`, `available_time`, `monthly_balance`, or `upcoming_deadline` as authoritative columns. A cache or materialized view is optional only after measurement.

## 9. Normalization and integrity

* **1NF:** each table contains scalar columns; repeating frontend arrays become rows.
* **2NF:** all non-key attributes depend on the complete key. One-to-one preference/profile tables use the user key; scenario modification uniqueness is `(scenario_id, field_name)`.
* **3NF:** identity, profile, preferences, plan records, and scenarios are separated so profile changes do not duplicate across goals or entries.
* Free-text categories are intentionally not normalized because the current product has no category catalog. If categories become managed, introduce `categories` and replace text with foreign keys.
* Derived conflicts and totals are intentionally not stored to prevent update anomalies.
* The frontend's separate JSON arrays do not provide relational referential integrity; the proposed foreign keys correct that limitation.

## 10. PostgreSQL and Spring Boot architecture

```text
Browser frontend
    ↓ HTTPS JSON
Spring Security authentication/filter chain
    ↓ authenticated principal and owner authorization
REST controllers
    ↓ request DTO validation
Application services
    ↓ transaction boundaries and calculation rules
Spring Data JPA repositories
    ↓
PostgreSQL
```

* Controllers translate HTTP requests and never decide ownership from client-supplied IDs.
* Services enforce ownership, validation, conflict calculations, and transaction boundaries.
* Repositories always query by authenticated owner where applicable.
* Spring Security owns password hashing, session/JWT policy, and authorization.
* Bean Validation validates request shape; service rules validate cross-record constraints.
* Future AI integration belongs behind a service boundary. It receives minimized, authorized DTOs and must not query PostgreSQL directly.

## 11. Migration strategy

Use **Flyway** for this project:

* `V1__initial_life_simulator_schema.sql` — the contents of [schema.sql](./schema.sql).
* Later migrations add columns/tables with forward-compatible defaults.
* Never edit an applied migration; create a new version.
* Rollbacks should be explicit forward migrations or tested operational restore procedures. Avoid automatic destructive rollback in production.
* Development may use a disposable PostgreSQL database and test data migrations.
* Production must use managed credentials, TLS, backups, migration review, and a separate schema/database from development.

## 12. Security and isolation

* Store only `password_hash`, produced by Argon2id or BCrypt through Spring Security. Never store plaintext passwords.
* Treat the current `life-simulator-personal-account` localStorage password as disposable demo state. A backend migration must not accept it as a credential source or copy it into `users.password_hash`.
* Normalize email to lowercase for lookup and uniqueness.
* Store only a secure hash of each security answer. The backend must verify answers without returning them or their hashes.
* Recovery requires three distinct configured questions, rate limiting, generic account responses, and a short-lived server-controlled recovery session.
* Every owner-scoped query must derive the owner from the authenticated principal, not a request body field.
* Demo mode must use a distinct account type/owner or an ephemeral signed demo session. It must not read or write personal rows.
* Apply authorization checks to every child resource, including goals, schedule events, budget entries, scenarios, and security-question configuration.
* Rate-limit sign-in and recovery, use generic recovery responses to avoid account enumeration, and record security events in `audit_logs`.
* Apply database least privilege, encrypted transport, secret management, and backups.

## 13. Sample synthetic records

The following are illustrative values only; they are not credentials or real personal information.

```sql
-- UUIDs are shortened here for readability; production inserts use full UUID values.
INSERT INTO users (id, email, password_hash, account_type)
VALUES ('00000000-0000-0000-0000-000000000001',
        'amina@example.test', '$argon2id$example-hash-not-a-password',
        'PERSONAL');

INSERT INTO user_profiles (user_id, full_name, planning_focus)
VALUES ('00000000-0000-0000-0000-000000000001', 'Amina Tester', 'Career planning');

INSERT INTO user_preferences
    (user_id, theme, language, notifications_enabled, weekly_capacity_hours, savings_target)
VALUES
    ('00000000-0000-0000-0000-000000000001', 'light', 'English', TRUE, 40.00, 250.00);

INSERT INTO life_goals
    (owner_user_id, title, description, category, priority, target_date,
     required_weekly_hours, estimated_budget, status, progress_percent)
VALUES
    ('00000000-0000-0000-0000-000000000001', 'Build portfolio project',
     'Create a demonstrable software project', 'Career', 'HIGH', DATE '2027-03-31',
     5.00, 150.00, 'IN_PROGRESS', 35.00),
    ('00000000-0000-0000-0000-000000000001', 'Learn a new technology',
     'Complete a focused learning plan', 'Personal', 'LOW', DATE '2027-05-31',
     3.00, 0.00, 'PLANNING', 20.00);

INSERT INTO schedule_events
    (owner_user_id, title, day_of_week, start_time, duration_minutes,
     recurrence, event_type, category)
VALUES
    ('00000000-0000-0000-0000-000000000001', 'Part-time work', 2, TIME '14:00',
     360, 'WEEKLY', 'FIXED', 'Work'),
    ('00000000-0000-0000-0000-000000000001', 'Family commitments', 6, TIME '11:00',
     240, 'WEEKLY', 'FLEXIBLE', 'Personal');

INSERT INTO income_entries (owner_user_id, title, amount, frequency, category)
VALUES ('00000000-0000-0000-0000-000000000001',
        'Part-time salary', 800.00, 'MONTHLY', 'Work');

INSERT INTO expense_entries (owner_user_id, title, amount, frequency, category)
VALUES
    ('00000000-0000-0000-0000-000000000001', 'Living expenses', 300.00, 'MONTHLY', 'Living'),
    ('00000000-0000-0000-0000-000000000001', 'Transport', 150.00, 'MONTHLY', 'Transport');

INSERT INTO what_if_scenarios (owner_user_id, name)
VALUES ('00000000-0000-0000-0000-000000000001', 'Reduce monthly expenses');

INSERT INTO scenario_modifications (scenario_id, field_name, numeric_value)
SELECT id, 'MONTHLY_EXPENSES', 300.00
FROM what_if_scenarios
WHERE owner_user_id = '00000000-0000-0000-0000-000000000001'
  AND name = 'Reduce monthly expenses';
```

## 14. Consistency audit

| Artifact | Consistency check |
|---|---|
| Main report | Defines the same 11 tables and supported modification fields as the DDL. |
| ER diagram | Contains all 11 tables, their primary keys, foreign keys, and cardinalities. |
| `schema.sql` | Creates extensions, tables, checks, foreign keys, and indexes in dependency order. |
| Data dictionary | Documents every DDL column and its validation meaning. |
| API mapping | Uses the same table/entity names and treats conflicts/dashboard values as derived. |
| Frontend mapping | Maps every persisted `data` array, settings field, session marker, and scenario field. |

## 15. Approval checklist before Spring Boot development

* [ ] Choose persistent versus ephemeral representation for demo workspaces.
* [ ] Approve one-plan versus multi-plan ownership.
* [ ] Confirm weekly recurrence and day/time-zone semantics.
* [ ] Confirm the 4.33 Weekly-to-Monthly financial conversion.
* [ ] Decide whether saved What If scenarios and scenario naming are required.
* [ ] Decide whether account deletion is hard delete, soft delete, or a queued workflow.
* [ ] Decide email verification and password-reset delivery provider.
* [ ] Confirm whether categories become managed reference data.
* [ ] Confirm whether progress requires milestones.
* [ ] Confirm notification delivery requirements.
