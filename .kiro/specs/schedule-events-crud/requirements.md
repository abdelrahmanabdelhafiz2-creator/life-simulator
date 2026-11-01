# Requirements — Schedule Events CRUD

## Background

The Life Simulator application needs to support recurring commitments (classes, work shifts, team meetings) that block time from the user's weekly schedule. These are stored as `ScheduleEvent` entities with start/end times, frequency patterns, and duration.

Currently, schedule events are only stored client-side in localStorage. This spec defines the backend API for full CRUD operations with server-side persistence.

## Current State

### Frontend
- Schedule events stored in `localStorage` under key `scheduleEvents`
- Events serialized as JSON with structure:
  ```javascript
  {
    id: "uuid-v4",
    title: string,
    startTime: string (ISO 8601),
    endTime: string (ISO 8601),
    dayOfWeek: number (0-6, Sunday=0),
    frequency: "WEEKLY" | "BIWEEKLY",
    color: string (CSS hex color),
    createdAt: string (ISO 8601),
    updatedAt: string (ISO 8601)
  }
  ```

### Backend
- `ScheduleEvent` entity exists with full JPA mapping
- `ScheduleEventRepository` exists with basic Spring Data methods
- No service layer or controller exposed yet
- Schema: `database/schema.sql` contains `schedule_events` table

## Requirements

### REQ-1 — Create schedule event

**Endpoint:** `POST /api/v1/schedule-events`

**Request:**
```json
{
  "title": "CS 101 Lecture",
  "startTime": "2026-11-03T09:00:00Z",
  "endTime": "2026-11-03T10:30:00Z",
  "dayOfWeek": 1,
  "frequency": "WEEKLY",
  "color": "#3498db"
}
```

**Response:** `201 Created` with full event including `id`, `createdAt`, `updatedAt`

**Rules:**
- User can only create events for themselves (enforced by ownership)
- Validate all required fields (title, startTime, endTime, dayOfWeek)
- startTime must be before endTime
- Day of week must be 0-6

### REQ-2 — Read schedule events

**Endpoint:** `GET /api/v1/schedule-events`

**Response:** `200 OK` with array of events

**Rules:**
- Return only user's events (enforced by ownership)
- Sort by dayOfWeek, then startTime
- Include pagination: `page`, `size`, `totalElements`

### REQ-3 — Update schedule event

**Endpoint:** `PUT /api/v1/schedule-events/{id}`

**Request:** Partial JSON with fields to update

**Response:** `200 OK` with updated event, or `404 Not Found`

**Rules:**
- User can only update their own events
- Validate startTime < endTime if both provided
- Do not allow updating `id`, `createdAt`, `updatedAt`

### REQ-4 — Delete schedule event

**Endpoint:** `DELETE /api/v1/schedule-events/{id}`

**Response:** `204 No Content`, or `404 Not Found`

**Rules:**
- User can only delete their own events
- Cascade delete is not needed (no foreign keys)

### REQ-5 — Conflict detection integration

**Endpoint:** `GET /api/v1/schedule-events/conflicts?date=2026-11-03`

**Response:** `200 OK` with array of conflicting events

**Rules:**
- Check for overlapping events on given date
- Include associated goals that conflict with available hours
- Return structured conflict data

### REQ-6 — Authentication required

All endpoints require authentication:
- `401 Unauthorized` if no session
- `403 Forbidden` if session expired
- `403 Forbidden` if event doesn't belong to authenticated user

### REQ-7 — Return RFC 9457 Problem Details on errors

On validation or business rule errors, return:
```json
{
  "type": "https://example.com/probs/bad-request",
  "title": "Bad Request",
  "status": 400,
  "detail": "Validation failed: startTime must be before endTime",
  "instance": "/api/v1/schedule-events"
}
```

### REQ-8 — No breaking changes

- Existing `ScheduleEvent` entity must not be modified
- No new database tables or columns
- No changes to `SecurityConfig`
- Keep existing test files unchanged

## Acceptance Criteria

- All 8 requirements pass integration test
- No existing tests broken
- Code follows project conventions (steering docs)
- OpenAPI documentation updated (if using Swagger)
