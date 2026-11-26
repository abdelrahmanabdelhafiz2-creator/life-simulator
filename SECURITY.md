# Security Architecture

1. **Authentication & Sessions**: Stateful HTTP sessions (`JSESSIONID`, `HttpOnly`, `SameSite=Lax`, 30m idle timeout) with `ChangeSessionIdAuthenticationStrategy` to prevent session fixation.
2. **CSRF Protection**: `CookieCsrfTokenRepository` (`XSRF-TOKEN`) + custom `SpaCsrfTokenRequestHandler` supporting plain header tokens (`X-XSRF-TOKEN`) and XOR form tokens.
3. **Password & Secret Hashing**: BCrypt (`BCryptPasswordEncoder`) for user passwords and normalized security-question answers. Reset tokens are 32-byte `SecureRandom` values hashed with `SHA-256` before storage and compared in constant time (`MessageDigest.isEqual`).
4. **Concurrency & Locking**: Pessimistic write locks (`LockModeType.PESSIMISTIC_WRITE`) protect security-question updates, password-reset token redemption, goal dependency graph updates, and account deletion.
5. **Ownership Enforcement**: Every service method resolves the owner exclusively from `CurrentUserService.requireUserId()` and never trusts client-supplied user IDs.
6. **Account Deletion**: Requires re-entering the current password and typing `DELETE`, deletes all owned records via PostgreSQL `ON DELETE CASCADE`, retains anonymized audit history (`ON DELETE SET NULL`), and invalidates the HTTP session.
7. **Structured & Audit Logging**: Every HTTP request receives an `X-Request-Id` correlation header logged via SLF4J MDC. Passwords, hashes, security answers, reset tokens, and session IDs are never written to application or audit logs.

## Reporting a Vulnerability

No dedicated security contact email has been published in this repository yet (`[owner input required]`). Until a security disclosure address or GitHub Security Advisory channel is added by the repository owner ([GitHub profile](https://github.com/abdelrahmanabdelhafiz2-creator)), please avoid posting exploit details in public issues.
