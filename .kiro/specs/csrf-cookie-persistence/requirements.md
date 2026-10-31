# Requirements — CSRF Cookie Persistence

## Background

The Life Simulator backend uses Spring Security's `CookieCsrfTokenRepository`
to protect all state-changing requests (POST, PUT, PATCH, DELETE) against
Cross-Site Request Forgery attacks. The frontend SPA reads the `XSRF-TOKEN`
cookie and sends its value in the `X-XSRF-TOKEN` request header.

A dedicated endpoint `GET /api/v1/auth/csrf` exists so that the frontend can
bootstrap the CSRF token on page load before making its first write request.
This endpoint is publicly accessible (no authentication required).

## Observed problem

`SecurityIntegrationTests.csrfIsRequiredForWritesButNotReads` fails with:

```
No cookie with name 'XSRF-TOKEN'
```

The test calls `GET /api/v1/auth/csrf`, asserts that the `XSRF-TOKEN` cookie
is present in the response, then uses the cookie value to make an authenticated
write request. The assertion fails because the cookie is not written.

This is not a test-environment-only problem. A browser client that calls the
endpoint to bootstrap its CSRF token will also receive no cookie, causing all
subsequent write requests to be rejected with `403 Forbidden`.

## Root cause (verified from source code inspection)

The `AuthController.csrf()` method injects `CsrfToken` as a method parameter
and calls `token.getToken()`. In Spring Security 6+ and 7, the injected
`CsrfToken` is backed by a deferred supplier. Calling `getToken()` resolves the
deferred value in memory but **does not instruct the repository to write the
cookie to the HTTP response**. The cookie is written by
`CookieCsrfTokenRepository.saveToken()`, which is never called on this path.

The Spring Security `CsrfFilter` writes the cookie automatically when it
detects there is no existing cookie. However, this is not guaranteed to fire on
the `/auth/csrf` endpoint in all request contexts (particularly MockMvc tests
with an active session), making the behavior environment-dependent and the test
intermittently failing.

**Evidence from source code:**

`AuthController.csrf()`:
```java
@GetMapping("/csrf")
ResponseEntity<Void> csrf(CsrfToken token) {
    token.getToken();  // ← resolves in-memory, does not write cookie
    return ResponseEntity.noContent().build();
}
```

`SecurityConfig.csrfTokenRepository()`:
```java
@Bean
CookieCsrfTokenRepository csrfTokenRepository() {
    CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
    repository.setCookiePath("/");
    return repository;
}
```

No `saveToken()` is called in `AuthController.csrf()`.

## Requirements

### REQ-1 — The CSRF endpoint must write the cookie

`GET /api/v1/auth/csrf` must write the `XSRF-TOKEN` cookie to every response,
regardless of whether the request already carries an existing CSRF cookie.

Rationale: The endpoint's only purpose is to ensure the client has the token.
It must be idempotent and always produce the cookie.

### REQ-2 — Cookie attributes must be preserved

The written cookie must preserve all existing attributes set by
`CookieCsrfTokenRepository.withHttpOnlyFalse()`:
- `HttpOnly = false` (JavaScript must be able to read it)
- `Path = /`
- `SameSite = Lax` (inherited from session cookie config)
- `Secure` as configured by `LIFESIMULATOR_SESSION_COOKIE_SECURE`

### REQ-3 — The endpoint must remain publicly accessible

`GET /api/v1/auth/csrf` must not require authentication. It is called before
login to bootstrap CSRF for the registration and login forms themselves.

### REQ-4 — The endpoint must return 204 No Content

The response body must remain empty. The cookie is the only output.

### REQ-5 — CSRF protection must not be weakened

The fix must not:
- Disable CSRF protection globally or for any route.
- Switch from `CookieCsrfTokenRepository` to a stateful server-side store.
- Remove or bypass the `SpaCsrfTokenRequestHandler`.
- Make the `XSRF-TOKEN` cookie `HttpOnly` (which would break the SPA client).

### REQ-6 — Existing CSRF enforcement must pass regression tests

After the fix, all existing assertions in
`SecurityIntegrationTests.csrfIsRequiredForWritesButNotReads` must pass:

1. `POST /api/v1/goals` without a CSRF token must return `403 Forbidden`.
2. `GET /api/v1/goals` without a CSRF token must return `200 OK`.
3. `POST /api/v1/goals` with a CSRF token from MockMvc `csrf()` must return
   `201 Created`.
4. `GET /api/v1/auth/csrf` must return `204 No Content`.
5. The response to `GET /api/v1/auth/csrf` must set the `XSRF-TOKEN` cookie.
6. The `XSRF-TOKEN` cookie must have `httpOnly = false`.
7. The `XSRF-TOKEN` cookie path must be `/`.
8. A subsequent `POST /api/v1/goals` using the cookie value in the
   `X-XSRF-TOKEN` header must return `201 Created`.

### REQ-7 — No new dependencies

The fix must use only APIs already available in Spring Security 7 and Spring
Boot 4.0.9. No new Maven dependencies may be added.
