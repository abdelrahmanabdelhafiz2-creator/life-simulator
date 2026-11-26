# Kiro IDE Usage Documentation

This directory contains the Kiro IDE configuration files that demonstrate how Kiro was used throughout the development of the Life Simulator project.

## Design & Development Separation

This project follows a clear workflow across its engineering and design tools:

1. **Kiro IDE (Primary Development Environment)** - Main implementation, backend and frontend development, refinements, testing, and build verification (guided by specs, steering, and hooks)
2. **VS Code & IntelliJ IDEA (Initial Preparation Phase)** - Initial codebase exploration, directory organization, structure refinement, and preliminary file adjustments
3. **Figma (Complementary UI/UX Design)** - UI/UX design, prototyping, and visual mockups only (not application logic or testing)

The `.kiro/` directory contains the specs, steering and hooks of agent-driven development. (The hook log files are not populated yet; see "Agent Hooks" below.)

## Directory Structure

```
.kiro/
├── hooks/              # Agent hooks (4)
│   ├── log-tool-usage.json      # tool usage
│   ├── log-file-operations.json # file saves
│   ├── log-session-start.json   # session starts
│   ├── log-agent-usage.json     # task / agent usage
│   └── log-event.ps1            # logger script started by the four hooks
├── specs/              # Spec-driven development files
│   ├── csrf-cookie-persistence/ # CSRF cookie persistence spec
│   ├── schedule-events-crud/    # schedule events CRUD spec
│   └── shared-calculation-engine-implementation-spec.md  # calculation engine analysis + implementation record
└── steering/           # Steering documents that guide Kiro's responses (4)
    ├── product.md      # Product vision and requirements
    ├── structure.md    # Architecture and code structure
    ├── tech.md         # Technology stack, conventions, test-database rule
    └── kiro-crew.md    # Sub-agent usage
```

## How Kiro Was Used

### 1. Spec-Driven Development

This project uses Kiro's spec system to structure development:

- **Requirements.md**: Formal requirements for each feature
- **Design.md**: Technical design decisions with code examples
- **tasks.md**: Step-by-step implementation tasks with acceptance criteria

The `csrf-cookie-persistence` spec demonstrates this approach with a complete feature implementation:

1. Identified the root cause through code inspection
2. Documented requirements that the fix must satisfy
3. Designed a solution that uses Spring Security 7's proper API
4. Created testable tasks with clear acceptance criteria

### 2. Steering Documents

Four steering documents guide Kiro's behavior:

- **product.md**: Ensures Kiro understands the product vision and constraints
- **structure.md**: Enforces consistent code organization and naming
- **tech.md**: Specifies exact technology versions and patterns
- **kiro-crew.md**: How sub-agents are used

These documents were created by reading the existing project structure and
documenting implicit conventions that Kiro should follow.

### 3. Agent Hooks

Four hooks are defined to track development activity:

- **log-tool-usage.json**: tool calls with timestamp and session ID
- **log-file-operations.json**: file save operations
- **log-session-start.json**: new sessions
- **log-agent-usage.json**: task / agent usage

Each hook starts `hooks/log-event.ps1` with `powershell -File` (a path relative to the repository root);
the script reads the hook context as JSON from stdin and writes one line to `.kiro/logs/`. This replaced the
original commands, which were PowerShell source run by `cmd.exe` and failed. `.kiro/logs/` is still empty, so
it is not yet confirmed that the real Kiro runner writes log lines. `docs/proposed-hooks/` holds an older
staged copy of the same fix with absolute local paths: it is a historical record only and must **not** be
copied over these hooks (see `docs/ENGINEERING_REPORT.md`, section 7.1).

## Verification for Judges

To verify Kiro was used:

1. Check that `.kiro/` directory exists at project root (not in `.gitignore`)
2. Review spec files to see structured requirements → design → tasks workflow
3. Check steering documents for project-specific guidance
4. Review hook definitions to see automation workflows
5. `.kiro/logs/` is intended for activity timestamps but is currently empty

## Git Requirements

Per the Hackathon rules, do NOT add `.kiro/` to `.gitignore`. The directory
must be present in the public repository for judging.
