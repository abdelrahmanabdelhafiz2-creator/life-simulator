# Design — Schedule Events CRUD

## Architecture

This spec adds service and controller layers for the existing `ScheduleEvent` entity.

```
Frontend (localStorage → backend sync)
     ↓
ScheduleEventController (REST endpoints)
     ↓
ScheduleEventService (business logic, ownership)
     ↓
ScheduleEventRepository (Spring Data JPA)
     ↓
Hibernate → PostgreSQL
```

## Files to Create/Modify

### 1. New File: `ScheduleEventService.java`

**Path:** `backend/src/main/java/com/novaris/lifesimulator/service/ScheduleEventService.java`

**Responsibilities:**
- Validate request DTOs (title, times, dayOfWeek, frequency)
- Enforce ownership (filter by `currentUser.requireUserId()`)
- Map between DTOs and entities
- Return RFC 9457 Problem Details on errors
- Handle validation errors with `@Valid` and `BindingResult`

**Key Methods:**
```java
ScheduleEventResponse createScheduleEvent(Long userId, ScheduleEventRequest request)
List<ScheduleEventResponse> getScheduleEvents(Long userId, Pageable pageable)
ScheduleEventResponse updateScheduleEvent(Long userId, Long id, ScheduleEventRequest request)
void deleteScheduleEvent(Long userId, Long id)
List<ConflictResponse> getConflicts(Long userId, LocalDate date)
```

### 2. New File: `ScheduleEventController.java`

**Path:** `backend/src/main/java/com/novaris/lifesimulator/controller/ScheduleEventController.java`

**Endpoints:**
- `POST /api/v1/schedule-events` - Create
- `GET /api/v1/schedule-events` - List with pagination
- `GET /api/v1/schedule-events/conflicts?date={date}` - Conflict detection
- `PUT /api/v1/schedule-events/{id}` - Update
- `DELETE /api/v1/schedule-events/{id}` - Delete

**Annotations:**
- `@Valid` on request bodies
- `@RestController`, `@RequestMapping("/api/v1")`
- `@Secured` or Spring Security annotations if needed

### 3. New DTOs

**Create in `dto/schedule/`:**

```java
// ScheduleEventRequest.java (already exists, verify fields)
record ScheduleEventRequest(
    @NotBlank String title,
    @NotNull @FutureOrPresent Instant startTime,
    @NotNull @AfterInstant("startTime") Instant endTime,
    @Min(0) @Max(6) int dayOfWeek,
    @NotBlank String frequency,  // Validate: WEEKLY or BIWEEKLY
    @NotBlank String color
) {}

// ScheduleEventResponse.java (new)
record ScheduleEventResponse(
    UUID id,
    String title,
    Instant startTime,
    Instant endTime,
    int dayOfWeek,
    String frequency,
    String color,
    Instant createdAt,
    Instant updatedAt
) {}

// ConflictResponse.java (new - in conflict package)
record ConflictResponse(
    UUID eventId,
    String title,
    Instant startTime,
    Instant endTime,
    String conflictType,  // TIME_OVERLAP, GOAL_CONFLICT
    String message
) {}
```

## Validation Rules

### Request Validation
- `title`: non-blank, max 200 chars
- `startTime`: ISO 8601, must be in future or present
- `endTime`: ISO 8601, must be after `startTime`
- `dayOfWeek`: integer 0-6 (Sunday=0)
- `frequency`: "WEEKLY" or "BIWEEKLY"
- `color`: valid CSS hex color (#RRGGBB)

### Business Rules
- User can only access their own events
- No overlapping events on same day (unless same event ID for updates)
- `dayOfWeek` must match the actual day of `startTime`

## Database

### Existing Schema (no changes)

```sql
CREATE TABLE schedule_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    title VARCHAR(200) NOT NULL,
    start_time TIMESTAMPTZ NOT NULL,
    end_time TIMESTAMPTZ NOT NULL,
    day_of_week SMALLINT NOT NULL CHECK (day_of_week >= 0 AND day_of_week <= 6),
    frequency VARCHAR(10) NOT NULL CHECK (frequency IN ('WEEKLY', 'BIWEEKLY')),
    color VARCHAR(7) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_schedule_events_user_id ON schedule_events(user_id);
CREATE INDEX idx_schedule_events_day_of_week ON schedule_events(day_of_week);
```

### Entity Mapping

```java
@Entity
@Table(name = "schedule_events")
public class ScheduleEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private UUID id;
    
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;
    
    private String title;
    
    @Column(name = "start_time", nullable = false)
    private Instant startTime;
    
    @Column(name = "end_time", nullable = false)
    private Instant endTime;
    
    @Column(name = "day_of_week", nullable = false)
    private int dayOfWeek;
    
    private String frequency;
    private String color;
    
    @CreationTimestamp
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
    
    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
    
    // Getters/setters...
}
```

## Conflict Detection Logic

```java
// Service method to check conflicts
List<ConflictResponse> getConflicts(Long userId, LocalDate date) {
    // 1. Find all events on given date
    List<ScheduleEvent> events = repository.findByUserIdAndDayOfWeek(userId, dayOfWeek);
    
    // 2. Check time overlaps
    List<ConflictResponse> conflicts = new ArrayList<>();
    for (ScheduleEvent event : events) {
        if (timesOverlap(event, date)) {
            conflicts.add(new ConflictResponse(
                event.getId(),
                event.getTitle(),
                event.getStartTime(),
                event.getEndTime(),
                "TIME_OVERLAP",
                "Event overlaps with existing commitment"
            ));
        }
    }
    
    // 3. Check against user's weekly capacity
    // (this would integrate with UserPreferences and LifeGoals)
    
    return conflicts;
}
```

## Testing Strategy

### Integration Tests (`@SpringBootTest`)
```java
@Test
void canCreateScheduleEvent() {
    mockMvc.perform(post("/api/v1/schedule-events")
        .with(csrf())
        .contentType(APPLICATION_JSON)
        .content(json))
    .andExpect(status().isCreated())
    .andExpect(header().exists("Location"));
}

@Test
void cannotCreateEventWithEndTimeBeforeStartTime() {
    // Test validation error
    mockMvc.perform(post("/api/v1/schedule-events")
        .with(csrf())
        .contentType(APPLICATION_JSON)
        .content(badRequestJson))
    .andExpect(status().isBadRequest())
    .andExpect(jsonPath("$.title").value("Bad Request"));
}
```

### Unit Tests (`@ExtendWith(MockitoExtension.class)`)
```java
@Test
void throwsExceptionWhenEventDoesNotBelongToUser() {
    when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
    
    assertThrows(OwnershipException.class, () -> {
        service.createScheduleEvent(999L, validRequest);
    });
}
```

## Security

- **Ownership enforcement:** Every method filters by `currentUser.requireUserId()`
- **CSRF protection:** All POST/PUT/DELETE protected by existing config
- **Authentication:** All endpoints require session (handled by Spring Security)

## Migration Plan

1. Add service method validation (REQ-1 requirements)
2. Implement controller endpoints (REQ-2 REQ-4 REQ-5)
3. Add conflict detection (REQ-3)
4. Write integration tests (all acceptance criteria)
5. Write unit tests for service layer
6. Update frontend to use backend API

## Notes

- No Flyway migration needed (table already exists)
- No changes to `SecurityConfig`
- No changes to `ScheduleEvent` entity
- Reuse existing `CurrentUser` service for ownership
- Reuse `GlobalExceptionHandler` for Problem Details
