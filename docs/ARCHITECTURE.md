# TenderHaat — Backend Architecture & Design Patterns

**Module Focus:** Layered Spring Boot Architecture, Transaction Safety, Security Gates & Design Patterns (Roll 2207104)

> **Status (`develop` post-PR #17):** All layers described below—the Spring Boot 3.5.9 / Java 21 runtime, Flyway PostgreSQL schema (`V1__init_schema.sql`, `V2__seed_roles.sql`), stateless JWT/BCrypt authentication & persistence (`JpaAuthAccountGateway`, `JpaRevokedTokenStore`, `AdminBootstrap`), all seven REST controllers, domain services, and all six design patterns—are implemented and verified on `develop`. See [API_CONTRACT.md](API_CONTRACT.md) and [AUTH_API_CONTRACT.md](AUTH_API_CONTRACT.md) for endpoint payloads.

---

## 1. Layered Application Architecture

TenderHaat follows a layered Spring Boot architecture separating HTTP transport/security, business rules/patterns, domain events, and persistence:

```text
+-------------------------------------------------------------------+
| Presentation & Security Layer                                     |
|  - Static Procurement UI (src/main/resources/static/*)            |
|  - SecurityConfig + JwtAuthenticationFilter + @EnableMethodSecurity|
|  - REST Controllers (7): AuthController, TenderController,        |
|    BidController, EvaluationController, ApprovalController,       |
|    AwardController, AuditController                               |
|  - GlobalExceptionHandler + Bean Validation (@Valid DTOs)         |
+-------------------------------------------------------------------+
                                  |
                                  v
+-------------------------------------------------------------------+
| Service & Design-Pattern Layer                                    |
|  - Services: AuthService, TenderService, BidService,              |
|    EvaluationService, ApprovalService, ProcurementWorkflowSupport |
|  - Patterns (com.tenderhaat.pattern.*):                           |
|    1. State: TenderStateMachine                                   |
|    2. Specification: TenderSpecifications                         |
|    3. Chain of Responsibility: BidValidationChain + 5 handlers    |
|    4. Strategy: ScoringStrategy (Weighted, QCBS, LowestPrice)     |
|    5. Factory: ScoringStrategyFactory                             |
|  - Events / Observer (com.tenderhaat.events.*):                   |
|    6. Observer: ProcurementNotificationObserver + NotificationChannel|
+-------------------------------------------------------------------+
                                  |
                                  v
+-------------------------------------------------------------------+
| Persistence & Database Layer                                      |
|  - Auth Adapters: JpaAuthAccountGateway, JpaRevokedTokenStore     |
|  - JPA Entities & Repositories (com.tenderhaat.domain.*)          |
|  - Flyway Migrations (V1__init_schema.sql, V2__seed_roles.sql)    |
|    -> PostgreSQL 16 (11 normalized tables)                        |
+-------------------------------------------------------------------+
```

### Cross-Cutting Infrastructure
- **Security & RBAC (`SecurityConfig.java`, `SecurityRoles.java`, `@PreAuthorize`):** Stateless Bearer JWT (`SessionCreationPolicy.STATELESS`), `BCryptPasswordEncoder(12)`, strict CSP headers, persistent JWT `jti` revocation (`JpaRevokedTokenStore`), and sanitized JSON `Problem` error responses (`401`/`403`).
- **Time Consistency (`TimeConfig.java`):** Single `Clock.systemUTC()` bean so deadline comparisons, JWT expiry, and tender closing gates remain consistent and deterministically testable.
- **Unified Error Mapping (`ApiException.java`, `GlobalExceptionHandler.java`):** Maps validation errors (`400`), auth/permission errors (`401`/`403`), missing records (`404`), constraint or state conflicts (`409`), and unexpected errors (`500`) to `Problem` JSON without stack traces.

---

## 2. Implemented Design Patterns & Justifications

### 2.1 State Pattern — `TenderStateMachine`
- **Code Location:** `com.tenderhaat.pattern.TenderStateMachine`
- **Problem Solved:** Tender actions (`publish`, `close`, `cancel`, `award`, draft edit/delete) are legal only from specific states and under strict time/data preconditions. Scattering `if (tender.getStatus() == ...)` checks across `TenderService` and `ApprovalService` makes illegal transitions easy to miss.
- **Implementation:** Uses an internal `TenderState` interface backed by five state classes (`DraftState`, `PublishedState`, `ClosedState`, `AwardedState`, `CancelledState`) in an `EnumMap<TenderStatus, TenderState>` over the five persisted `TenderStatus` values (`DRAFT`, `PUBLISHED`, `CLOSED`, `AWARDED`, `CANCELLED`). Intermediate evaluation/approval stages (`PENDING_EVALUATION`, `EVALUATING`, `PENDING_APPROVAL`) are derived in `ProcurementWorkflowSupport.deriveProgressStage(...)` from `BidEvaluation`, `AuditLog`, `ApprovalDecision`, and `ContractAward` records without modifying `V1__init_schema.sql`.
- **Verified By:** `TenderStateMachineTest` (6 unit tests).

### 2.2 Specification Pattern — `TenderSpecifications`
- **Code Location:** `com.tenderhaat.pattern.TenderSpecifications` (executed via `TenderRepository extends JpaRepository<Tender, Long>, JpaSpecificationExecutor<Tender>`)
- **Problem Solved:** Public browse and buyer dashboard endpoints combine optional filters (public status visibility, buyer org scope, escaped wildcard keyword search across `title`/`description`/`tenderCode`, min/max budget, and open-for-bidding deadline filter) without combinatorial repository query methods.
- **Implementation:** Composable `Specification<Tender>` predicates (`publicVisible`, `hasPublicBrowseStatus`, `ownedByBuyerOrg`, `searchText`, `budgetMin`, `budgetMax`, `openForBidding`, `buildPublicBrowseSpec`, `buildBuyerOwnSpec`). `hasPublicBrowseStatus` returns `cb.disjunction()` if `DRAFT` or `CANCELLED` is requested publicly, preventing status-filter bypasses.
- **Verified By:** `TenderSpecificationsTest` (4 unit tests) and `TenderServiceTest` / `TenderHaatApiIntegrationIT`.

### 2.3 Chain of Responsibility — `BidValidationChain` & Handlers
- **Code Location:** `com.tenderhaat.pattern.BidValidationChain`, `BidValidationHandler`, `AbstractBidValidationHandler`, `BidValidationContext`, and five concrete handlers:
  1. `SupplierEligibilityHandler` (active `SELLER` role, supplier org membership, no self-bidding on own buyer org, bid ownership for updates/withdrawals)
  2. `TenderOpenForBiddingHandler` (`tender.status == PUBLISHED`)
  3. `BidDeadlineHandler` (`now < tender.submissionDeadline` via UTC `Clock`)
  4. `DuplicateAndWithdrawStateHandler` (one active bid per `(tender_id, supplier_org_id)`, allowing pre-deadline reactivation of `WITHDRAWN` bids while rejecting duplicate active submissions with `409`)
  5. `BidAmountAndProposalHandler` (`amount > 0`, `amount <= estimatedBudget`, non-blank `technicalProposal`; skipped for `WITHDRAW`)
- **Problem Solved:** Decouples five independent bid invariants into single-purpose, short-circuiting handlers executed in order before persisting or mutating a `Bid`.
- **Verified By:** `BidValidationChainTest` (6 unit tests) and `BidServiceTest` (5 unit tests).

### 2.4 Strategy + Factory — `ScoringStrategy` & `ScoringStrategyFactory`
- **Code Location:** `com.tenderhaat.pattern.ScoringStrategy`, `ScoringAlgorithm`, `ScoringCriteria`, `BidScoreInput`, `WeightedScoringStrategy`, `QualityCostScoringStrategy`, `LowestPriceScoringStrategy`, and `ScoringStrategyFactory`
- **Problem Solved:** Different procurement evaluations require distinct eligibility thresholds and composite scoring math (`WEIGHTED_SCORE` default 60/40, `QCBS` default 70/30 with min technical 70.00, and `LOWEST_PRICE` normalizing `lowestAmount * 100 / bidAmount` while enforcing budget and minimum technical thresholds). Hardcoding switch blocks inside `EvaluationService` or `ProcurementWorkflowSupport` couples orchestration to scoring formulas.
- **Implementation:** Each `ScoringStrategy` bean encapsulates `isEligible(...)` and `computeScore(...)` for its `ScoringAlgorithm`. `ScoringStrategyFactory` registers all `ScoringStrategy` beans in an `EnumMap` and resolves the requested algorithm cleanly (defaulting `null` to `WEIGHTED_SCORE` and failing fast on unsupported algorithms).
- **Verified By:** `ScoringStrategyAndFactoryTest` (4 unit tests) and `EvaluationServiceTest` (4 unit tests).

### 2.5 Observer Pattern — `ProcurementNotificationObserver` & `LoggingNotificationChannel`
- **Code Location:** `com.tenderhaat.events.ProcurementNotificationObserver`, `NotificationChannel`, `LoggingNotificationChannel`, `NotificationMessage`, `RecommendationSubmittedEvent`, `TenderDecisionRecordedEvent`, `ContractAwardedEvent`
- **Problem Solved:** Separates core transactional state transitions in `ApprovalService` (recommendation submitted, buyer approval/rejection recorded, contract awarded) from downstream notification dispatch.
- **Transaction & Rollback Semantics:**
  - **Mandatory Audit Trail (`AuditLog`):** Written synchronously inside the caller's `@Transactional` method (`TenderService`, `BidService`, `EvaluationService`, `ApprovalService`). If audit persistence fails, the entire state change or contract award rolls back atomically.
  - **Notifications (`ProcurementNotificationObserver`):** Annotated with `@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)`, ensuring `NotificationChannel` (`LoggingNotificationChannel`) is invoked **only** after the database transaction commits and never emits notifications for rolled-back transactions.

---

## 3. Security Enforcement, Anti-Leak Controls & Concurrency

### 3.1 Route Authorization & Service-Level Ownership Matrix
`SecurityConfig.java` combines URL matchers with `@EnableMethodSecurity` (`@PreAuthorize`) and service-layer organization ownership checks (`TenderService`, `BidService`, `ProcurementWorkflowSupport`):

| Route Pattern | URL Matcher (`SecurityConfig`) | `@PreAuthorize` Gate | Service-Layer Ownership & State Checks |
| --- | --- | --- | --- |
| `POST /api/auth/register`, `/login` | `.permitAll()` | Public | `ADMIN` self-registration blocked (`403`); BCrypt verification; org policy enforced in `JpaAuthAccountGateway`. |
| `GET /api/tenders`, `GET /api/tenders/{id}` | `.permitAll()` | Public | `TenderSpecifications` excludes `DRAFT`/`CANCELLED` from browse; `getTenderDetail` rejects (`403`) `DRAFT` (non-owner) and `CANCELLED` (non-owner/non-admin). |
| `GET /api/tenders/mine`, `POST /api/tenders/**`, `PUT`, `DELETE` | `hasRole(BUYER)` | `hasRole('BUYER')` | Verifies active `BUYER` org (`buyerOrg.id == caller.organization.id`), `TenderStateMachine` transitions, and UTC deadline for `/close`. |
| `GET /api/bids/mine`, `POST/PUT/DELETE /api/bids/**` | `hasRole(SELLER)` | `hasRole('SELLER')` | `BidValidationChain` enforces `PUBLISHED`, `now < deadline`, supplier org ownership, no self-bidding, and budget cap. |
| `GET /api/bids/tender/{tenderId}` | `hasAnyRole(BUYER, ADMIN)` | `hasAnyRole('BUYER', 'ADMIN')` | **Sealed-bid barrier:** `403` until `tender.status` is `CLOSED`/`AWARDED` and `now >= deadline`; `BUYER` restricted to own `buyerOrg`; excludes `WITHDRAWN` bids. |
| `GET /api/bids/{id}` | `hasAnyRole(SELLER, BUYER, ADMIN)` | `hasAnyRole('SELLER', 'BUYER', 'ADMIN')` | `SELLER` limited to own `supplierOrg`; `BUYER` (own org) & `ADMIN` blocked (`403`) until closed & past deadline. |
| `POST/PUT/DELETE /api/evaluations/**` | `hasRole(ADMIN)` | `hasRole('ADMIN')` | `Tender` must be `CLOSED` and past deadline, not `AWARDED`, and not locked by pending recommendation (`409`). |
| `GET /api/evaluations/**` | `.authenticated()` | `hasAnyRole('ADMIN', 'BUYER')` | `ProcurementWorkflowSupport.assertBuyerOrAdminCanInspectClosedTender` blocks pre-closure access and non-owning buyers (`403`). |
| `POST /api/approvals`, `GET /api/approvals/pending`, `POST /api/approvals/{tenderId}/approve\|reject` | `hasRole(ADMIN)` (`POST /api/approvals`), `hasRole(BUYER)` (`/pending`, `/approve`, `/reject`) | Matching `@PreAuthorize` | Enforces all non-withdrawn bids evaluated, compliant winner/deviation comments, and owning `BUYER` org (`403` otherwise). |
| `GET /api/approvals/tender/{tenderId}`, `GET /api/audit/tender/{tenderId}` | `.authenticated()` | `hasAnyRole('ADMIN', 'BUYER')` | `ProcurementWorkflowSupport.assertBuyerOrAdminCanInspectTender` restricts to `ADMIN` or owning `BUYER` org (`403` otherwise). |
| `GET /api/awards/tender/{tenderId}`, `GET /api/awards/mine` | `.authenticated()` | `hasAnyRole('ADMIN', 'BUYER', 'SELLER')` | `/mine` scopes results to caller's organization (`ADMIN` sees all); `/tender/{tenderId}` returns finalized `ContractAward` (`404` if not awarded). |

### 3.2 Preventing Indirect Bid Disclosure
- **Audit Logs (`BidService`):** Bid submission, update, and withdrawal audit entries (`BID_SUBMITTED`, `BID_RESUBMITTED`, `BID_UPDATED`, `BID_WITHDRAWN`) are recorded under entity `Bid` without including bid `amount` or `technicalProposal` text. `AuditController` (`GET /api/audit/tender/{tenderId}`) queries `Tender`-entity audit logs (`TENDER_*`, `EVALUATION_*`, `RECOMMENDATION_SUBMITTED`, `APPROVAL_*`) and restricts access to `ADMIN` or the owning `BUYER`.
- **Evaluations & Rankings:** `EvaluationService` blocks creation, updates, listing, and ranking until `tender.status` is `CLOSED`/`AWARDED` and `now >= submissionDeadline`.
- **Public Tender Listings:** `TenderDtos.TenderSummaryResponse` and `TenderDetailResponse` expose only tender metadata and `biddingOpen`, never bid amounts or bidder identities.

### 3.3 Transaction Boundaries & Locking Strategy
- **Pessimistic Locking on `Tender` (`TenderRepository.findLockedById`):** Uses `@Lock(LockModeType.PESSIMISTIC_WRITE)` (`SELECT ... FOR UPDATE`) on the parent `Tender` row during draft updates/deletes, `publish`, `close`, `cancel`, `BidService` submit/update/withdraw, `EvaluationService` mutations, and `ApprovalService` recommendation/approval/rejection. This eliminates close-vs-bid cutoff races and concurrent award/recommendation races.
- **Database Uniqueness Guards:** `V1__init_schema.sql` enforces `uq_bid_tender_supplier (tender_id, supplier_org_id)`, `uq_bid_evaluation_bid_evaluator (bid_id, evaluator_id)`, `uq_contract_awards_tender (tender_id)`, and `uq_contract_awards_winning_bid (winning_bid_id)` (`DataIntegrityViolationException` -> `409 Conflict` via `GlobalExceptionHandler`).
- **Atomic Award Finalization (`ApprovalService.approveRecommendation`):** Executes inside a single `@Transactional` method: transitions `Tender.status -> AWARDED` via `TenderStateMachine`, marks winning `Bid` `AWARDED` and competing active bids `REJECTED`, persists `ApprovalDecision(APPROVED)`, inserts `ContractAward`, writes `AuditLog(APPROVAL_APPROVED)`, and publishes domain events delivered after commit.
