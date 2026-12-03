# TenderHaat — Backend Architecture & Design Patterns

**Module Focus:** Layered Spring Boot Architecture, Security Boundaries, Concurrency & Pattern Justification (Roll 2207104)

> **Implementation status note:** On the current `develop` branch, the Spring Boot skeleton, environment configuration, static UI preview shell, exception handling (`ApiException`, `GlobalExceptionHandler`), `TimeConfig`, stateless JWT/BCrypt auth foundation (`com.tenderhaat.auth`, `SecurityConfig`, `AuthController`), and Flyway/JPA persistence schema (`V1__init_schema.sql`, `V2__seed_roles.sql`, `com.tenderhaat.domain.model.*`, `com.tenderhaat.domain.repository.*`) are **merged**. Concrete auth persistence adapters (`AuthAccountGateway`, `RevokedTokenStore`), admin bootstrap, procurement controllers/services, and the design-pattern classes documented in §2 are **planned architecture** to be merged in upcoming PRs. See [API_CONTRACT.md](API_CONTRACT.md) and [AUTH_API_CONTRACT.md](AUTH_API_CONTRACT.md) for current endpoint contracts.

---

## 1. Layered Application Architecture

TenderHaat follows a layered Spring Boot architecture separating HTTP transport and security, business rules and design patterns, and relational persistence:

```text
+-------------------------------------------------------------------+
| Presentation & Security Layer                                     |
|  - Static UI Shell (src/main/resources/static/*) [merged]         |
|  - SecurityConfig + JwtAuthenticationFilter [merged]              |
|  - REST Controllers:                                              |
|    * AuthController (/api/auth/*) [merged]                        |
|    * Planned: TenderController, BidController, EvaluationController,|
|      ApprovalController, AwardController, AuditController,        |
|      NotificationController, DashboardController                  |
|  - GlobalExceptionHandler + Bean Validation (@Valid DTOs) [merged]|
+-------------------------------------------------------------------+
                                  |
                                  v
+-------------------------------------------------------------------+
| Service & Domain Rules Layer                                      |
|  - AuthService [merged]                                           |
|  - Planned Services: TenderService, BidService, EvaluationService,|
|    ApprovalService, AuditService, NotificationService,            |
|    DashboardService                                               |
|  - Planned Patterns (com.tenderhaat.pattern.*):                   |
|    TenderStateMachine, TenderSpecifications, BidValidationChain,  |
|    BidScoringStrategy + Factory, Domain Event Observers           |
+-------------------------------------------------------------------+
                                  |
                                  v
+-------------------------------------------------------------------+
| Persistence Boundary & Data Layer                                 |
|  - Gateway Interfaces: AuthAccountGateway, RevokedTokenStore      |
|    [merged interfaces; concrete DB adapters pending]              |
|  - JPA Entities (com.tenderhaat.domain.model.*) [merged]          |
|  - Spring Data JPA Repositories [merged]                          |
|    (+ JpaSpecificationExecutor<Tender> planned for filtering)     |
|  - Flyway Migrations (V1__init_schema.sql, V2__seed_roles.sql)   |
|    -> PostgreSQL 16 [merged]                                      |
+-------------------------------------------------------------------+
```

### Cross-Cutting Infrastructure Already Merged on `develop`
- **Security & RBAC (`SecurityConfig.java`, `SecurityRoles.java`):** Enforces stateless sessions (`SessionCreationPolicy.STATELESS`), `BCryptPasswordEncoder(12)`, strict CSP headers, and route-level access rules, returning sanitized JSON errors via `RestAuthenticationEntryPoint` (`401`) and `RestAccessDeniedHandler` (`403`).
- **Time Consistency (`TimeConfig.java`):** Exposes `Clock.systemUTC()` so deadline comparisons, JWT expiration, and tender closing checks stay consistent and deterministically testable.
- **Unified Error Mapping (`ApiException.java`, `GlobalExceptionHandler.java`):** Maps validation errors (`400`), auth failures (`401`/`403`), missing records (`404`), database constraint or optimistic-locking conflicts (`409`), and pending persistence adapters (`503`) to `GlobalExceptionHandler.Problem` without leaking stack traces.

---

## 2. Intended Design Patterns (Planned — Not Yet Merged)

None of the pattern classes below exist on `develop` yet. `TenderStateMachine` and `TenderSpecifications` are scheduled for the Day 2 PR (`feature/day2-tender-rules-2207104`).

### 2.1 State Pattern — `TenderStateMachine`
- **Target Class:** `com.tenderhaat.pattern.TenderStateMachine` (Day 2 deliverable)
- **Problem Solved:** Tender actions (`publish`, `close`, `cancel`, `evaluate`, `recommend`, `approve`, `reject`) are only legal in specific lifecycle states. Scattering status `if/else` checks across multiple services makes invalid transitions easy to miss.
- **Intended Design:** Centralize legal transitions and precondition checks for `TenderStatus` (currently `DRAFT`, `PUBLISHED`, `CLOSED`, `AWARDED`, `CANCELLED` in `V1__init_schema.sql`; see [STATE_TRANSITIONS.md](STATE_TRANSITIONS.md) regarding evaluation/approval sub-states). Invalid transitions throw `ApiException.conflict(...)` or `ApiException.badRequest(...)`.
- **Verification Target:** Unit-tested for every legal transition, rejection/re-evaluation rule, cancellation rules, and terminal/illegal transitions.

### 2.2 Specification Pattern — `TenderSpecifications`
- **Target Class:** `com.tenderhaat.pattern.TenderSpecifications` (Day 2 deliverable; requires `TenderRepository` to also extend `JpaSpecificationExecutor<Tender>`)
- **Problem Solved:** Tender browsing and buyer dashboards combine optional filters (public visibility, `buyerOrg` ownership, status, search keyword, budget bounds, deadline window) without combinatorial repository method explosion.
- **Intended Design:** Compose `Specification<Tender>` predicates cleanly. Public browse specifications strictly exclude `DRAFT` and `CANCELLED` tenders (`status NOT IN (DRAFT, CANCELLED)`), whereas buyer-owned dashboard specifications scope by `buyerOrg.id`.

### 2.3 Chain of Responsibility — Bid Validation Pipeline
- **Target Area:** `com.tenderhaat.pattern` / `BidService` (planned)
- **Problem Solved:** Bid submission, update, and reactivation require ordered independent checks: actor has `SELLER` role and belongs to a supplier `Organization` distinct from `tender.buyerOrg`, tender is `PUBLISHED`, UTC `Clock.instant()` is strictly before `submissionDeadline`, `amount > 0` and `amount <= tender.estimatedBudget`, and no conflicting active bid exists for `(tender_id, supplier_org_id)`.
- **Intended Design:** Ordered `BidValidationHandler` chain that validates one invariant per step and short-circuits immediately with `ApiException` (`400`, `403`, or `409`).

### 2.4 Strategy & Factory Patterns — Evaluation Scoring
- **Target Area:** `com.tenderhaat.pattern` / `EvaluationService` (planned)
- **Problem Solved:** Tenders may evaluate compliant bids under different methods (e.g., `WEIGHTED_SCORE` combining technical, financial/price, experience, and delivery criteria vs. `LOWEST_PRICE` compliance ranking). Note that `V1__init_schema.sql` currently stores `technical_score` and `financial_score` on `bid_evaluations`, so any additional evaluation-method columns on `tenders` will be added via a Flyway migration if required by the evaluation PR.
- **Intended Design:**
  - **Strategy (`BidScoringStrategy`):** Computes comparable total score and compliance eligibility for a bid.
  - **Factory (`ScoringStrategyFactory`):** Resolves the concrete strategy for the tender's evaluation method and fails fast on unsupported methods.

### 2.5 Observer Pattern — Audit Logging & Notifications
- **Target Area:** Domain events + Spring event listeners (planned)
- **Problem Solved:** Lifecycle actions (tender created/published/closed/cancelled, bid submitted/withdrawn, evaluation updated, recommendation decided, contract awarded) must produce `AuditLog` entries and participant notifications without coupling every service method directly to `NotificationService`.
- **Intended Design & Rollback / Duplicate-Delivery Semantics:**
  - **Mandatory Audit Logs (Synchronous / Same Transaction):** Critical audit persistence (`AuditLog`) must participate in the caller's `@Transactional` boundary (e.g., synchronous `@EventListener` or direct transactional write inside `ApprovalService`/`TenderService`). If audit persistence fails, the entire state change rolls back so no unaudited award or transition can commit.
  - **Notifications (Post-Commit & Idempotent):** User notifications (such as notifying the winning supplier after `AWARDED`) must use `@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)` so rolled-back actions never dispatch phantom notifications. To prevent duplicate delivery under retries, notification persistence should enforce an idempotency key (e.g., `(event_type, entity_type, entity_id, recipient_user_id)`) and isolate delivery errors from reverting an already-committed award.

---

## 3. Security Controls, Authorization Gaps & Transaction Strategy

### 3.1 Closing `SecurityConfig` Route Gaps & Service-Level Checks
In the merged `SecurityConfig.java`:
- Explicit role matchers exist for `/api/auth/register` & `/api/auth/login` (`permitAll`), `GET /api/tenders` & `GET /api/tenders/*` (`permitAll`), `GET /api/tenders/mine` (`BUYER`), `POST /api/tenders`, `POST /api/tenders/*/publish`, `PUT`/`DELETE /api/tenders/**` (`BUYER`), `POST`/`PUT`/`DELETE /api/bids/**` & `GET /api/bids/mine` (`SELLER`), `POST`/`PUT`/`DELETE /api/evaluations/**` (`ADMIN`), `POST /api/approvals` (`ADMIN`), and `GET /api/approvals/pending`, `POST /api/approvals/*/approve`, `POST /api/approvals/*/reject` (`BUYER`).
- **Routes currently falling through to `.requestMatchers("/api/**").authenticated()` in `SecurityConfig.java`:**
  - `POST /api/tenders/*/close` and `POST /api/tenders/*/cancel` — **must** be restricted to `BUYER` in `SecurityConfig` (`hasRole(BUYER)`) plus service-level check verifying `tender.buyerOrg.id == currentUser.organization.id`.
  - `GET /api/bids/tender/*` and `GET /api/bids/*` — **must** enforce role + state/ownership checks (`ADMIN` or owning `BUYER` only when `tender.status` is `CLOSED` or `AWARDED` and deadline has passed; owning `SELLER` only for their own bid).
  - `GET /api/evaluations/tender/*` — **must** restrict to `ADMIN` or owning `BUYER` (and only when `tender.status` is `CLOSED` or `AWARDED`).
  - `GET /api/awards/tender/*` — authenticated access after `AWARDED` (public/participant visibility per policy).
  - `GET /api/audit/tender/*` — **must** restrict to `ADMIN` or owning `BUYER` (`403 Forbidden` for `SELLER` and unrelated buyers).
  - `GET /api/notifications/**` and `GET /api/dashboard/**` — scoped strictly to the authenticated principal/organization.

### 3.2 Public Visibility & Indirect Bid Disclosure Prevention
- **Draft & Cancelled Isolation:** Because `GET /api/tenders` and `GET /api/tenders/*` are `permitAll()` in `SecurityConfig`, `TenderService` and `TenderSpecifications` must filter out `DRAFT` and `CANCELLED` tenders on public list queries and enforce ownership (`403`/`404` for unauthorized callers) on single-tender detail lookups.
- **Preventing Indirect Disclosure Before Closing:** While a tender is `DRAFT` or `PUBLISHED` (or before `submissionDeadline`), no endpoint may expose competitor bid existence, counts, amounts, or proposals:
  - `AuditLog.details` for pre-closing bid actions (`BID_SUBMITTED`, `BID_UPDATED`, `BID_WITHDRAWN`) must **never** store bid amounts, technical proposal excerpts, or ranking hints.
  - `GET /api/audit/tender/{id}` must not be readable by competing sellers and must withhold or redact supplier-identifying bid events from buyers prior to `CLOSED`.
  - Evaluation views (`GET /api/evaluations/tender/{id}`) are blocked until the tender is `CLOSED` and deadline passed.
  - Dashboard endpoints (`GET /api/dashboard/**`) must return aggregate counts scoped only to the caller's own organization (e.g., never revealing bidder counts or price ranges on open tenders to buyers or rival sellers).

### 3.3 Transactions, Locking & Atomicity
- **Database Constraints Already Merged (`V1__init_schema.sql`):**
  - `uq_bid_tender_supplier` on `bids(tender_id, supplier_org_id)` prevents duplicate supplier bid rows.
  - `uq_bid_evaluation_bid_evaluator` on `bid_evaluations(bid_id, evaluator_id)` enforces one evaluation row per evaluator per bid.
  - `uq_contract_awards_tender` and `uq_contract_awards_winning_bid` enforce at most one contract award per tender and bid.
  - `GlobalExceptionHandler` already maps `DataIntegrityViolationException` and `ObjectOptimisticLockingFailureException` to `409 Conflict`.
- **Required Concurrency & Locking Strategy for Services (Planned):**
  - *Note on current schema:* `Tender` and `Bid` in `V1__init_schema.sql` do not yet include a `version` column (`@Version`). Future service PRs should either add `@Version` via Flyway `V3` or lock the parent `Tender` row pessimistically.
  - **Concurrent Bid Submission vs. Tender Closing:** Both `BidService` (submit/update/withdraw/reactivate) and `TenderService.close(...)` must execute inside `@Transactional` methods that acquire a **pessimistic write lock** (`PESSIMISTIC_WRITE` / `SELECT ... FOR UPDATE`) on the target `Tender` row before checking `status == PUBLISHED` and `Clock.instant()` against `submissionDeadline`. This serializes a closing request with any in-flight bid write so no late bid can slip into a newly `CLOSED` tender.
  - **Atomic Award Creation:** `ApprovalService.approve(...)` must execute in a single `@Transactional` unit that: (1) locks the `Tender` row and verifies `CLOSED` + non-awarded status, (2) saves the `ApprovalDecision` (`APPROVED`), (3) updates winning `Bid` to `AWARDED` and other submitted/qualified bids to `REJECTED`, (4) transitions `Tender.status` to `AWARDED`, (5) inserts `ContractAward` (guarded by `uq_contract_awards_tender`), and (6) writes the mandatory `AuditLog` record. Any failure rolls back all six changes together.
