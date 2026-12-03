# TenderHaat — API Contract

## 1. Current Status

TenderHaat currently provides:
- **Authentication & Authorization Layer (`AuthController`, `SecurityConfig`, `JwtService`, `AuthService`):** Stateless Bearer JWT authentication, role-based route authorization (`ADMIN`, `BUYER`, `SELLER`), and `GlobalExceptionHandler.Problem` sanitized error responses. Detailed auth request/response payloads are specified in [AUTH_API_CONTRACT.md](AUTH_API_CONTRACT.md).
- **Database Schema & Persistence Layer (Flyway + JPA):** Versioned PostgreSQL migrations (`src/main/resources/db/migration/V1__init_schema.sql` and `V2__seed_roles.sql`), JPA entities (`com.tenderhaat.domain.model`), and Spring Data JPA repositories (`com.tenderhaat.domain.repository`).
- **Actuator Management Endpoints:** Health probes and Prometheus metrics.

> Tender, Bid, Evaluation, Approval, and Dashboard REST controllers are still pending implementation; their contracts will be added here as those controllers are merged.

---

## 2. Implemented Endpoints

### 2.1 Authentication Endpoints (`/api/auth`)

Implemented in `com.tenderhaat.controller.AuthController` using `com.tenderhaat.dto.AuthDtos`:

| Method | Path | Access | Request / Response | Notes |
| --- | --- | --- | --- | --- |
| `POST` | `/api/auth/register` | Public | `AuthDtos.RegisterRequest` -> `201 Created` (`AuthDtos.UserSummary`) | Allows `BUYER` or `SELLER` only (`ADMIN` returns `403 Forbidden`); `SELLER` requires non-blank `companyName` (`400 Bad Request`). Returns `503 Service Unavailable` until `AuthAccountGateway` is wired. |
| `POST` | `/api/auth/login` | Public | `AuthDtos.LoginRequest` -> `200 OK` (`AuthDtos.TokenResponse`) | Issues HMAC-SHA256 JWT (`Bearer`, `expiresInMinutes`). Returns `503 Service Unavailable` until `AuthAccountGateway` is wired. |
| `POST` | `/api/auth/logout` | Authenticated (`Bearer` JWT) | `Authorization` header -> `204 No Content` | Revokes the token `jti` via `RevokedTokenStore`. Returns `503 Service Unavailable` until `RevokedTokenStore` is wired. |
| `GET` | `/api/auth/me` | Authenticated (`Bearer` JWT) | `200 OK` (`AuthDtos.PrincipalView`) | Returns authenticated email, primary role, sorted authorities, and `authenticated: true`. |

### 2.2 Actuator & Static Endpoints

| Method | Path | Access | Source | Configuration Notes |
| --- | --- | --- | --- | --- |
| `GET` | `/actuator/health` | Public | `spring-boot-starter-actuator` | Exposed with `management.endpoint.health.probes.enabled: true` in `src/main/resources/application.yml` |
| `GET` | `/actuator/prometheus` | Public | `micrometer-registry-prometheus` | Exposed via `management.endpoints.web.exposure.include: health,prometheus` |
| `GET` | `/`, `/index.html`, `/app.js`, `/styles.css`, `/favicon.svg` | Public | Static resources | Served under strict Content-Security-Policy headers configured in `SecurityConfig` |

### 2.3 Security & Persistence Architecture Notes

- **Stateless Security:** `SecurityConfig` disables CSRF (Bearer-only, no cookies), sets `SessionCreationPolicy.STATELESS`, enforces role boundaries across `/api/admin/**` (`ADMIN`), `/api/tenders/**` (`BUYER` for writes / `/mine`), `/api/bids/**` (`SELLER`), `/api/evaluations/**` (`ADMIN`), and `/api/approvals/**` (`ADMIN` / `BUYER`), and returns JSON `Problem` payloads on `401`/`403`.
- **PostgreSQL & Flyway Schema:** Configured in `src/main/resources/application.yml` with `spring.jpa.hibernate.ddl-auto: validate` and `spring.flyway.enabled: true`.
  - `V1__init_schema.sql` creates 11 normalized tables: `organizations`, `users`, `roles`, `user_roles`, `tenders`, `bids`, `bid_evaluations`, `approval_decisions`, `contract_awards`, `revoked_tokens`, and `audit_logs`, with foreign-key constraints, unique constraints (`users.email`, `bids(tender_id, supplier_org_id)`, `revoked_tokens.token_jti`, etc.), and supporting indexes.
  - `V2__seed_roles.sql` seeds the canonical `ADMIN`, `BUYER`, and `SELLER` roles.
- **Sealed-Bid Confidentiality in Persistence:** `BidRepository` only exposes supplier-scoped queries (`findByTenderIdAndSupplierOrgId`, `findBySupplierOrgIdOrderBySubmittedAtDesc`) and post-closing status-scoped queries (`findOpenedBidsByTenderId` for `CLOSED`/`AWARDED` tenders, or `findByTenderIdAndTenderStatusIn`).
- **Pending Adapter Wiring:** `AuthAccountGateway` and `RevokedTokenStore` remain intentionally unimplemented in this layer; `UserRepository`, `RoleRepository`, and `RevokedTokenRepository` provide the query methods needed to wire them.

---

## 3. Contract Maintenance Policy

As domain controllers (`TenderController`, `BidController`, `EvaluationController`, `ApprovalController`, `DashboardController`) and adapter implementations are merged, each route, HTTP method, role requirement, request/response DTO, and error contract will be documented here directly from the merged Java source files.
