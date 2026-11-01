# Data security and integrity audit

## Findings

| Severity | Evidence | Finding | Impact |
|---|---|---|---|
| CRITICAL | `frontend/js/app.js:54-57`, signup handler | Plaintext password is stored in `life-simulator-personal-account` | Any same-origin script or browser profile access can disclose credentials |
| HIGH | `app.js:40-52` | All plan and profile data is readable/modifiable by client JavaScript | No confidentiality or integrity boundary |
| HIGH | `app.js:238-252` | Session is a mutable LocalStorage marker, not authentication | Users can forge demo/personal mode |
| HIGH | `app.js:313-320` | Personal deletion removes browser data only; no server deletion | Backend account state would remain if introduced without redesign |
| MEDIUM | `app.js:40-47` | Parse failure silently falls back to defaults | Corrupt data can appear as valid empty/default state |
| MEDIUM | `app.js:51-52` | No schema version or migration | Future shape changes can lose or misread fields |
| MEDIUM | `app.js:343-345` | IDs are timestamp/string IDs with no uniqueness guarantee | Collisions and cross-device merge problems |
| MEDIUM | `app.js:88-91` | Numeric coercion converts invalid values to zero | Invalid input can become plausible financial/time data |
| LOW | `app.js:460-463` | Assistant echoes user text after HTML escaping and exposes aggregate plan counts | No retention issue today, but future AI boundary needs minimization |

No credential values are reproduced in this report.

## Integrity gaps

- No owner ID exists on any frontend entity.
- No referential integrity exists between goals, schedule, budget, or account records.
- No optimistic concurrency, atomic multi-key write, backup, or recovery mechanism exists.
- Deleting a personal account removes the plan key but does not remove `life-simulator-personal-account`.
- Resetting demo data can remove the demo key while preserving current settings, creating mixed historical state.
- Free-text status, priority, type, recurrence, and frequency values are not constrained consistently.
- Target dates, progress, weekly capacity, and monetary values are not comprehensively validated.

## Backend controls required

Use server-side sessions or tokens, Argon2id/BCrypt password hashes, generic recovery responses, hashed security answers, short-lived recovery sessions, rate limiting, TLS, secret management, owner-scoped repositories, DTO validation, decimal money types, audit events, and tested deletion semantics. The proposed SQL checks and foreign keys are useful controls, but they are inactive until a backend migration is actually run.
