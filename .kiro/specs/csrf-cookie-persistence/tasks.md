# Tasks — CSRF Cookie Persistence

## Status legend
- `[ ]` Not started
- `[~]` In progress
- `[x]` Complete (implemented and verified)

---

## Task 1 — Verify the root cause in AuthController

- [ ] Confirm that `AuthController.csrf()` injects `CsrfToken` as a method parameter rather than calling `loadDeferredToken(request, response)`.
- [ ] Confirm that `token.getToken()` on the injected parameter does not call `CookieCsrfTokenRepository.saveToken()`.
- [ ] Confirm that the test assertion `cookie().exists("XSRF-TOKEN")` fails before the fix.

**Acceptance:** Source read confirms the pattern. Test run confirms the failure.

---

## Task 2 — Fix AuthController.csrf() to force cookie issuance

**File:** `backend/src/main/java/com/novaris/lifesimulator/controller/AuthController.java`

- [ ] Add `CsrfTokenRepository` as a constructor parameter in `AuthController`.
- [ ] Change the `csrf()` method signature from `CsrfToken token` to
      `HttpServletRequest request, HttpServletResponse response`.
- [ ] Replace `token.getToken()` with
      `csrfTokenRepository.loadDeferredToken(request, response).getToken()`.
- [ ] Add the required import:
      `org.springframework.security.web.csrf.CsrfTokenRepository`.
- [ ] Add the required imports:
      `jakarta.servlet.http.HttpServletRequest`,
      `jakarta.servlet.http.HttpServletResponse`.

**Constraints:**
- Do not modify `SecurityConfig`.
- Do not change any other method in `AuthController`.
- Do not disable CSRF or weaken any cookie attributes.

**Acceptance:** The method compiles. No other files require changes.

---

## Task 3 — Run the focused CSRF test

- [ ] Run `SecurityIntegrationTests.csrfIsRequiredForWritesButNotReads` against
      a live PostgreSQL database.
- [ ] Confirm `cookie().exists("XSRF-TOKEN")` passes.
- [ ] Confirm `cookie().httpOnly("XSRF-TOKEN", false)` passes.
- [ ] Confirm `cookie().path("XSRF-TOKEN", "/")` passes.
- [ ] Confirm the full test sequence passes:
      - POST without token → 403
      - GET without token → 200
      - POST with MockMvc csrf() → 201
      - GET /auth/csrf → 204 + cookie
      - POST with cookie value in X-XSRF-TOKEN header → 201

**Command:**
```powershell
cd D:\hackathon\Life-Simulator\backend
.\mvnw.cmd test -Dtest=SecurityIntegrationTests#csrfIsRequiredForWritesButNotReads
```

**Acceptance:** Test passes with no modifications to `SecurityConfig` or test code.

---

## Task 4 — Run the full test suite

- [ ] Run all tests and confirm no regressions were introduced.

**Command:**
```powershell
cd D:\hackathon\Life-Simulator\backend
.\mvnw.cmd test
```

**Acceptance:** All tests that were passing before Task 2 continue to pass.
`SecurityIntegrationTests.csrfIsRequiredForWritesButNotReads` now also passes.

---

## Task 5 — Add edge-case regression tests (optional, recommended)

- [ ] Add a test method to `SecurityIntegrationTests` that calls
      `GET /api/v1/auth/csrf` on an **unauthenticated** request (no session)
      and asserts:
      - Status 204 No Content.
      - `XSRF-TOKEN` cookie is set.
      - `XSRF-TOKEN` cookie is not HttpOnly.
- [ ] Add a test method that calls `GET /api/v1/auth/csrf` on a request that
      **already has** an `XSRF-TOKEN` cookie and asserts:
      - Status 204 No Content.
      - A `XSRF-TOKEN` cookie is still present in the response (refresh/replace).

**Rationale:** The existing test only covers the case with an authenticated session. These cases verify the endpoint works for the bootstrap flow (no session yet) and is idempotent (cookie already exists).

**Acceptance:** Both new tests pass without modifying `SecurityConfig`.
