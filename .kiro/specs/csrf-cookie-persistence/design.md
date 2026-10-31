# Design — CSRF Cookie Persistence

## Existing Spring Security CSRF configuration

### Repository: `CookieCsrfTokenRepository`

Declared in `SecurityConfig`:

```java
@Bean
CookieCsrfTokenRepository csrfTokenRepository() {
    CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
    repository.setCookiePath("/");
    return repository;
}
```

`withHttpOnlyFalse()` configures the repository to write cookies with
`HttpOnly=false` so the JavaScript client can read the value. `setCookiePath("/")`
ensures the cookie is sent on every request path.

The repository is wired into the security filter chain:

```java
.csrf(csrf -> csrf
    .csrfTokenRepository(csrfTokenRepository())
    .csrfTokenRequestHandler(new SpaCsrfTokenRequestHandler()))
```

### Request handler: `SpaCsrfTokenRequestHandler`

A custom inner class in `SecurityConfig`:

```java
private static final class SpaCsrfTokenRequestHandler implements CsrfTokenRequestHandler {

    private final CsrfTokenRequestHandler plain = new CsrfTokenRequestAttributeHandler();
    private final CsrfTokenRequestHandler xor  = new XorCsrfTokenRequestAttributeHandler();

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
                       Supplier<CsrfToken> csrfToken) {
        csrfToken.get();
        xor.handle(request, response, csrfToken);
    }

    @Override
    public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken csrfToken) {
        String headerValue = request.getHeader(csrfToken.getHeaderName());
        return (headerValue != null && !headerValue.isBlank() ? plain : xor)
                .resolveCsrfTokenValue(request, csrfToken);
    }
}
```

**Purpose:** Resolves the CSRF token from the `X-XSRF-TOKEN` header for SPA
fetch requests (using the plain, unmasked token) or from the form field for
traditional submissions (using the XOR-masked token). This dual-mode handler
supports both usage patterns without weakening either.

### `CsrfFilter` behavior

Spring Security's `CsrfFilter` runs on every request. It:
1. Calls `csrfTokenRepository.loadDeferredToken(request, response)` to obtain a
   `DeferredCsrfToken`.
2. Stores the deferred token as a request attribute.
3. On write methods (POST/PUT/PATCH/DELETE), resolves the token and validates it
   against the submitted value.
4. The `CookieCsrfTokenRepository.loadDeferredToken()` implementation writes the
   cookie to the response **lazily**, only when the deferred token is first
   accessed and no existing valid cookie is present.

### Current endpoint implementation (verified defect)

```java
// AuthController.java
@GetMapping("/csrf")
ResponseEntity<Void> csrf(CsrfToken token) {
    token.getToken();
    return ResponseEntity.noContent().build();
}
```

`CsrfToken token` is resolved by Spring MVC's argument resolver, which pulls
the `CsrfToken` from the request attribute set by `CsrfFilter`. This is the
**attribute value**, not the deferred token itself. Whether the cookie was
already written depends on whether `CsrfFilter` triggered the lazy write before
this controller method executes.

In practice:
- In a browser with no existing cookie, `CsrfFilter` may write the cookie
  before the controller runs — behavior is correct but unguaranteed.
- In MockMvc integration tests with an active session, the deferred token may
  already be "loaded" from a prior request, so the lazy write is skipped.
- This makes the test fail non-deterministically depending on request ordering.

## Root cause (confirmed from source inspection)

The controller does not explicitly force the `XSRF-TOKEN` cookie to be written.
It relies on `CsrfFilter`'s lazy write, which is not guaranteed on every request.

## Proposed fix

### Approach

Inject `CsrfTokenRepository` into `AuthController` and use
`loadDeferredToken(request, response)` to obtain the live deferred token, then
call `getToken()` on it. This is the correct Spring Security 6+/7 API for
forcing the cookie to be written.

`loadDeferredToken()` returns a `DeferredCsrfToken` whose implementation in
`CookieCsrfTokenRepository` writes the cookie to the response when the token
is first accessed via `getToken()`. This is the same mechanism `CsrfFilter`
uses internally.

### Changed file

`backend/src/main/java/com/novaris/lifesimulator/controller/AuthController.java`

#### Before

```java
@GetMapping("/csrf")
ResponseEntity<Void> csrf(CsrfToken token) {
    token.getToken();
    return ResponseEntity.noContent().build();
}
```

#### After

```java
@GetMapping("/csrf")
ResponseEntity<Void> csrf(HttpServletRequest request, HttpServletResponse response) {
    csrfTokenRepository.loadDeferredToken(request, response).getToken();
    return ResponseEntity.noContent().build();
}
```

The `CsrfTokenRepository` bean is injected via constructor:

```java
private final AuthService authService;
private final CsrfTokenRepository csrfTokenRepository;

public AuthController(AuthService authService, CsrfTokenRepository csrfTokenRepository) {
    this.authService = authService;
    this.csrfTokenRepository = csrfTokenRepository;
}
```

### Why this is correct

- `CookieCsrfTokenRepository.loadDeferredToken()` returns a `DeferredCsrfToken`
  that, when `getToken()` is called, checks whether the current response already
  has the cookie set. If not, it calls `saveToken()` internally, writing the
  cookie.
- This guarantees the cookie is written on every call to `GET /auth/csrf`,
  regardless of request context or prior filter execution.
- No security weakening: CSRF protection remains active on all write methods.
  The endpoint itself is a GET and is not subject to CSRF validation.
- No new dependencies: `CsrfTokenRepository` is already in the classpath.
- The `SpaCsrfTokenRequestHandler` is untouched.

### What does not change

- `SecurityConfig` — no changes.
- `SpaCsrfTokenRequestHandler` — no changes.
- `CookieCsrfTokenRepository` bean — no changes.
- Cookie attributes (`httpOnly=false`, `path=/`) — no changes.
- All other controller methods — no changes.
- The `csrf()` method signature changes from `CsrfToken token` injection to
  `HttpServletRequest` + `HttpServletResponse` injection — the behavior is
  equivalent but now guaranteed.

## Test impact

`SecurityIntegrationTests.csrfIsRequiredForWritesButNotReads` currently asserts:

```java
MvcResult csrfResult = mockMvc.perform(get("/api/v1/auth/csrf"))
    .andExpect(status().isNoContent())
    .andExpect(cookie().exists("XSRF-TOKEN"))
    .andExpect(cookie().httpOnly("XSRF-TOKEN", false))
    .andExpect(cookie().path("XSRF-TOKEN", "/"))
    .andReturn();
```

After the fix, all three cookie assertions will pass. The rest of the test
(using the cookie value for a subsequent POST) will also pass as before.

No new test code is needed unless additional edge cases are added as part of
this spec (see tasks.md).
