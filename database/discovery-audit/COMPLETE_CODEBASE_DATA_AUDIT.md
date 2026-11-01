# Complete codebase data audit

## Inventory and inspection

The project contains 9 files and all 9 were inspected. Relevant executable files are `frontend/js/app.js`, `frontend/index.html`, and `frontend/css/style.css`. The remaining files are README/design artifacts. No files were unavailable or unreadable.

## Implemented functionality

### Authentication and users

Welcome, sign-in, sign-up, forgot-password, reset-password, onboarding, logout, profile, privacy, and delete-account views exist in `index.html`. They are frontend-only. Sign-up validates email, six-character minimum password, confirmation, then stores `{name,email,password}` locally. Sign-in checks only the locally stored email and does not compare the password. Recovery validates form shape but sends no email and issues no token. Account deletion requires exact `DELETE`, clears browser keys, and explicitly reports that real backend deletion is unavailable.

### Life Map

Goals are editable/deletable objects with `id`, `title`, `description`, `category`, `priority`, `targetDate`, `hours`, `budget`, `status`, and `progress`. The roadmap, table, active counts, progress bars, and upcoming deadline consume these values. Goal hours are summed only for goals whose status is not `Completed`.

### Schedule

Commitments have `id`, `title`, `day`, `time`, `duration`, `type`, `category`, and optional `recurrence`. Duration is numeric, quarter-hour stepped in the generated form, and rejected outside 0-24 hours. Weekly committed hours are the raw sum of durations. Fixed commitments on the same day are checked for overlap.

### Budget

Income and expense objects have `id`, `title`, `amount`, `frequency`, and `category`. Monthly values equal amount, or amount multiplied by `4.33` for `Weekly`. Balance is income minus expenses. Savings and goal-budget conflicts are derived.

### Conflict Center

`getConflicts()` calculates weekly time deficit, budget below savings target, goal budget above balance, past incomplete deadlines, and overlapping fixed commitments. Conflict objects contain title, severity, explanation, and solution. They are never stored.

### What If

The temporary `scenario` object has nullable numeric overrides for hours, income, expenses, and goal hours. Input events recalculate the scenario view. Reset returns all four values to `null`. No scenario name, ID, persistence, or comparison history exists.

### Overview and assistant

Overview derives active goals, available time, savings after target, conflicts, committed hours, monthly income/expenses/balance, and next deadline. The assistant appends escaped user text and a hardcoded summary of goal count, available hours, and conflict count. There is no AI API request.

## Data flow and persistence

`loadStoredData()` parses JSON and merges saved values over defaults. `saveData()` chooses the demo or personal key based on mode markers. Rendering reads only the in-memory `data` object. See [DATA_FLOW_DIAGRAM.md](./DATA_FLOW_DIAGRAM.md) and [DATA_SOURCE_INVENTORY.md](./DATA_SOURCE_INVENTORY.md) for key-level flows.

## Documentation audit

The existing database documents are internally consistent with `schema.sql` and clearly label their design as proposed. They correctly map the primary frontend arrays and derived calculations. They should not be treated as evidence that PostgreSQL or Spring Boot exists. Differences requiring resolution are listed in [DATABASE_SCHEMA_AUDIT.md](./DATABASE_SCHEMA_AUDIT.md).

## Master entity coverage

The discovered entities are: plan, goal, commitment, income entry, expense entry, settings, frontend account, session marker, onboarding values, scenario, conflict, totals, dashboard snapshot, and assistant message. The field-level inventory is in [COMPLETE_DATA_DICTIONARY.md](./COMPLETE_DATA_DICTIONARY.md).

## Final conclusion

There is a complete code-level understanding of the data currently used by this small frontend and all relevant files were inspected. There is not yet a complete backend-ready contract: authentication and ownership, schedule semantics, financial rules, deletion, scenario persistence, and validation policies still require decisions and implementation. Spring Boot work should begin only after those gaps and the plaintext-password migration hazard are resolved.
