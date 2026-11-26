# Life Simulator: Product Steering

Verified against the repository on 2026-11-14.

## Purpose

Life Simulator is a personal life-planning application that helps individuals align their time, budget, and goals into a coherent, actionable plan. It surfaces conflicts between commitments and goals (time deficits, budget shortfalls, past deadlines, schedule overlaps, blocked dependencies) and lets users simulate "what if" scenarios to explore feasible adjustments before committing to changes in real life.

It is an **independent product**. It has no dependency on the separate Codegeist / Business Teams / Jira project, and none may be added.

## Target users

- Students and young professionals managing competing priorities: studies, part-time work, personal projects, family commitments.
- Anyone who wants one view of their time budget, financial budget and life goals, without spreadsheets.

## Capabilities

### Implemented

- **Accounts and security**: registration with exactly three security questions, login/logout, change password, password recovery with lock-out and rate limiting, account deletion (cascade, all sessions ended), audit log. Session cookies, CSRF, BCrypt.
- **Profile and preferences**: name, planning focus, theme, language, notifications, weekly capacity hours, savings target.
- **Life goals**: CRUD, priority/status/progress/target date/weekly hours/estimated budget, milestones that drive progress, cycle-safe dependencies.
- **Schedule**: weekly commitments (recurrence, fixed/flexible, status).
- **Budget**: income and expense entries (monthly/weekly, weekly x 52/12 per entry), server summary with categories, trends and utilization.
- **Conflict detection**: seven rules; the server is authoritative in personal mode.
- **What If?**: stateless evaluation of up to five overridden values (`POST /scenarios/evaluate`), contradiction warnings, atomic saving of scenarios.
- **Assistant parser** (`/assistant`): deterministic parser that drafts goals/events/scenarios and answers from the user's data. It never calls an AI provider.
- **LifeSimulatorAgent** (personal accounts): every message is read twice, by a structured extraction into a **persistent decision input** (typed, per conversation, with provenance, history, conflicts and optimistic locking; editable in a table) and by a plain-text reply written from it; **Analyze now** calculates from the latest decision input, never from the last message, runs a partial analysis when some figures are unknown, and marks a stored analysis outdated when its inputs change. Registered read-only tools, explanations checked against the verified results, and each analysis stored immutably. Design: `docs/AGENT_ARCHITECTURE.md` and `docs/DECISION_INPUT.md`.
- **Two AI provider areas**: **System AI** (the platform provider: OpenRouter with one fixed free model by default, an administrator override possible) and **My Custom AI** (a personal provider per account; switching in either direction keeps the same conversation and decision input). Gemini, LM Studio, OpenRouter and OpenAI-compatible servers. Keys are encrypted at rest and write-only. A failure is reported honestly; there is no invented answer.
- **Universal simulation engine** for an individual, a company or a digital platform: scenarios of typed changes, month-by-month trajectory, risk and sensitivity, goal prioritisation, multi-criteria comparison. Deterministic `BigDecimal` arithmetic.
- **Decisions and reports**: numbered analysis versions, chosen alternative, recorded outcomes, accuracy of past plans, JSON/CSV/HTML reports.
- **Demo workspace**: the whole original app works offline with data in `localStorage`; demo data is never silently discarded. In the demo the Agent and Decision Lab run locally (rule-based replies labelled "no AI model", or a Custom AI called from the browser and named in each reply); Decisions and Companies & Platforms need a personal account and say so.

### Not implemented

- Brute-force rate limiting of **login** (password recovery is rate limited).
- Comparison criteria written as formulas by the user (the comparison weighs a catalog of eight exact metrics with fixed directions).
- A server-side PDF (the HTML report is print-ready).
- Verified long conversations with a real AI provider: the dual-prompt flow is tested against scripted providers, and the real OpenRouter model has been exercised for one chat reply, one structured extraction, an invalid key and an unknown model (see `docs/AI_PLATFORM_VERIFICATION_REPORT.md`). The shared free tier (about 50 requests a day) does not allow more.
- Automated browser tests beyond the demo-workspace smoke script.

## Product principles

1. **Honesty about conflicts.** Surface real constraints clearly; show a dash rather than a guess.
2. **Demo-first, then personal.** The app is fully usable without an account.
3. **Authoritative backend calculations.** When a backend is connected, server-side calculations are the single source of truth; the browser displays them.
4. **No silent data loss.** Demo data is preserved across session transitions; a scenario is saved completely or not at all.
5. **Security by default.** CSRF protection, HttpOnly session cookies and BCrypt are non-negotiable; tests never touch the real database.
6. **AI proposes, rules decide**: AI output is a draft the user confirms and never replaces a deterministic number. Every number in an AI-worded explanation must be found in the verified results, or the text is discarded and a deterministic one is used.
7. **Say which provider answered.** Every Agent answer states whether a provider took part, which one (separately for the reply and the extraction), and whether a fallback was used. A failing provider is never hidden and never replaced by invention.
8. **Unknown is not zero.** What a person did not say stays "not recorded"; an explicit zero is a value. A figure that depends on an unknown is shown as unknown (a dash, `null`), a partial figure is labelled as at least or at most, and nothing is a confidence percentage.
9. **Facts live in the record, not in the transcript.** The decision input is what every request carries, what the person edits and what Analyze now uses.
