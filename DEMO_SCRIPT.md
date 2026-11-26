# Demo Script — Life Simulator

## Video Length: < 3 minutes

---

## Opening (0:00-0:15)

**Visual:** Title screen with Life Simulator logo

**Narration:**
"Kiroween 2026 Project: Life Simulator — A personal life-planning app that helps students and young professionals align their time, budget, and goals."

**Text on screen:**
- Category: Frankenstein (AI Reasoning Meets Deterministic Life Simulation)
- Built with: Kiro IDE (primary development environment), Spring Boot 4.0.9 (Java 25), React 19, PostgreSQL
- Workflow: Spec-driven development, steering docs, agent hooks (with VS Code / IntelliJ IDEA for initial exploration and Figma for complementary UI/UX design)

---

## Feature 1: Authentication & CSRF (0:15-0:35)

**Visual:** Login page, register new user

**Narration:**
"First, the user registers and logs in. Notice how CSRF protection works automatically — the frontend reads the XSRF-TOKEN cookie and sends it on every write request."

**Action:** Show network tab with X-XSRF-TOKEN header

**Text on screen:**
- Session-based auth (BCrypt password hashing)
- CookieCsrfTokenRepository (HttpOnly=false)
- Custom SpaCsrfTokenRequestHandler

---

## Feature 2: Goals Dashboard (0:35-0:55)

**Visual:** User creates a new goal (e.g., "Learn React in 10 weeks")

**Narration:**
"The user creates a life goal with category, priority, and target date. The system tracks progress automatically."

**Action:** Show progress bar, update percentage

**Text on screen:**
- Categories: Education, Career, Health, Finance, Personal
- Priority: HIGH / MEDIUM / LOW
- Status: PLANNING / IN_PROGRESS / ON_HOLD / COMPLETED

---

## Feature 3: Budget Tracking (0:55-1:15)

**Visual:** Add income (salary) and expenses (rent, food)

**Narration:**
"Budget tracking supports both monthly and weekly frequencies. Weekly entries are normalized using 52/12 for accurate monthly comparisons."

**Action:** Show monthly summary calculation

**Text on screen:**
- Monthly/weekly frequency
- 52/12 normalization
- Net income = Income - Expenses

---

## Feature 4: Conflict Detection (1:15-1:45)

**Visual:** User has 40 hours/week capacity, but goals require 50 hours

**Narration:**
"Here's where Life Simulator shines — it surfaces real conflicts. The user has a time deficit of 10 hours per week."

**Action:** Show time deficit warning, budget constraint warning

**Text on screen:**
- Time deficit: -10 hours/week
- Budget constraint: -$500/month
- Goal budget exceeds available balance
- Past deadline warnings

---

## Feature 5: What-If Simulation (1:45-2:10)

**Visual:** User adjusts weekly hours from 40 → 50, budget from $3000 → $4000

**Narration:**
"The what-if scenario modifier lets users test changes before committing. They increase their capacity and see how it affects goal feasibility."

**Action:** Show "Feasible: Yes/No" toggle

**Text on screen:**
- Adjust: Weekly hours, income, expenses, goal requirements
- See: Time deficit, budget shortfall, deadline risks
- Decide: Commit or adjust further

---

## Feature 6: Kiro IDE Transparency (2:10-2:30)

**Visual:** Project structure view, `.kiro/` directory open

**Narration:**
"This project was built using Kiro IDE's most powerful features:"

**Text on screen:**
- 📄 Specs: requirements.md, design.md, tasks.md
- 🧭 Steering: product.md, structure.md, tech.md
- 🤖 Hooks: Log all tool usage, file operations, agent tasks
- 🧑‍💻 Agent execution tracked for full audit trail

**Animation:** Icons appear for specs, steering, hooks

---

## Closing (2:30-2:50)

**Visual:** User view, then demo mode toggle

**Narration:**
"Life Simulator works in two modes: demo (localStorage) and personal (backend). Demo data is never discarded when switching modes."

**Action:** Toggle demo/personal mode, show data persists

**Text on screen:**
- Demo mode: Offline local workspace (`localStorage`) + local rule-based assistant / optional browser custom AI
- Personal mode: Full PostgreSQL backend sync for goals, budget, conflicts, LifeSimulatorAgent, Decision Lab, and Reports
- No silent data loss: Demo data preserved when switching modes

---

## Final Frame (2:50-3:00)

**Visual:** GitHub repo link, Devpost submission link

**Narration:**
"Check out the full source code on GitHub. Links below!"

**Text on screen:**
- GitHub Profile: `https://github.com/abdelrahmanabdelhafiz2-creator`
- GitHub Repo: `[your-repo-url]` *(owner to insert exact published repository URL)*
- Devpost: `[your-devpost-url]` *(owner to insert Devpost URL)*
- Kiroween 2026 — Frankenstein Category

**Visual:** Logo + social handles

---

## Behind the Scenes (For Judges)

### Development Timeline

| Date | Kiro Activity |
|------|---------------|
| Nov 1 | Session started, `.kiro/` structure created |
| Nov 1 | CSRF cookie persistence spec written |
| Nov 1 | Schedule events CRUD spec drafted |
| Nov 1 | Steering documents created |
| Nov 1 | Hooks configured for full audit trail |

### Kiro Features Used

1. **Spec-driven development** (2 spec folders: `csrf-cookie-persistence`, `schedule-events-crud`, plus `shared-calculation-engine-implementation-spec.md`)
2. **Steering documents** (4 guides in `.kiro/steering/`: `product.md`, `structure.md`, `tech.md`, `kiro-crew.md`)
3. **Agent hooks** (4 automated workflows in `.kiro/hooks/`)
4. **Context-gatherer** (code exploration)
5. **General-task-execution** (parallel work)
6. **Kiro Powers** (not used, but available)

### Git Evidence

```bash
# Command to show Kiro activity:
git log --all --oneline --since="2026-11-01"
```

Expected output shows:
- Multiple spec files added
- Steering documents committed
- `.kiro/hooks/` directory added
- No `.kiro/` in `.gitignore`

---

## Questions Judges Might Ask

### Q: Why spec-driven development?
**A:** Specs force you to think through requirements before coding. The requirements → design → tasks workflow catches edge cases early and provides clear acceptance criteria.

### Q: How does steering improve Kiro's responses?
**A:** Steering documents embed project conventions into Kiro's context. When Kiro proposes changes, they automatically follow our architecture, naming, and security patterns.

### Q: What did the agent hooks capture?
**A:** Every tool call, file save, and agent task was logged with timestamps. This provides an audit trail showing when features were developed and how Kiro contributed.

### Q: Why Spring Boot 4.0.9?
**A:** We used the latest LTS features (Java 25, Spring Boot 4.0.9) to demonstrate modern backend development while keeping dependencies minimal and secure.
