# Design & Development Workflow

## Overview

This document describes how design and development were separated in the Life Simulator project, with IDE Kiro agents making all code edits.

## Design Phase (Figma)

### Tool: Figma
- **Purpose:** UI/UX design, prototyping, visual mockups
- **Files:** UI screens, component library, interaction flows
- **Output:** High-fidelity designs ready for implementation

### Design Features:
- Authentication flows (register, login, password recovery)
- Goals dashboard (create, edit, track progress)
- Budget tracking (income/expense entry, summary)
- Conflict detection visualizations
- What-If scenario simulation interface

## Development Phase (IDE Kiro Agents)

### Tool: Kiro IDE
- **Purpose:** Code implementation, refactoring, testing
- **Agents:** Custom agents delegate tasks and make precise edits
- **Workflow:** Agents read files, make changes, verify results

### Agent Workflow:
```
1. Agent reads Figma design reference
2. Agent locates relevant backend/frontend file
3. Agent makes surgical edit (no copy-paste)
4. Agent verifies compilation
5. Agent logs change to .kiro/logs/
```

## Backup Strategy

### Folder Structure:
```
Life-Simulator/
├── backend/              # Current implementation
├── frontend/             # Current implementation
├── database/             # Schema and migrations
├── backups/              # Versioned backups (auto-created)
│   ├── backup-2026-11-01/
│   ├── backup-2026-11-02/
│   └── ...
└── .kiro/                # Kiro configuration (required)
```

### Backup Naming:
- Format: `backup-YYYY-MM-DD`
- Created before major changes
- Preserves working state before edits

## IDE Kiro Advantages

### Why not manual editing?

| Manual Editing | IDE Kiro Agents |
|----------------|-----------------|
| Copy-paste errors | Surgical precision |
| Hard to track changes | Full audit trail |
| Risk of data loss | Automatic backups |
| Time-consuming | Parallel task execution |

### Benefits:

1. **Safety:** No accidental data loss
2. **Traceability:** Every change logged
3. **Speed:** Agents work in parallel
4. **Consistency:** Follows steering docs
5. **Verifiable:** Judges can see agent activity

## Audit Trail

### Logs Directory: `.kiro/logs/`

Files:
- `tool_usage.log` - All Kiro tool calls
- `file_operations.log` - File read/write/modify events
- `agent_usage.log` - Agent execution details
- `session.log` - Session start/end events

### Log Format:
```json
{
  "timestamp": "2026-11-01T10:30:15Z",
  "event": "file_write",
  "filePath": "backend/src/main/java/com/novaris/lifesimulator/controller/AuthController.java",
  "agent": "general-task-execution",
  "durationMs": 890
}
```

## Verification for Judges

To verify agent-driven development:

1. Check `.kiro/logs/` for agent activity timestamps
2. Review agent execution order in `agent_usage.log`
3. Verify backup folders exist for major changes
4. Confirm Figma design files match implementation

## Git Requirements

Per the Hackathon rules:
- `.kiro/` directory **must NOT** be in `.gitignore`
- `.kiro/logs/` provides transparency for judging
- Backup folders are for developer safety only
