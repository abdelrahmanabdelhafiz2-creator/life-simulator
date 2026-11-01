# Complete frontend data dictionary

Types below describe the JavaScript runtime values. Required means required by current form/UI behavior, not a backend contract.

## Plan object

| Entity | Field | Type | Example | Required | Persistent | Calculated | Sensitive |
|---|---|---|---|---:|---:|---:|---:|
| goal | `id` | string | `g1` | Yes | Yes | No | No |
| goal | `title` | string | `Build Software Project` | Yes in form | Yes | No | No |
| goal | `description` | string | `Create a portfolio project.` | No | Yes | No | No |
| goal | `category` | string | `Career` | Yes in form | Yes | No | No |
| goal | `priority` | string | `High` | Yes in form | Yes | No | No |
| goal | `targetDate` | date string | `2027-03-31` | Yes in form | Yes | No | No |
| goal | `hours` | number | `5` | Yes; >=0 | Yes | No | No |
| goal | `budget` | number | `150` | No; defaults 0 | Yes | No | No |
| goal | `status` | string | `In Progress` | Yes in form | Yes | No | No |
| goal | `progress` | number | `35` | Default 0 | Yes | No | No |
| commitment | `id` | string | `c1` | Yes | Yes | No | No |
| commitment | `title` | string | `Part-time Work` | Yes | Yes | No | No |
| commitment | `day` | string | `Tuesday` | Yes | Yes | No | No |
| commitment | `time` | time string | `14:00` | Yes | Yes | No | No |
| commitment | `duration` | number | `6` | Yes; 0.25-24 | Yes | No | No |
| commitment | `type` | string | `Fixed` | Yes | Yes | No | No |
| commitment | `category` | string | `Work` | No | Yes | No | No |
| commitment | `recurrence` | string | `Weekly` | Yes in edit form; default display Weekly | Yes | No | No |
| income/expense | `id` | string | `i1` / `e1` | Yes | Yes | No | No |
| income/expense | `title` | string | `Part-time salary` | Yes | Yes | No | No |
| income/expense | `amount` | number | `800` | Yes; >=0 | Yes | No | No |
| income/expense | `frequency` | string | `Monthly` | Yes | Yes | No | No |
| income/expense | `category` | string | `Work` | No | Yes | No | No |
| settings | `weeklyCapacity` | number | `40` | Default | Yes | No | No |
| settings | `savingsTarget` | number | `250` | Default | Yes | No | No |
| settings | `name` | string | `Your Workspace` | Default | Yes | No | No |
| settings | `theme` | string | `light` | Default | Yes | No | No |
| settings | `language` | string | `English` | Default | Yes | No | No |
| settings | `notifications` | boolean | `true` | Default | Yes | No | No |
| settings | `email` | string | `demo@lifesimulator.local` | Default | Yes | No | Yes |
| account | `name` | string | signup name | Yes | Yes | No | No |
| account | `email` | string | user email | Yes | Yes | No | Yes |
| account | `password` | string | user-entered password | Yes | Yes | No | **Yes** |

## Temporary and derived structures

| Structure | Fields | Source | Persistence |
|---|---|---|---|
| `scenario` | `hours`, `income`, `expenses`, `goalHours` (number or null) | `app.js` What If handlers | In memory only |
| conflict | `title`, `severity`, `explanation`, `solution` | `getConflicts()` | Recalculated only |
| totals | `income`, `expenses`, `balance`, `available`, `required` | `totals()` | Recalculated only |
| dashboard snapshot | active goals, available time, savings, conflicts, committed hours, deadline | `renderOverview()` | Recalculated only |
| onboarding values | name, availableHours, savingsTarget, goalTitle, goalCategory, goalPriority, goalDate, goalHours, goalBudget, workHours, studyHours, familyHours, monthlyIncome, monthlyExpenses, confirm | `index.html` onboarding form | Transient, then mapped into plan |

## Relationships and validation

Goals, commitments, income, and expenses are independent array members. No foreign keys or owner IDs exist in the frontend. `totalHours` sums commitment durations; `goalHours` sums non-completed goal hours; weekly income is multiplied by `4.33`. Conflicts are derived from time deficit, savings target, goal budget, past deadlines, and overlapping fixed commitments.

The HTML `required`, `min`, `step`, and email controls provide most validation. JavaScript validates email shape, password length/match, commitment duration, and exact `DELETE`; future security-question and recovery validation belongs to the backend. Goal progress is not bounded when edited, and most enum fields are free-text inputs.
