# TenderHaat — API Contract

## 1. Current Status

TenderHaat currently provides:
- **Authentication & Authorization Layer (`AuthController`, `SecurityConfig`, `JwtService`, `AuthService`):** Stateless Bearer JWT authentication, role-based route authorization (`ADMIN`, `BUYER`, `SELLER`), and `GlobalExceptionHandler.Problem` sanitized error responses. Detailed auth request/response payloads are specified in [AUTH_API_CONTRACT.md](AUTH_API_CONTRACT.md).
- **Database Schema & Persistence Layer (Flyway + JPA):** Versioned PostgreSQL migrations (`src/main/resources/db/migration/V1__init_schema.sql` and `V2__seed_roles.sql`), JPA entities (`com.tenderhaat.domain.model`), and Spring Data JPA repositories (`com.tenderhaat.domain.repository`).
- **Tender Management Layer (`TenderController`, `TenderService`, `TenderStateMachine`, `TenderSpecifications`):** Buyer-owned draft CRUD, publishing, post-deadline closing, pre-award cancellation, and public specification-filtered tender browsing across the five persisted `TenderStatus` values (`DRAFT`, `PUBLISHED`, `CLOSED`, `AWARDED`, `CANCELLED`).
- **Sealed Bidding Layer (`BidController`, `BidService`, `BidValidationChain`):** Seller bid submission, own-bid viewing, updates, soft withdrawal/resubmission before deadline via Chain of Responsibility validation, and strict pre-closing confidentiality.
- **Actuator Management Endpoints:** Health probes and Prometheus metrics.

> Evaluation, Approval, and Dashboard REST controllers are still pending implementation; their contracts will be added here as those controllers are merged.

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

### 2.2 Tender Management Endpoints (`/api/tenders`)

Implemented in `com.tenderhaat.controller.TenderController` using `com.tenderhaat.dto.TenderDtos`, `com.tenderhaat.service.TenderService`, `com.tenderhaat.pattern.TenderStateMachine`, and `com.tenderhaat.pattern.TenderSpecifications`:

| Method | Path | Access | Request / Response | Notes |
| --- | --- | --- | --- | --- |
| `POST` | `/api/tenders` | `BUYER` (with buyer org) | `TenderDtos.CreateTenderRequest` -> `201 Created` (`TenderDtos.TenderDetailResponse`) | Creates a `DRAFT` tender owned by the caller's buyer organization. Rejects non-future UTC deadlines, non-positive budgets (`400`), or duplicate `tenderCode` (`409`). |
| `GET` | `/api/tenders` | Public | Optional query params `status`, `keyword`, `minBudget`, `maxBudget`, `openOnly` -> `200 OK` (`List<TenderDtos.TenderSummaryResponse>`) | Uses `TenderSpecifications.buildPublicBrowseSpec` to expose only `PUBLISHED`, `CLOSED`, and `AWARDED` tenders (`DRAFT` and `CANCELLED` never appear, even if requested via `?status=`). |
| `GET` | `/api/tenders/mine` | `BUYER` | Optional query params `status`, `keyword` -> `200 OK` (`List<TenderDtos.TenderSummaryResponse>`) | Lists all tenders belonging to the authenticated buyer's organization (`DRAFT`, `PUBLISHED`, `CLOSED`, `AWARDED`, `CANCELLED`). |
| `GET` | `/api/tenders/{id}` | Public (scoped) | `200 OK` (`TenderDtos.TenderDetailResponse`) | `PUBLISHED`/`CLOSED`/`AWARDED` are public; `DRAFT` is accessible only to the owning `BUYER` org (`403` otherwise); `CANCELLED` is accessible only to the owning `BUYER` org or `ADMIN` (`403` otherwise). |
| `PUT` | `/api/tenders/{id}` | Owning `BUYER` | `TenderDtos.UpdateTenderRequest` -> `200 OK` (`TenderDtos.TenderDetailResponse`) | Updates title, description, deadline, and budget for `DRAFT` tenders only. Rejects non-owners (`403`), non-draft tenders (`409`), and invalid deadlines/budgets (`400`). |
| `DELETE` | `/api/tenders/{id}` | Owning `BUYER` | `204 No Content` | Deletes a `DRAFT` tender owned by the caller's org. Rejects non-owners (`403`) and non-draft tenders (`409`). |
| `POST` | `/api/tenders/{id}/publish` | Owning `BUYER` | `200 OK` (`TenderDtos.TenderDetailResponse`) | Transitions `DRAFT -> PUBLISHED` via `TenderStateMachine` if inputs and future deadline are valid; records `TENDER_PUBLISHED` in `audit_logs`. |
| `POST` | `/api/tenders/{id}/close` | Owning `BUYER` | `200 OK` (`TenderDtos.TenderDetailResponse`) | Transitions `PUBLISHED -> CLOSED` via `TenderStateMachine` only when UTC `now >= submissionDeadline` (`409` if premature or invalid state); records `TENDER_CLOSED` in `audit_logs`. |
| `POST` | `/api/tenders/{id}/cancel` | Owning `BUYER` | Optional `TenderDtos.CancelTenderRequest` -> `200 OK` (`TenderDtos.TenderDetailResponse`) | Transitions `DRAFT`, `PUBLISHED`, or `CLOSED` -> `CANCELLED` (`409` for terminal `AWARDED`/`CANCELLED`); records `TENDER_CANCELLED` in `audit_logs`. |

### 2.3 Sealed Bidding Endpoints (`/api/bids`)

Implemented in `com.tenderhaat.controller.BidController` using `com.tenderhaat.dto.BidDtos`, `com.tenderhaat.service.BidService`, and the Chain of Responsibility validation pipeline (`com.tenderhaat.pattern.BidValidationChain`):

| Method | Path | Access | Request / Response | Notes |
| --- | --- | --- | --- | --- |
| `POST` | `/api/bids` | `SELLER` (with supplier org) | `BidDtos.SubmitBidRequest` -> `201 Created` (`BidDtos.BidResponse`) | Submits a sealed bid on a `PUBLISHED` tender strictly before `submissionDeadline`. Enforces `amount > 0`, `amount <= estimatedBudget`, non-blank `technicalProposal`, no self-bidding on own buyer org, and one active bid per `(tender_id, supplier_org_id)` (`409` on duplicate active bid; reactivates a prior `WITHDRAWN` bid if before deadline). Logs masked `AuditLog` without price/proposal text. |
| `GET` | `/api/bids/mine` | `SELLER` | `200 OK` (`List<BidDtos.BidResponse>`) | Lists only bids belonging to the authenticated seller's supplier organization. |
| `GET` | `/api/bids/{id}` | `SELLER` (own) / `BUYER` (owner, post-close) / `ADMIN` (post-close) | `200 OK` (`BidDtos.BidResponse`) | `SELLER` can view only their own organization's bid (`403` for competitors). `BUYER` (owning org only) and `ADMIN` can view only after `submissionDeadline` and tender closure (`CLOSED` or `AWARDED`), excluding `WITHDRAWN` bids (`403` otherwise). |
| `PUT` | `/api/bids/{id}` | Owning `SELLER` | `BidDtos.UpdateBidRequest` -> `200 OK` (`BidDtos.BidResponse`) | Updates amount and technical proposal for an active `SUBMITTED` bid while tender is `PUBLISHED` and before `submissionDeadline` (`403` for non-owner, `409` if withdrawn/closed/expired). |
| `DELETE` | `/api/bids/{id}` | Owning `SELLER` | `204 No Content` | Soft-withdraws an active `SUBMITTED` bid (`BidStatus.WITHDRAWN`) while tender is `PUBLISHED` and before `submissionDeadline` (`403` for non-owner, `409` if already withdrawn/closed/expired). |
| `GET` | `/api/bids/tender/{tenderId}` | Owning `BUYER` or `ADMIN` | `200 OK` (`List<BidDtos.BidResponse>`) | **Sealed-bid barrier:** returns `403 Forbidden` if tender is `DRAFT`, `PUBLISHED`, `CANCELLED`, or `now < submissionDeadline`. Returns non-withdrawn bids once tender is `CLOSED` or `AWARDED` and past deadline. |

### 2.4 Actuator & Static Endpoints

| Method | Path | Access | Source | Configuration Notes |
| --- | --- | --- | --- | --- |
| `GET` | `/actuator/health` | Public | `spring-boot-starter-actuator` | Exposed with `management.endpoint.health.probes.enabled: true` in `src/main/resources/application.yml` |
| `GET` | `/actuator/prometheus` | Public | `micrometer-registry-prometheus` | Exposed via `management.endpoints.web.exposure.include: health,prometheus` |
| `GET` | `/`, `/index.html`, `/app.js`, `/styles.css`, `/favicon.svg` | Public | Static resources | Served under strict Content-Security-Policy headers configured in `SecurityConfig` |

### 2.5 Security & Persistence Architecture Notes

- **Stateless Security:** `SecurityConfig` disables CSRF (Bearer-only, no cookies), sets `SessionCreationPolicy.STATELESS`, enforces role boundaries across `/api/admin/**` (`ADMIN`), `/api/tenders/**` (`BUYER` for `/mine`, `POST` create/publish/close/cancel, `PUT`, `DELETE`; public `GET /api/tenders` and `GET /api/tenders/{id}` with service-level visibility guards), `/api/bids/**` (`SELLER` for `/mine`, `POST`, `PUT`, `DELETE`; `BUYER`/`ADMIN` for `/tender/**`; `SELLER`/`BUYER`/`ADMIN` with service confidentiality checks for `/api/bids/{id}`), `/api/evaluations/**` (`ADMIN`), and `/api/approvals/**` (`ADMIN` / `BUYER`), and returns JSON `Problem` payloads on `401`/`403`.
- **PostgreSQL & Flyway Schema:** Configured in `src/main/resources/application.yml` with `spring.jpa.hibernate.ddl-auto: validate` and `spring.flyway.enabled: true`.
  - `V1__init_schema.sql` creates 11 normalized tables: `organizations`, `users`, `roles`, `user_roles`, `tenders`, `bids`, `bid_evaluations`, `approval_decisions`, `contract_awards`, `revoked_tokens`, and `audit_logs`, with foreign-key constraints, unique constraints (`users.email`, `bids(tender_id, supplier_org_id)`, `revoked_tokens.token_jti`, etc.), and supporting indexes.
  - `V2__seed_roles.sql` seeds the canonical `ADMIN`, `BUYER`, and `SELLER` roles.
- **Sealed-Bid Confidentiality in Persistence:** `BidRepository` only exposes supplier-scoped queries (`findByTenderIdAndSupplierOrgId`, `findBySupplierOrgIdOrderBySubmittedAtDesc`) and post-closing status-scoped queries (`findOpenedBidsByTenderId` for `CLOSED`/`AWARDED` tenders, or `findByTenderIdAndTenderStatusIn`).
- **Pending Adapter Wiring:** `AuthAccountGateway` and `RevokedTokenStore` remain intentionally unimplemented in this layer; `UserRepository`, `RoleRepository`, and `RevokedTokenRepository` provide the query methods needed to wire them.

---

## 3. Contract Maintenance Policy

As remaining domain controllers (`EvaluationController`, `ApprovalController`, `DashboardController`) are merged, each route, HTTP method, role requirement, request/response DTO, and error contract will be documented here directly from the merged Java source files.
