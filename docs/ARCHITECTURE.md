# TenderHaat — Backend Architecture & Design Patterns

**Module Focus:** Layered Spring Boot Architecture, Transaction Safety, Security Gates & Pattern Justification (Roll 2207104)

> **Implementation honesty note:** On `develop`, the Spring Boot skeleton, environment configuration, static UI preview shell, `GlobalExceptionHandler`, `TimeConfig`, stateless JWT/BCrypt auth contract layer (`AuthController`, `AuthService`, `JwtService`, `SecurityConfig`), and the PostgreSQL/Flyway schema + JPA entities/repositories (`V1__init_schema.sql`, `com.tenderhaat.domain.*`) are merged. However, `AuthAccountGateway`, `RevokedTokenStore`, `AdminBootstrap`, procurement controllers/services, and the design-pattern classes below are **pending implementation** in upcoming PRs. See [API_CONTRACT.md](API_CONTRACT.md) and [AUTH_API_CONTRACT.md](AUTH_API_CONTRACT.md) for the live endpoint inventory.

---

## 1. Layered Application Architecture

TenderHaat follows a layered Spring Boot architecture separating transport/security, business rules/patterns, and persistence:

```text
+-------------------------------------------------------------------+
| Presentation & Security Layer                                     |
|  - Static UI Shell (src/main/resources/static/*) [merged]         |
|  - SecurityConfig + JwtAuthenticationFilter [merged]              |
|  - AuthController (/api/auth/*) [merged]                          |
|  - Planned Controllers: TenderController, BidController,          |
|    EvaluationController, ApprovalController, DashboardController  |
|  - GlobalExceptionHandler + @Valid DTOs                           |
+-------------------------------------------------------------------+
                                  |
                                  v
+-------------------------------------------------------------------+
| Service & Domain Rules Layer                                      |
|  - AuthService [merged]                                           |
|  - Planned Services: TenderService, BidService, EvaluationService,|
|    ApprovalService, AuditService, NotificationService             |
|  - Planned Patterns (com.tenderhaat.pattern.*):                   |
|    TenderStateMachine, TenderSpecifications, BidValidationChain,  |
|    BidScoringStrategy + Factory, Domain Event Observers           |
+-------------------------------------------------------------------+
                                  |
                                  v
+-------------------------------------------------------------------+
| Persistence Boundary & Data Layer                                 |
|  - AuthAccountGateway, RevokedTokenStore [interfaces merged;      |
|    PostgreSQL implementations pending]                            |
|  - JPA Entities & Repositories (com.tenderhaat.domain.*) [merged] |
|  - Flyway Migrations (V1__init_schema.sql, V2__seed_roles.sql)    |
|    -> PostgreSQL 16                                               |
+-------------------------------------------------------------------+
```

### Merged Cross-Cutting Infrastructure
- **Security & RBAC (`SecurityConfig.java`, `SecurityRoles.java`):** Stateless Bearer JWT (`SessionCreationPolicy.STATELESS`), `BCryptPasswordEncoder(12)`, CSP headers, and sanitized JSON `Problem` error responses (`401`/`403`).
- **Time Consistency (`TimeConfig.java`):** Single `Clock.systemUTC()` bean so deadline comparisons, JWT expiry, and tender closing checks stay consistent and testable.
- **Unified Error Mapping (`ApiException.java`, `GlobalExceptionHandler.java`):** Maps validation errors (`400`), auth/permission errors (`401`/`403`), missing entities (`404`), constraint or optimistic-locking failures (`409`), and unwired gateways (`503`) to `Problem` without exposing stack traces.

---

## 2. Intended Design Patterns (Planned — Not Yet Merged)

`TenderStateMachine` and `TenderSpecifications` are scheduled first in Day 2 (`feature/day2-tender-rules-2207104`). The remaining patterns follow in their respective service PRs.

### 2.1 State Pattern — `TenderStateMachine`
- **Target Package:** `com.tenderhaat.pattern.TenderStateMachine` (Day 2 deliverable)
- **Problem Solved:** Tender actions (`publish`, `close`, `cancel`, evaluation progression, approval/award) are valid only from specific states and under specific invariants. Scattering `if (tender.getStatus() == ...)` checks across services makes illegal transitions easy to introduce.
- **Intended Design:** Centralizes legal state transitions and precondition checks. Note that `V1__init_schema.sql` currently constrains `tenders.status` to `('DRAFT', 'PUBLISHED', 'CLOSED', 'AWARDED', 'CANCELLED')`; if intermediate `EVALUATING` and `PENDING_APPROVAL` states are stored directly on `Tender.status` rather than derived from `BidStatus`/`ApprovalDecision`, a Flyway `V3` migration must widen `chk_tenders_status` and `TenderStatus` before `TenderStateMachine` persists them.
- **Verification Target:** Unit-tested for every legal transition, cancellation path, and illegal/terminal transition rejection (`409 Conflict`).

### 2.2 Specification Pattern — `TenderSpecifications`
- **Target Package:** `com.tenderhaat.pattern.TenderSpecifications` (Day 2 deliverable)
- **Problem Solved:** Tender browse and dashboard queries combine optional filters (public visibility excluding `DRAFT`/`CANCELLED`, buyer organization scope, deadline bounds, budget range, search text). Combining these via Spring Data derived method names causes repository method explosion.
- **Intended Design:** Composable `Specification<Tender>` predicates executed through `JpaSpecificationExecutor<Tender>` (adding `JpaSpecificationExecutor<Tender>` to `TenderRepository` when implemented). Public specifications must always enforce `status NOT IN (DRAFT, CANCELLED)`.
- **Verification Target:** Unit/repository tests verifying public visibility restrictions and combined filter predicates.

### 2.3 Chain of Responsibility — Bid Validation Pipeline
- **Target Area:** `com.tenderhaat.pattern` / `BidService` (planned)
- **Problem Solved:** Submitting or editing a bid requires multiple independent checks: caller is `SELLER` and not the buyer org (`buyerOrgId != supplierOrgId`), tender is `PUBLISHED`, UTC `now < submissionDeadline`, bid `amount > 0` and `<= tender.estimatedBudget`, non-blank `technicalProposal`, and no conflicting active bid for `(tender_id, supplier_org_id)`.
- **Intended Design:** Ordered `BidValidationHandler` components where each handler validates one invariant and either throws `ApiException` (`400`, `403`, `409`) or forwards to the next handler.
- **Verification Target:** Unit tests proving short-circuiting on the first violated rule without running downstream checks.

### 2.4 Strategy & Factory Patterns — Evaluation Scoring & Ranking
- **Target Area:** `com.tenderhaat.pattern` / `EvaluationService` (planned)
- **Problem Solved:** Different tenders can evaluate compliant bids under `WEIGHTED_SCORE` (combining weighted technical, financial/price, experience, and delivery criteria) or `LOWEST_PRICE` (ranking compliant bids by price). Hardcoding scoring formulas inside `EvaluationService` couples orchestration to calculation math.
- **Intended Design:**
  - **Strategy (`BidScoringStrategy`):** Computes normalized total score (`BigDecimal`, scale 2) from bid and evaluation metrics (`BidEvaluation.technicalScore`, `BidEvaluation.financialScore`, bid `amount`).
  - **Factory (`ScoringStrategyFactory`):** Resolves the concrete `BidScoringStrategy` from the tender's evaluation configuration (requires adding evaluation method/weight columns to `tenders` in a future migration if persisted per tender, or passing configuration cleanly), failing fast with `400 Bad Request` on unsupported methods.
- **Verification Target:** Unit tests covering weighted calculation, lowest-price threshold checks, and deterministic tie-breaking.

### 2.5 Observer Pattern — Synchronous Audit & Post-Commit Notifications
- **Target Area:** Domain events + Spring `@EventListener` / `@TransactionalEventListener` (planned)
- **Problem Solved:** State-changing actions (tender published/closed/cancelled, bid submitted/withdrawn, evaluation recorded, approval decided, contract awarded) must always produce an `AuditLog` entry and, where applicable, notify participants without tightly coupling `TenderService`/`BidService`/`ApprovalService` to side-effect code.
- **Rollback & Delivery Semantics (Critical Distinction):**
  - **Mandatory Audit Trail (`AuditLog`):** Audit event listeners **must** run synchronously inside the caller's active `@Transactional` boundary (standard `@EventListener`, `Propagation.REQUIRED`, no `@Async`). If inserting into `audit_logs` fails, the entire business operation (including `ApprovalDecision` and `ContractAward`) rolls back atomically so no unaudited state change can ever persist.
  - **User Notifications:** External/non-atomic notifications **must** use `@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)` (optionally asynchronous) so notifications are never dispatched for rolled-back transactions, and a notification delivery failure cannot roll back a committed contract award.
  - **Duplicate Delivery Prevention:** Notification handlers should check or enforce a deterministic idempotency key (e.g., `(eventType, entityId, recipientUserId)`) so retried event deliveries do not emit duplicate winner/rejection notifications.

---

## 3. Security Gaps, Concurrency, and Transaction Integrity

### 3.1 `SecurityConfig` Fallback Routes & Required Service-Level Guards
On `develop`, `SecurityConfig.java` explicitly restricts `/api/tenders/mine`, `POST /api/tenders`, `/publish`, `PUT/DELETE /api/tenders/**`, `/api/bids/mine`, `POST/PUT/DELETE /api/bids/**`, `POST/PUT/DELETE /api/evaluations/**`, `POST /api/approvals`, `/api/approvals/pending`, and `/approve`/`/reject`. However, several planned routes currently fall through to `.requestMatchers("/api/**").authenticated()` or `.permitAll()`. Before any domain controller merges, `SecurityConfig` (plus `@PreAuthorize` and service-layer checks) must close these gaps:

| Route Pattern | Current `SecurityConfig` Behavior | Required Role Gate | Mandatory Service-Layer Ownership & State Checks |
| --- | --- | --- | --- |
| `GET /api/tenders`, `GET /api/tenders/{id}` | `.permitAll()` | Public (or authenticated) | `GET /api/tenders` must filter out `DRAFT` and `CANCELLED`. `GET /api/tenders/{id}` must reject (`403`/`404`) `DRAFT` or `CANCELLED` tenders unless caller is owning `BUYER` (`buyerOrg`) or `ADMIN`. |
| `POST /api/tenders/{id}/close`, `POST /api/tenders/{id}/cancel` | Falls back to `.authenticated()` | `BUYER` | Verify `caller.organization.id == tender.buyerOrg.id`; enforce legal source state and UTC `now >= submissionDeadline` for `close`. |
| `GET /api/bids/tender/{tenderId}`, `GET /api/bids/{id}` | Falls back to `.authenticated()` | `BUYER` or `ADMIN` (tender list); `SELLER`/`BUYER`/`ADMIN` (single bid) | **Sealed-bid barrier:** reject with `403` unless `tender.status` is post-closing (`CLOSED`/`AWARDED`) and `now >= submissionDeadline`, and for `BUYER` verify `buyerOrg` ownership. Before closing, `SELLER` may read only their own `supplierOrg` bid. |
| `GET /api/evaluations/tender/{tenderId}` | Falls back to `.authenticated()` | `ADMIN` or owning `BUYER` | Verify tender is post-closing (`CLOSED`/`AWARDED`) and buyer belongs to `tender.buyerOrg`. Reject `SELLER` and unrelated buyers with `403`. |
| `GET /api/awards/tender/{tenderId}` | Falls back to `.authenticated()` | `BUYER`, `ADMIN`, or participating `SELLER` | Return only when `tender.status == AWARDED`; scope to owning buyer, `ADMIN`, or participating seller as configured. |
| `GET /api/audit/tender/{tenderId}` | Falls back to `.authenticated()` | `ADMIN` or owning `BUYER` | Verify `buyerOrg` ownership for `BUYER`; reject `SELLER` and unrelated buyers (`403`). |
| `GET /api/notifications`, `GET /api/dashboard/**` | Falls back to `.authenticated()` | Authenticated user (`BUYER`/`SELLER`/`ADMIN`) | Filter strictly by `currentUser.id` / `organizationId` / role. |

### 3.2 Preventing Indirect Bid Disclosure
Enforcing `/api/bids/tender/{tenderId}` alone is insufficient if sealed data leaks through secondary endpoints before closing:
- **Audit Logs:** While a tender is `PUBLISHED` (or before `submissionDeadline`), `AuditLog.details` for `BID_SUBMITTED`, `BID_UPDATED`, or `BID_WITHDRAWN` must never record bid `amount`, `technicalProposal`, or ranking hints—only event type, `entityId`, and timestamp.
- **Evaluations:** `BidEvaluation` creation and listing are blocked while `tender.status == PUBLISHED` or `now < submissionDeadline`, preventing pre-deadline evaluation leaks.
- **Dashboards & Public Tender Details:** Pre-closing tender detail and dashboard summaries must never expose bid amounts, min/max/average bid values, or competing bidder names/proposals.

### 3.3 Transaction Boundaries, Concurrency & Locking Strategy
Note that `Tender.java` and `Bid.java` in `V1__init_schema.sql` do not yet declare a `@Version` column, even though `GlobalExceptionHandler` already maps `ObjectOptimisticLockingFailureException` and `DataIntegrityViolationException` to `409 Conflict`. Domain services should combine database constraints with explicit transaction locking:
- **Concurrent Bid Insertion / Update (`BidService`):**
  - Execute inside `@Transactional`.
  - Lock the parent `Tender` row with `LockModeType.PESSIMISTIC_WRITE` (`SELECT ... FOR UPDATE`) before validating `status == PUBLISHED` and `now < submissionDeadline`. This eliminates the race condition where a buyer closes a tender concurrently while a supplier submits or edits a bid at the cutoff boundary.
  - Database unique constraint `uq_bid_tender_supplier (tender_id, supplier_org_id)` guarantees at most one bid row per supplier org per tender (`DataIntegrityViolationException` -> `409 Conflict`).
- **Concurrent Tender Closing (`TenderService`):**
  - Execute inside `@Transactional` with `PESSIMISTIC_WRITE` on the `Tender` row (and optional `@Version` added in a follow-up schema migration) so state transition `PUBLISHED -> CLOSED` serializes cleanly against in-flight bid submissions/edits.
- **Atomic Approval, Contract Award, and Audit (`ApprovalService`):**
  - Approving a recommendation (`POST /api/approvals/{id}/approve`) must execute in a **single ACID `@Transactional` method**: (1) persist `ApprovalDecision`, (2) transition `Tender.status -> AWARDED`, winning `Bid.status -> AWARDED`, and remaining active bids -> `REJECTED`, (3) insert `ContractAward` (protected by `uq_contract_awards_tender` and `uq_contract_awards_winning_bid`), and (4) persist the mandatory `AuditLog` synchronously in the same transaction. Any failure rolls back all four writes together.
