# Kiro IDE Usage Documentation

This directory contains the Kiro IDE configuration files that demonstrate how Kiro was used throughout the development of the Life Simulator project.

## Design & Development Separation

This project uses a clean separation between design and implementation:

1. **Figma** - UI/UX design, prototyping, visual mockups
2. **IDE Kiro Agents** - Code implementation, precise edits, full verification
3. **Backup Folders** - Versioned backups before major changes

The `.kiro/` directory contains full audit trails showing agent-driven development.

## Directory Structure

```
.kiro/
├── hooks/              # Agent hooks that automate workflows
│   ├── log-tool-usage.json      # Logs all tool usage for audit trail
│   ├── log-file-operations.json # Logs file save operations
│   └── log-session-start.json   # Logs session start events
├── specs/              # Spec-driven development files
│   └── csrf-cookie-persistence/ # CSRF cookie persistence spec
│       ├── requirements.md
│       ├── design.md
│       └── tasks.md
└── steering/           # Steering documents that guide Kiro's responses
    ├── product.md      # Product vision and requirements
    ├── structure.md    # Architecture and code structure
    └── tech.md         # Technology stack and conventions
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

Three steering documents guide Kiro's behavior:

- **product.md**: Ensures Kiro understands the product vision and constraints
- **structure.md**: Enforces consistent code organization and naming
- **tech.md**: Specifies exact technology versions and patterns

These documents were created by reading the existing project structure and
documenting implicit conventions that Kiro should follow.

### 3. Agent Hooks

Three hooks track development activity for transparency:

- **log-tool-usage.json**: Records every Kiro tool call with timestamp and session ID
- **log-file-operations.json**: Logs all file save operations
- **log-session-start.json**: Logs each new session for timeline tracking

The logs are stored in `.kiro/logs/` and provide an audit trail of Kiro's
activities during development.

## Verification for Judges

To verify Kiro was used:

1. Check that `.kiro/` directory exists at project root (not in `.gitignore`)
2. Review spec files to see structured requirements → design → tasks workflow
3. Check steering documents for project-specific guidance
4. Review hook definitions to see automation workflows
5. Check `.kiro/logs/` for development activity timestamps

## Git Requirements

Per the Hackathon rules, do NOT add `.kiro/` to `.gitignore`. The directory
must be present in the public repository for judging.
