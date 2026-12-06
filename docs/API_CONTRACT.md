# TenderHaat — API Contract

## 1. Current Status

TenderHaat currently provides:
- **Authentication & Authorization Layer (`AuthController`, `SecurityConfig`, `JwtService`, `AuthService`, `JpaAuthAccountGateway`, `JpaRevokedTokenStore`, `AdminBootstrap`):** Stateless Bearer JWT authentication, PostgreSQL user/organization persistence, persistent token revocation, role-based route authorization (`ADMIN`, `BUYER`, `SELLER`), and `GlobalExceptionHandler.Problem` sanitized error responses. Detailed auth request/response payloads are specified in [AUTH_API_CONTRACT.md](AUTH_API_CONTRACT.md).
- **Database Schema & Persistence Layer (Flyway + JPA):** Versioned PostgreSQL migrations (`src/main/resources/db/migration/V1__init_schema.sql` and `V2__seed_roles.sql`), JPA entities (`com.tenderhaat.domain.model`), and Spring Data JPA repositories (`com.tenderhaat.domain.repository`).
- **Tender Management Layer (`TenderController`, `TenderService`, `TenderStateMachine`, `TenderSpecifications`):** Buyer-owned draft CRUD, publishing, post-deadline closing, pre-award cancellation, and public specification-filtered tender browsing across the five persisted `TenderStatus` values (`DRAFT`, `PUBLISHED`, `CLOSED`, `AWARDED`, `CANCELLED`).
- **Sealed Bidding Layer (`BidController`, `BidService`, `BidValidationChain`):** Seller bid submission, own-bid viewing, updates, soft withdrawal/resubmission before deadline via Chain of Responsibility validation, and strict pre-closing confidentiality.
- **Evaluation, Scoring, Approval & Award Layer (`EvaluationController`, `ApprovalController`, `AwardController`, `AuditController`, `EvaluationService`, `ApprovalService`, `ProcurementWorkflowSupport`, `ScoringStrategyFactory`, `ProcurementNotificationObserver`):** Post-closure `ADMIN` evaluation CRUD, Strategy + Factory scoring/ranking (`WEIGHTED_SCORE`, `LOWEST_PRICE`, `QCBS`), recommendation & `BUYER` approval/return workflow over the five-state `TenderStatus` lifecycle, single-award pessimistic locking, audit trail, and post-commit Observer notifications.
- **Actuator Management Endpoints:** Health probes and Prometheus metrics.

---

## 2. Implemented Endpoints

### 2.1 Authentication Endpoints (`/api/auth`)

Implemented in `com.tenderhaat.controller.AuthController` using `com.tenderhaat.dto.AuthDtos`:

| Method | Path | Access | Request / Response | Notes |
| --- | --- | --- | --- | --- |
| `POST` | `/api/auth/register` | Public | `AuthDtos.RegisterRequest` -> `201 Created` (`AuthDtos.UserSummary`) | Allows `BUYER` or `SELLER` only (`ADMIN` returns `403 Forbidden`); requires non-blank `companyName` (`2..160` chars) for both roles (`400 Bad Request` otherwise); rejects duplicate email or existing organization name (`409 Conflict`). |
| `POST` | `/api/auth/login` | Public | `AuthDtos.LoginRequest` -> `200 OK` (`AuthDtos.TokenResponse`) | Verifies BCrypt credentials (`401` invalid, `403` disabled account) and issues HMAC-SHA256 JWT (`Bearer`, `expiresInMinutes`). |
| `POST` | `/api/auth/logout` | Authenticated (`Bearer` JWT) | `Authorization` header -> `204 No Content` | Persists token `jti` revocation in `revoked_tokens`. |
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

### 2.4 Evaluation & Scoring Endpoints (`/api/evaluations`)

Implemented in `com.tenderhaat.controller.EvaluationController` using `com.tenderhaat.dto.EvaluationDtos`, `com.tenderhaat.service.EvaluationService`, `com.tenderhaat.pattern.ScoringStrategy`, and `com.tenderhaat.pattern.ScoringStrategyFactory`:

| Method | Path | Access | Request / Response | Notes |
| --- | --- | --- | --- | --- |
| `POST` | `/api/evaluations` | `ADMIN` | `EvaluationDtos.CreateEvaluationRequest` -> `201 Created` (`EvaluationDtos.EvaluationResponse`) | Allowed only when target bid's tender is `CLOSED` and past deadline, not `WITHDRAWN`, not `AWARDED`, and not locked by a pending buyer approval (`409` otherwise). Enforces unique `(bid_id, evaluator_id)` (`409` on duplicate). Updates bid status to `QUALIFIED` or `DISQUALIFIED` and writes `EVALUATION_CREATED` audit log. |
| `PUT` | `/api/evaluations/{id}` | `ADMIN` | `EvaluationDtos.UpdateEvaluationRequest` -> `200 OK` (`EvaluationDtos.EvaluationResponse`) | Re-evaluates existing `BidEvaluation` while tender is `CLOSED` and not `PENDING_APPROVAL` or `AWARDED`. Updates scores/qualification and logs prior vs. new scores in `EVALUATION_UPDATED`. |
| `DELETE` | `/api/evaluations/{id}` | `ADMIN` | `204 No Content` | Deletes an evaluation while tender is `CLOSED` and unlocked; resets bid status to `SUBMITTED` if no evaluations remain and writes `EVALUATION_DELETED`. |
| `GET` | `/api/evaluations/{id}` | `ADMIN` or owning `BUYER` | `200 OK` (`EvaluationDtos.EvaluationResponse`) | Accessible only after tender closure (`CLOSED` or `AWARDED`) and submission deadline (`403` before close or for non-owning `BUYER` / `SELLER`). |
| `GET` | `/api/evaluations/tender/{tenderId}` | `ADMIN` or owning `BUYER` | `200 OK` (`List<EvaluationDtos.EvaluationResponse>`) | Lists all bid evaluations for a closed/awarded tender. |
| `GET` | `/api/evaluations/tender/{tenderId}/ranking` | `ADMIN` or owning `BUYER` | Optional query params `algorithm` (`WEIGHTED_SCORE`, `LOWEST_PRICE`, `QCBS`), `technicalWeight`, `financialWeight`, `minimumTechnicalScore` -> `200 OK` (`EvaluationDtos.TenderRankingResponse`) | Resolves strategy via `ScoringStrategyFactory`, computes scores, enforces minimum technical threshold, breaks ties deterministically (eligible -> score desc -> amount asc -> technicalScore desc -> submittedAt asc), and returns derived `progressStage` (`PENDING_EVALUATION`, `EVALUATING`, `PENDING_APPROVAL`, `AWARDED`). |

### 2.5 Approval, Award & Audit Endpoints (`/api/approvals`, `/api/awards`, `/api/audit`)

Implemented in `com.tenderhaat.controller.ApprovalController`, `com.tenderhaat.controller.AwardController`, and `com.tenderhaat.controller.AuditController` using `com.tenderhaat.dto.ApprovalDtos` and `com.tenderhaat.service.ApprovalService`:

| Method | Path | Access | Request / Response | Notes |
| --- | --- | --- | --- | --- |
| `POST` | `/api/approvals` | `ADMIN` | `ApprovalDtos.RecommendRequest` -> `201 Created` (`ApprovalDtos.RecommendationView`) | Recommends a `QUALIFIED` compliant bid once all non-withdrawn bids on a `CLOSED` tender are evaluated (`409` if unevaluated bids remain, no compliant bids qualify, or recommendation already pending). Requires non-blank justification `comments` when deviating from #1 ranked compliant bid (`400`). Emits `RECOMMENDATION_SUBMITTED` audit log and post-commit `RecommendationSubmittedEvent`. |
| `GET` | `/api/approvals/pending` | `BUYER` | `200 OK` (`List<ApprovalDtos.PendingApprovalSummary>`) | Lists `CLOSED` tenders owned by the authenticated buyer's organization with an active pending recommendation. |
| `GET` | `/api/approvals/tender/{tenderId}` | `ADMIN` or owning `BUYER` | `200 OK` (`ApprovalDtos.ApprovalStatusResponse`) | Returns derived `progressStage`, active recommendation (if any), `ApprovalDecision` history, and `ContractAward` (if awarded). |
| `POST` | `/api/approvals/{tenderId}/approve` | Owning `BUYER` | Optional `ApprovalDtos.ApproveRequest` -> `200 OK` (`ApprovalDtos.ApprovalOutcomeResponse`) | Acquires `PESSIMISTIC_WRITE` lock on tender, transitions `CLOSED -> AWARDED` via `TenderStateMachine`, marks winning bid `AWARDED` and competing active bids `REJECTED`, persists `ApprovalDecision(APPROVED)` + single `ContractAward` (`uq_contract_awards_tender`), logs `APPROVAL_APPROVED`, and emits post-commit `TenderDecisionRecordedEvent` + `ContractAwardedEvent`. Rejects repeat/concurrent approvals with `409 Conflict`. |
| `POST` | `/api/approvals/{tenderId}/reject` | Owning `BUYER` | `ApprovalDtos.RejectRequest` -> `200 OK` (`ApprovalDtos.ApprovalOutcomeResponse`) | Records `ApprovalDecision` (`RETURNED` default or `REJECTED`) with required non-blank `comments`, logs audit event, emits `TenderDecisionRecordedEvent`, and returns derived stage to `EVALUATING` for committee re-evaluation (`409` if no pending recommendation or already awarded). |
| `GET` | `/api/awards/tender/{tenderId}` | Authenticated (`ADMIN`, `BUYER`, `SELLER`) | `200 OK` (`ApprovalDtos.AwardResponse`) | Returns finalized `ContractAward` summary (`404` if not awarded). |
| `GET` | `/api/awards/mine` | Authenticated (`ADMIN`, `BUYER`, `SELLER`) | `200 OK` (`List<ApprovalDtos.AwardResponse>`) | Lists awards scoped to the caller's organization (or all awards for `ADMIN`). |
| `GET` | `/api/audit/tender/{tenderId}` | `ADMIN` or owning `BUYER` | `200 OK` (`List<ApprovalDtos.AuditEventView>`) | Lists tender lifecycle, evaluation, recommendation, and approval audit events in reverse chronological ID order. |

### 2.6 Actuator & Static Endpoints

| Method | Path | Access | Source | Configuration Notes |
| --- | --- | --- | --- | --- |
| `GET` | `/actuator/health` | Public | `spring-boot-starter-actuator` | Exposed with `management.endpoint.health.probes.enabled: true` in `src/main/resources/application.yml` |
| `GET` | `/actuator/prometheus` | Public | `micrometer-registry-prometheus` | Exposed via `management.endpoints.web.exposure.include: health,prometheus` |
| `GET` | `/`, `/index.html`, `/app.js`, `/styles.css`, `/favicon.svg` | Public | Static resources | Served under strict Content-Security-Policy headers configured in `SecurityConfig` |

### 2.7 Security, Lifecycle & Persistence Notes

- **Five-State Lifecycle Compatibility:** `TenderStatus` remains `DRAFT`, `PUBLISHED`, `CLOSED`, `AWARDED`, `CANCELLED` without altering `V1__init_schema.sql`. Intermediate procurement progress (`PENDING_EVALUATION`, `EVALUATING`, `PENDING_APPROVAL`) is derived deterministically in `ProcurementWorkflowSupport.deriveProgressStage(...)` from `BidEvaluation`, `AuditLog` (`RECOMMENDATION_SUBMITTED` / `APPROVAL_*`), `ApprovalDecision`, and `ContractAward` records.
- **Route & Method Security:** `SecurityConfig` defines explicit URL matchers for `/api/auth/**`, `/api/tenders/**`, `/api/bids/**`, `POST/PUT/DELETE /api/evaluations/**`, `POST /api/approvals`, `GET /api/approvals/pending`, and `POST /api/approvals/*/approve|reject`, while `GET /api/evaluations/**`, `GET /api/approvals/tender/{tenderId}`, `GET /api/awards/**`, and `GET /api/audit/tender/{tenderId}` combine `.requestMatchers("/api/**").authenticated()` with `@PreAuthorize` annotations and `ProcurementWorkflowSupport` ownership/state checks.
- **Concurrency & Single-Award Integrity:** `TenderRepository.findLockedById` (`PESSIMISTIC_WRITE`) serializes concurrent approval/recommendation/evaluation requests on a tender, reinforced by PostgreSQL `uq_contract_awards_tender` and `uq_bid_evaluation_bid_evaluator`.
- **Synchronous Audit & Post-Commit Observer Notifications:** Mandatory `AuditLog` entries are saved synchronously inside the active `@Transactional` boundary, while `ProcurementNotificationObserver` uses `@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)` to dispatch `NotificationMessage` payloads to `NotificationChannel` (`LoggingNotificationChannel`) only after database transactions commit.
