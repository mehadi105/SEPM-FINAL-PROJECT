# TenderHaat — Backend Architecture & Design Patterns

**Module Focus:** Layered Spring Boot Architecture & Pattern Justification (Roll 2207104)

> **Implementation honesty note:** On the current `develop` branch, only the Spring Boot skeleton, environment configuration, static UI preview shell, exception handling (`ApiException`, `GlobalExceptionHandler`), `TimeConfig`, and the stateless JWT/BCrypt auth foundation (`com.tenderhaat.auth`, `SecurityConfig`, `AuthController`) are merged. The domain entities, repositories, Flyway schema, procurement controllers/services, and the design-pattern classes documented below are **planned architecture** to be merged in Day 2 and subsequent feature PRs.

---

## 1. Layered Application Architecture

TenderHaat follows a standard Spring Boot layered architecture with explicit boundaries between HTTP transport, security, business rules, and persistence:

```text
+-------------------------------------------------------------------+
| Presentation & Security Layer                                     |
|  - Static UI Shell (src/main/resources/static/*)                  |
|  - SecurityConfig + JwtAuthenticationFilter (stateless Bearer JWT)|
|  - REST Controllers (/api/auth [merged], /api/tenders, /api/bids, |
|    /api/evaluations, /api/approvals, /api/awards, /api/audit,     |
|    /api/notifications [planned])                                  |
|  - GlobalExceptionHandler + Bean Validation (@Valid DTOs)         |
+-------------------------------------------------------------------+
                                  |
                                  v
+-------------------------------------------------------------------+
| Service & Domain Rules Layer                                      |
|  - AuthService [merged]                                           |
|  - Planned: TenderService, BidService, EvaluationService,         |
|    ApprovalService, AwardService, AuditService, NotificationService|
|  - Planned Patterns (com.tenderhaat.pattern.*):                   |
|    TenderStateMachine, TenderSpecifications, BidValidationChain,  |
|    EvaluationStrategy + Factory, Domain Event Observers           |
+-------------------------------------------------------------------+
                                  |
                                  v
+-------------------------------------------------------------------+
| Persistence Boundary & Data Layer                                 |
|  - AuthAccountGateway, RevokedTokenStore [interfaces merged]      |
|  - Planned: Spring Data JPA Repositories + JpaSpecificationExecutor|
|  - Planned: JPA Entities (@Version optimistic locking)            |
|  - Planned: Flyway SQL Migrations (V1__init.sql) -> PostgreSQL 16 |
+-------------------------------------------------------------------+
```

### Cross-Cutting Infrastructure Already Merged on `develop`
- **Security & RBAC (`SecurityConfig.java`, `SecurityRoles.java`):** Enforces stateless sessions (`SessionCreationPolicy.STATELESS`), `BCryptPasswordEncoder(12)`, strict CSP headers, and route-level access rules for `ADMIN`, `BUYER`, and `SELLER`, returning sanitized JSON errors via `RestAuthenticationEntryPoint` (`401`) and `RestAccessDeniedHandler` (`403`).
- **Time Consistency (`TimeConfig.java`):** Exposes a single `Clock.systemUTC()` bean so deadline comparisons, JWT expiration, and state closing checks remain consistent and deterministically testable with fixed clocks.
- **Unified Error Mapping (`ApiException.java`, `GlobalExceptionHandler.java`):** Maps validation errors (`400`), auth failures (`401`/`403`), missing records (`404`), database constraint or optimistic-locking conflicts (`409`), and pending persistence gateways (`503`) to the `Problem` JSON record without leaking stack traces.

---

## 2. Intended Design Patterns (Planned — Not Yet Merged)

Each pattern below is selected to solve a concrete procurement domain problem without over-engineering. None of these pattern classes exist on `develop` yet; `TenderStateMachine` and `TenderSpecifications` are scheduled first in `feature/day2-tender-rules-2207104` after the schema PR merges.

### 2.1 State Pattern — `TenderStateMachine`
- **Target Package:** `com.tenderhaat.pattern.TenderStateMachine` (Day 2 deliverable)
- **Problem Solved:** Tender actions (`publish`, `close`, `startEvaluation` / `evaluate`, `submitForApproval`, `approve`, `reject`, `cancel`) are only legal in specific lifecycle states. Scattering `if (tender.getStatus() == ...)` checks across `TenderService`, `BidService`, `EvaluationService`, and `ApprovalService` makes illegal transitions easy to miss and hard to audit.
- **Intended Design:** Model legal transitions explicitly per `TenderStatus` (`DRAFT`, `PUBLISHED`, `CLOSED`, `EVALUATING`, `PENDING_APPROVAL`, `AWARDED`, `CANCELLED`). Each transition validates preconditions (such as state eligibility and deadline checks) and either returns/applies the next valid state or throws `ApiException.conflict(...)` / `ApiException.badRequest(...)`.
- **Verification Target:** Unit-tested for every allowed transition, rejection loop (`PENDING_APPROVAL -> EVALUATING`), cancellation rule, and terminal/illegal transition rejection.

### 2.2 Specification Pattern — `TenderSpecifications`
- **Target Package:** `com.tenderhaat.pattern.TenderSpecifications` (Day 2 deliverable)
- **Problem Solved:** Tender browsing and dashboard queries combine several optional filters (status visibility for anonymous/seller vs buyer owner, category, search keyword, budget bounds, closing deadline window). Writing separate Spring Data derived query methods for every filter combination leads to repository method explosion.
- **Intended Design:** Implement composable `org.springframework.data.jpa.domain.Specification<Tender>` predicates in `TenderSpecifications` executed via `JpaSpecificationExecutor<Tender>`. Public browse predicates explicitly exclude `DRAFT` and `CANCELLED` tenders, while buyer dashboard queries filter by `ownerId`.
- **Verification Target:** Unit/repository tests confirming public specifications hide drafts and cancelled tenders and compose filters cleanly.

### 2.3 Chain of Responsibility — Bid Submission & Edit Validation Pipeline
- **Target Area:** `com.tenderhaat.pattern` / `BidService` (planned after schema & core tender PRs)
- **Problem Solved:** Submitting or updating a supplier bid requires multiple independent checks (actor is `SELLER` and not the tender's `BUYER`, tender is `PUBLISHED`, current UTC time is strictly before `submissionDeadline`, no duplicate active bid exists for `(tender_id, seller_id)`, bid amount is positive and within `tender.budget`, delivery days and proposal fields are valid). A monolithic validator method becomes rigid and difficult to test case-by-case.
- **Intended Design:** Define a lightweight `BidValidationHandler` interface (or ordered list of validators) where each step checks one invariant and either short-circuits with `ApiException` (`400`, `403`, or `409`) or delegates to the next handler in the chain.
- **Verification Target:** Unit tests verifying short-circuiting on the first failing rule (e.g., expired window, over-budget amount, duplicate bid) without invoking downstream steps.

### 2.4 Strategy & Factory Patterns — Bid Evaluation Scoring
- **Target Area:** `com.tenderhaat.pattern` / `EvaluationService` (planned)
- **Problem Solved:** Reference payloads (`TenderHaat.postman_collection.json`, `TEST_PLAN.md`) configure tenders with an `evaluationMethod` such as `WEIGHTED_SCORE` (using `priceWeight`, `technicalWeight`, `experienceWeight`, `deliveryWeight` summing to 100 and `targetDeliveryDays`) or `LOWEST_PRICE` (with compliance/threshold verification). Hardcoding switch statements inside `EvaluationService` couples service orchestration to scoring math.
- **Intended Design:**
  - **Strategy:** Define a `BidScoringStrategy` interface computing a normalized score from a `Tender`, `Bid`, and committee evaluation input (`technicalScore`, `compliant`). Provide concrete implementations for `WeightedScoreStrategy` (evaluating all four weighted components) and `LowestPriceStrategy` (ranking compliant bids by price).
  - **Factory:** Define a `ScoringStrategyFactory` that selects and returns the matching `BidScoringStrategy` implementation based on the tender's `EvaluationMethod` enum, failing fast on unsupported methods.
- **Verification Target:** Unit tests (matching the planned 9 pattern tests in `docs/TEST_PLAN.md`, including the 4-component weighted score calculation expecting `80.00`).

### 2.5 Observer Pattern — Procurement Audit & Notifications
- **Target Area:** Domain events + Spring `@EventListener` / `@TransactionalEventListener` (planned)
- **Problem Solved:** Key lifecycle events (tender published, tender closed, bid submitted, recommendation submitted, award approved/rejected) must record rows in the audit log (`/api/audit/tender/{id}`) and notify affected participants (`/api/notifications`, such as the winning supplier on award). Calling `AuditService` and `NotificationService` directly inside every transition method tightly couples core state transitions to secondary side effects.
- **Intended Design:** Publish typed domain events (e.g., `TenderTransitionedEvent`, `BidSubmittedEvent`, `AwardApprovedEvent`) via Spring's `ApplicationEventPublisher`. Dedicated observer listeners subscribe to these events to persist audit trail entries and user notifications cleanly.

---

## 3. Data Integrity, Concurrency, and Trust Boundaries

- **Concurrency & Uniqueness:**
  - `Tender` and `Bid` entities will carry JPA `@Version` optimistic locking fields; `GlobalExceptionHandler` already maps `ObjectOptimisticLockingFailureException` and `DataIntegrityViolationException` to HTTP `409 Conflict`.
  - Database unique constraints on `(tender_id, seller_id)` for bids and `(tender_id)` for awards prevent duplicate bids or double awards under concurrent requests.
- **Sealed-Bid Confidentiality Enforcement:**
  - Server-side authorization in `BidService` / controllers must verify both role (`ADMIN` or owning `BUYER`) and tender state/deadline before returning `/api/bids/tender/{tenderId}`. UI disabling alone is never treated as a security control.
- **Database Isolation:**
  - `application.yml` targets PostgreSQL on port `5432` (`tenderhaat`), while `application-test.yml` isolates tests onto port `5433` (`tenderhaat_test`) with Flyway (`classpath:db/migration`) and `hibernate.ddl-auto: validate`.
