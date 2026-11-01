# Kiro Crew Steering

## Overview

This steering document defines how Kiro Crew (sub-agents) should be used in the Life Simulator project.

## Available Agents

### context-gatherer
**Purpose:** Explore unfamiliar code areas before making changes

**When to use:**
- Adding new features to unknown modules
- Investigating bugs across multiple files
- Understanding complex relationships before refactoring

**Prompt should include:**
- The specific files or modules to explore
- The decision points or questions to answer
- The context needed for implementation

### custom-agent-creator
**Purpose:** Create specialized agents for recurring tasks

**When to use:**
- Building reusable workflows (e.g., "Spring Boot CRUD generator")
- Creating domain-specific assistants (e.g., "Security auditor")
- Automating repetitive development patterns

### general-task-execution
**Purpose:** Delegate well-defined subtasks

**When to use:**
- Parallelizing independent work streams
- Offloading file operations or data processing
- Handling tasks that don't require main context

## Agent Usage Guidelines

### 1. Use context-gatherer before writing new code

**Bad:**
```
User: Add schedule event validation to the budget controller
[Directly edits files without understanding existing patterns]
```

**Good:**
```
User: Add schedule event validation to the budget controller
context-gatherer: Explore BudgetController and related services
→ Returns analysis of validation patterns
→then edits safely
```

### 2. Use general-task-execution for parallel work

**Example:**
```
User: Create DTOs for schedule events and budget entries
→ general-task-execution: Create budget DTOs
→ general-task-execution: Create schedule DTOs
→ Main agent: Create service layer
```

### 3. Use custom-agent-creator for team-wide patterns

**Example:**
```
User: Create a reusable "entity-to-response" generator
→ custom-agent-creator: Define prompt for DTO generation
→ Agent saved for future use
```

## Hook Integration

The `log-agent-usage.json` hook tracks:
- Agent name
- Task description
- Duration in milliseconds

This data helps:
- Measure team efficiency
- Identify slow patterns that need optimization
- Track which agents are most valuable

## Best Practices

1. **Always use context-gatherer for unfamiliar modules** - prevents breaking existing patterns
2. **Parallelize with general-task-execution** - multiple agents work simultaneously
3. **Log everything** - hooks provide audit trail for judging
4. **Document agent usage** - add to task.md files for transparency

## Example: Schedule Events Feature

```markdown
# Tasks — Schedule Events CRUD

## Agent Assignment

- **context-gatherer** (Task 1): Explore existing controllers for patterns
- **general-task-execution** (Task 2): Create DTOs in parallel
- **general-task-execution** (Task 3): Implement service methods
- **Main agent** (Task 4): Wire everything together

## Hook Logs

```
2026-11-01 10:30:15 - Agent: context-gatherer - Task: Explore controller patterns - Duration: 1250ms
2026-11-01 10:32:45 - Agent: general-task-execution - Task: Create DTOs - Duration: 890ms
2026-11-01 10:34:20 - Agent: general-task-execution - Task: Implement service - Duration: 1500ms
```
```
