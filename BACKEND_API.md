# Backend REST API Reference

The complete, verified API reference moved to **[docs/API_CONTRACTS.md](docs/API_CONTRACTS.md)** so that there is exactly one copy to keep correct. It lists every endpoint, request and response fields, authentication and CSRF rules, and the full error catalog.

Related documents:

| Topic | Document |
|---|---|
| Calculation and conflict rules (weekly time, money, the seven conflict rules, scenarios) | [docs/BUSINESS_LOGIC.md](docs/BUSINESS_LOGIC.md) |
| How requests flow through the system | [docs/DATA_FLOW.md](docs/DATA_FLOW.md) |
| Architecture | [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) |

Quick facts: base URL `http://localhost:8080/api/v1`; session cookie authentication (`JSESSIONID`); every non-GET request needs the `X-XSRF-TOKEN` header (value from the `XSRF-TOKEN` cookie set by `GET /auth/csrf`); errors are RFC 9457 `application/problem+json` with a `code` and a `requestId`.
