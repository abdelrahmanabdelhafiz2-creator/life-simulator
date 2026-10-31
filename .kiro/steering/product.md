# Life Simulator — Product Steering

## Purpose

Life Simulator is a personal life-planning application that helps individuals align their time, budget, and goals into a coherent, actionable plan. It surfaces conflicts between commitments and goals — time deficits, budget shortfalls, past deadlines, schedule overlaps — and lets users simulate "what if" scenarios to explore feasible adjustments before committing to changes in real life.

## Target users

- Students and young professionals managing competing priorities: studies, part-time work, personal projects, and family commitments.
- Anyone who wants a single view of their time budget, financial budget, and life goals, without spreadsheets or disconnected tools.

## Main capabilities

### Implemented

- **Authentication** — Email/password registration and login with session-based authentication. BCrypt password hashing. CSRF protection on all state-changing requests. Logout invalidates the session.
- **User profile and preferences** — Full name, planning focus, theme (light/dark), language (English/Spanish/French), notification preference, weekly capacity hours, savings target.
- **Life goals** — Create, read, update, delete personal goals with title, category, priority (HIGH/MEDIUM/LOW), status (PLANNING/IN_PROGRESS/ON_HOLD/COMPLETED), target date, required weekly hours, estimated budget, and progress percentage.
- **Budget tracking** — Income and expense entries with MONTHLY or WEEKLY frequency. Weekly entries are normalized to monthly equivalents using 52/12 for all summary calculations. Budget summary endpoint returns authoritative monthly totals.
- **Demo workspace** — Fully functional offline mode using localStorage. All features work without a backend connection. Demo data is never silently discarded.
- **Conflict detection** — Client-side analysis of time deficits, budget constraints, goal budget vs. available balance, past deadlines, and overlapping fixed schedule commitments.
- **What-If simulation** — Client-side scenario modelling: adjust available hours, income, expenses, and required goal hours to evaluate feasibility before making real changes.

### Not implemented (planned)

- **Schedule events backend** — `ScheduleEvent` entity and repository exist but have no service or controller. Commitments are currently stored in localStorage only.
- **What-If scenarios backend** — `WhatIfScenario` and `ScenarioModification` entities exist but have no service or controller. Simulations run client-side.
- **Goals backend sync in personal mode** — The backend has full goal CRUD (`/api/v1/goals`), but the frontend only pushes the initial goal during onboarding. Subsequent goal edits are localStorage-only.
- **Password change** — UI exists; backend endpoint not implemented.
- **Security questions** — UI exists; backend endpoint not implemented.
- **Password recovery** — UI exists (forgot/verify/reset flows); backend endpoints not implemented.
- **Audit logging** — `AuditLog` entity and repository exist; nothing currently writes to `audit_logs`.
- **Account deletion** — UI shows a placeholder; no backend endpoint.
- **Brute-force rate limiting** — Explicitly deferred. Login is not rate-limited.

## Product principles

1. **Honesty about conflicts.** Surface real constraints clearly rather than hiding them.
2. **Demo-first, then personal.** The app is fully usable without an account.
3. **Authoritative backend calculations.** When a backend is connected, server-side calculations are the source of truth.
4. **No silent data loss.** Demo data is preserved across session transitions.
5. **Security by default.** CSRF protection, HttpOnly session cookies, and BCrypt password hashing are non-negotiable.
