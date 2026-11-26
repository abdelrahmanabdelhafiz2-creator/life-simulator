# How Kiro Was Used in Life Simulator

This document explains how Kiro IDE served as the primary development environment and how other complementary tools were used in Life Simulator.

## Development Tools & Workflow

- **Kiro IDE (Primary Development Environment)**: Used throughout the entire project lifecycle for main implementation, backend and frontend code development, AI platform and deterministic engine integration, refinements, testing, and build verification (backed by `.kiro/specs/`, `.kiro/steering/`, and `.kiro/hooks/`).
- **VS Code & IntelliJ IDEA (Initial Preparation Phase Only)**: Used solely during the initial preparation stage to explore the existing codebase, organize directories, refine structure, and perform preliminary file adjustments before primary development continued in Kiro IDE.
- **Figma (Complementary UI/UX Design Tool)**: Used only for visual mockups and UI/UX design exploration — not for backend logic, business calculations, or testing.

## Kiro IDE Features Used

### 1. Spec-Driven Development

The project uses Kiro's spec system to structure development with formal requirements, design decisions, and implementation tasks:

```
.kiro/specs/
├── csrf-cookie-persistence/
│   ├── requirements.md   - Formal requirements the feature must satisfy
│   ├── design.md         - Technical design with code examples
│   └── tasks.md          - Step-by-step implementation tasks
├── schedule-events-crud/
│   ├── requirements.md
│   ├── design.md
│   └── tasks.md
└── shared-calculation-engine-implementation-spec.md
```

**Example:** The CSRF cookie persistence spec documented:
- The root cause (controller not calling `saveToken()`)
- 7 formal requirements (REQ-1 through REQ-7)
- A clean design using Spring Security 7's `loadDeferredToken()` API
- 5 testable tasks with acceptance criteria

### 2. Steering Documents

Four steering documents guide Kiro's responses:

- **`.kiro/steering/product.md`**: Product vision, target users, and feature requirements
- **`.kiro/steering/structure.md`**: Architecture, package structure, and naming conventions
- **`.kiro/steering/tech.md`**: Technology versions, database patterns, security principles and the test-database rule
- **`.kiro/steering/kiro-crew.md`**: How sub-agents are used (context gathering before changes, parallel delegation)

**Strategy:** Steering was created by reading the existing codebase and documenting implicit conventions that Kiro should follow.

### 3. Agent Hooks

Four hooks are defined to track development activity:

- **`.kiro/hooks/log-tool-usage.json`**: tool calls (timestamp, session ID, tool name)
- **`.kiro/hooks/log-file-operations.json`**: file save operations
- **`.kiro/hooks/log-session-start.json`**: session starts
- **`.kiro/hooks/log-agent-usage.json`**: task / agent usage

**Current state:** the hook fix described in `docs/ENGINEERING_REPORT.md`, section 7.1 is applied. Each hook now starts `.kiro/hooks/log-event.ps1` with `powershell -File`, using a path relative to the repository root, and the script reads the hook context as JSON from stdin and writes to `.kiro/logs/`. The original commands (PowerShell source run by `cmd.exe`) failed with `Test-Path was unexpected at this time.` `.kiro/logs/` is still empty, so it is not yet confirmed that the real Kiro runner writes log lines; `*.log` is git-ignored, so log files would not be published anyway. `docs/proposed-hooks/` holds the earlier staged copy of this fix, with absolute local paths. It is kept as a historical record only and must **not** be copied over `.kiro/hooks/`.

### 4. File Structure

```
Life-Simulator/
├── backend/          # Spring Boot application (Java 25, Spring Boot 4.0.9)
├── frontend/         # React 19 + TypeScript + Vite SPA
├── docs/             # Engineering documentation
├── database/         # PostgreSQL schema
└── .kiro/            # Kiro configuration (REQUIRED for judging)
    ├── hooks/        # Agent hooks for automation
    ├── specs/        # Spec-driven development files
    ├── steering/     # Project guidance documents
    └── README.md     # This documentation
```

## How to Verify Kiro Usage

Judges can verify Kiro was used by checking:

1. **`.kiro/` directory exists** at project root (not in `.gitignore`)
2. **Spec files** demonstrate structured requirements → design → tasks workflow
3. **Steering documents** show project-specific guidance for Kiro
4. **Hook definitions** reveal automation workflows
5. **`.kiro/logs/`**: intended to hold development activity timestamps, but currently empty (see the hook note above)

## Git Requirements

Per the Hackathon rules, the `.kiro/` directory **must not** be added to `.gitignore`. It must be present in the public repository for judging.

## Other Kiro Features Explored

- **Kiro Powers**: Not used (no additional capabilities needed for this project)
- **MCP (Model Context Protocol)**: Not configured (no external tools required)
- **Kiro Crew**: `context-gatherer` sub-agents were used for read-only codebase audits during the 2026-11 engineering preparation (backend logic, frontend calculation paths, persistence, documentation)
- **Property-based testing**: Not implemented (unit/integration tests used)

## Submission Details

- **Category**: Frankenstein (AI Reasoning Meets Deterministic Life Simulation — combining Java 25 / Spring Boot backend, deterministic simulation & decision engine, dual-prompt `LifeSimulatorAgent`, React 19 + TypeScript frontend, and 32-table PostgreSQL schema)
- **Bonus Prizes**: None selected for this submission
- **Kiro Usage**: Primary development environment (specs, steering, and hooks throughout full implementation, testing, and verification; preceded by VS Code & IntelliJ IDEA during initial preparation and complemented by Figma for UI/UX design)
