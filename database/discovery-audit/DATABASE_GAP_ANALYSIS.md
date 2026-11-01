# Database gap analysis

| Feature | Actual data | Existing proposed table | Missing / mismatch | Priority | Recommended action |
|---|---|---|---|---|---|
| Authentication | email, name, plaintext password in LocalStorage | `users`, profile | No backend auth, hashing, verification, or session | CRITICAL | Define Spring Security flow; discard plaintext browser credential |
| Ownership | mode and storage-key separation | owner FKs | No server user/workspace identity | CRITICAL | Choose demo owner vs ephemeral session and enforce owner-scoped queries |
| Goals | 10 fields in `goals[]` | `life_goals` | enum enforcement, optional date policy, progress editing semantics | HIGH | Define DTO validation and progress policy |
| Schedule | title/day/time/duration/type/category/recurrence | `schedule_events` | hours-to-minutes conversion, day mapping, time zone and recurrence semantics | CRITICAL | Approve canonical schedule model before entity implementation |
| Budget | recurring income/expense arrays | two entry tables | currency, period semantics, 4.33 rule, transaction history absent | HIGH | Define money/period policy and use decimal types |
| Preferences | six settings fields | `user_preferences` plus profile | no workspace/life simulatoroundary; savings unit unspecified | HIGH | Confirm one-plan vs multi-plan and savings meaning |
| Conflicts | calculated list with five rule families | none | stable codes and rule contract absent | HIGH | Keep derived; specify typed conflict DTOs and tests |
| What If | four in-memory nullable overrides | two scenario tables | no save UI, name, snapshot/version, or comparison model | MEDIUM | Implement only after persistence semantics are approved |
| Dashboard | calculated totals/metrics | none | no API DTO contract | HIGH | Define dashboard service response; do not persist derived facts |
| Recovery | account/password UI validation only; security questions are not persisted | `user_security_questions` | no question catalog, setup transaction, rate limiting, recovery session, or account lookup | CRITICAL | Implement generic response, exactly-three setup transaction, hashed answers, and short-lived recovery session |
| Deletion | browser key removal | cascading/soft-delete proposal | backend deletion policy and audit workflow unresolved | HIGH | Choose hard, soft, or queued deletion |
| AI assistant | user text plus demo summary response | none | no provider, retention, authorization, or minimization policy | MEDIUM | Keep demo-only until AI data boundary is approved |
| Categories | free-text strings | text columns | no controlled vocabulary or catalog | LOW | Keep text initially or introduce catalog deliberately |
| Notifications | boolean only | preference boolean | no delivery/event records | LOW | Do not add notification tables without product requirements |

## Critical pre-backend blockers

1. Never accept or migrate the plaintext `life-simulator-personal-account.password`.
2. Decide the server ownership model for demo and personal workspaces.
3. Define schedule day numbering, recurrence, time zone, and duration units.
4. Define authentication, security-question recovery, email verification, and account deletion policies.
5. Define monetary currency and weekly-to-monthly conversion.

## Missing from both frontend and proposal

There is no plan/workspace entity, currency field, time-zone field, schedule exception model, goal milestone model, budget transaction history, notification delivery model, AI conversation persistence model, or schema version field. These should not be invented during entity generation; each requires product approval.
