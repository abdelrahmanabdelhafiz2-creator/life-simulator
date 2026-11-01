# Tasks — Schedule Events CRUD

## Status Legend
- `[ ]` Not started
- `[~]` In progress
- `[x]` Complete (implemented and verified)

---

## Phase 1: Backend Service Layer

### Task 1.1 — Create DTOs

- [ ] Create `ScheduleEventRequest.java` with validation annotations
- [ ] Create `ScheduleEventResponse.java` (record with UUID fields)
- [ ] Create `ConflictResponse.java` in `dto/conflict/` package

**Acceptance:** DTOs compile, validation annotations present, no external dependencies added.

### Task 1.2 — Create ScheduleEventService

- [ ] Add `createScheduleEvent()` method with validation
- [ ] Add `getScheduleEvents()` with pagination
- [ ] Add `updateScheduleEvent()` method
- [ ] Add `deleteScheduleEvent()` method
- [ ] Add `getConflicts()` method for conflict detection
- [ ] Enforce ownership using `currentUser.requireUserId()`

**Constraints:**
- No changes to `ScheduleEvent` entity
- No changes to `SecurityConfig`
- Use `@Valid` for request validation
- Return Problem Details on validation errors

**Acceptance:** Service compiles, all methods implemented with ownership enforcement.

### Task 1.3 — Add Repository Methods

- [ ] Add `findByUserIdAndDayOfWeek(Long userId, int dayOfWeek)` to repository
- [ ] Add pagination support to `findAll()` method

**Acceptance:** Repository methods compile and return correct types.

---

## Phase 2: Controller Layer

### Task 2.1 — Create ScheduleEventController

- [ ] Add `@RestController` and `@RequestMapping("/api/v1/schedule-events")`
- [ ] Add `POST /` endpoint (create)
- [ ] Add `GET /` endpoint (list with pagination)
- [ ] Add `GET /conflicts` endpoint (conflict detection)
- [ ] Add `PUT /{id}` endpoint (update)
- [ ] Add `DELETE /{id}` endpoint (delete)

**Acceptance:** All 5 endpoints compile, accept proper request types, return correct responses.

### Task 2.2 — Integration with Existing Code

- [ ] Inject `ScheduleEventService` into controller
- [ ] Handle `CurrentUser` injection for ownership
- [ ] Map DTOs to entities (and vice versa)

**Acceptance:** Controller uses service methods, no ownership bypass.

---

## Phase 3: Testing

### Task 3.1 — Unit Tests

- [ ] Test `createScheduleEvent()` with valid data
- [ ] Test `createScheduleEvent()` with invalid data (validation errors)
- [ ] Test `getScheduleEvents()` returns user-specific events
- [ ] Test `updateScheduleEvent()` prevents ownership bypass
- [ ] Test `deleteScheduleEvent()` enforces ownership
- [ ] Test `getConflicts()` returns proper conflict data

**Acceptance:** All unit tests pass with no external database.

### Task 3.2 — Integration Tests

- [ ] Test complete CRUD flow via REST endpoints
- [ ] Test CSRF protection works on POST/PUT/DELETE
- [ ] Test 401 returned when not authenticated
- [ ] Test 403 returned when accessing another user's event
- [ ] Test 404 returned for non-existent event

**Acceptance:** All integration tests pass with live PostgreSQL database.

---

## Phase 4: Documentation & Polish

### Task 4.1 — Update Documentation

- [ ] Update `database/README.md` with `schedule_events` table documentation
- [ ] Add OpenAPI documentation for new endpoints (if using Swagger)
- [ ] Update frontend README with API usage examples

### Task 4.2 — Cleanup

- [ ] Remove any temporary files
- [ ] Format code with project formatter
- [ ] Run `mvn compile` and verify no errors
- [ ] Run `mvn test` and verify all tests pass

---

## Bonus Tasks (For Extra Points)

### Task B.1 — Conflict Visualization

- [ ] Add frontend endpoint to highlight conflicting events on calendar
- [ ] Return conflict count in `GET /schedule-events` response
- [ ] Add color coding for conflicting events

### Task B.2 — Performance Optimization

- [ ] Add caching for user's schedule events
- [ ] Optimize conflict detection query with proper indexing
- [ ] Add query timeout for large datasets

### Task B.3 — Advanced Validation

- [ ] Validate `frequency` is one of: WEEKLY, BIWEEKLY
- [ ] Validate `color` is valid CSS hex color
- [ ] Prevent creation of events with `endTime <= startTime`

**Acceptance:** All bonus tasks implemented, tested, and documented.

---

## Acceptance Criteria Summary

| Task | Status | Notes |
|------|--------|-------|
| All 5 REST endpoints implemented | [ ] | POST, GET (list), GET (conflicts), PUT, DELETE |
| Ownership enforcement on all endpoints | [ ] | No user can access another user's events |
| Validation on all input data | [ ] | Request DTOs use `@Valid` and Bean Validation |
| Integration tests passing | [ ] | Live PostgreSQL database |
| No breaking changes to existing code | [ ] | Existing tests still pass |
| Documentation updated | [ ] | README and API docs |
