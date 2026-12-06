# TenderHaat — Project Scope

**Course:** CSE 3220 — Software Engineering Lab
**Module Focus:** Procurement Domain, Role Boundaries & Workflow Scope (Roll 2207104)

## 1. Purpose and Academic Scope

TenderHaat is a role-based e-tendering and bid evaluation web application built with Java 21, Spring Boot 3.5, Spring Security, Spring Data JPA, Flyway, and PostgreSQL. Its goal is to demonstrate clean backend authorization, server-enforced tender lifecycle rules, sealed-bid confidentiality before closing, structured bid evaluation, and auditability in a collaborative team project.

### In Scope
- **Role-based accounts (`BUYER`, `SELLER`, `ADMIN`):**
  - Self-registration for `BUYER` and `SELLER` accounts (both roles require a unique `companyName` / organization name of 2–160 characters), with BCrypt password hashing (cost 12) and stateless HMAC-SHA256 JWT authentication.
  - Environment-bootstrapped `ADMIN` account (`AdminBootstrap`) for evaluation committee actions (public `ADMIN` self-registration is blocked with `403 Forbidden`).
  - Immediate token revocation on logout via a persistent JWT `jti` denylist (`JpaRevokedTokenStore` backed by `revoked_tokens`).
- **Tender lifecycle management (`BUYER`):**
  - Creating draft tenders (`tenderCode`, `title`, `description`, `estimatedBudget`, UTC `submissionDeadline`) within the buyer's organization (`buyerOrg`).
  - Updating or deleting own `DRAFT` tenders, publishing tenders to `PUBLISHED`, closing expired tenders after the actual deadline (`CLOSED`), and cancelling eligible pre-award tenders (`CANCELLED`).
- **Confidential supplier bidding (`SELLER`):**
  - Discovering public `PUBLISHED`, `CLOSED`, and `AWARDED` tenders via specification-based filters and submitting one active bid per `(tender_id, supplier_org_id)` before `submissionDeadline`.
  - Viewing, updating, or soft-withdrawing (`WITHDRAWN`) own bid strictly prior to deadline/closing, with pre-deadline reactivation supported in place.
  - Server-side blocking of premature bid opening by buyers or committee members until the deadline has passed and the tender is `CLOSED` or `AWARDED`.
- **Bid evaluation, recommendation, and award approval (`ADMIN` & `BUYER`):**
  - Committee (`ADMIN`) evaluating closed bids (`technicalScore`, `financialScore`, `qualified`, `remarks`) and ranking compliant bids via Strategy + Factory scoring (`WEIGHTED_SCORE`, `QCBS`, `LOWEST_PRICE`), then recommending a compliant winner (requiring written justification when deviating from rank #1).
  - Purchasing owner (`BUYER`) reviewing pending recommendations (`GET /api/approvals/pending`) and either approving (`AWARDED`, creating a single `ContractAward`) or rejecting/returning (`RETURNED`/`REJECTED`) for committee re-evaluation.
- **Audit trail & notifications:**
  - Recording state-changing procurement actions synchronously in `audit_logs` and dispatching post-commit `NotificationMessage` events via `ProcurementNotificationObserver` (`LoggingNotificationChannel`).
- **Engineering & delivery requirements:**
  - PostgreSQL schema managed by Flyway migrations (`V1` + `V2`), unit/slice tests, PostgreSQL-backed integration tests, multi-stage `Dockerfile` + `docker-compose.yml`, GitHub Actions CI (`Java 21 tests and package` + `Docker image build`), and Render Blueprint (`render.yaml`).

---

## 2. Out of Scope & Known Limitations

TenderHaat is an academic software engineering project, **not** an official government e-GP platform or production procurement system. The following are explicitly out of scope:

1. **Statutory / Legal Compliance:** Evaluation weights and scoring formulas are academic examples, not authoritative Bangladesh PPA/PPR e-GP rules. No tender security deposits, bank guarantees, or legally binding digital signatures are supported.
2. **Financial Transactions:** No payment gateway, invoicing, escrow, or contract billing integration.
3. **Cryptographic Bid Sealing:** Sealed-bid confidentiality is enforced at the API, repository query, authorization, and state/deadline layers. Bid rows are stored as standard database columns, so DB-level encryption/HSM sealing against a DBA is out of scope.
4. **Supplier KYB / Identity Verification:** Organization names are validated for uniqueness without external trade license checks, TIN/VAT verification, or organization invitation workflows.
5. **Tamper-Evident External Audit Logs:** Audit records are stored in the `audit_logs` relational table rather than an immutable append-only external log store.
6. **External Email/SMS Delivery & Enterprise Ops:** `ProcurementNotificationObserver` dispatches committed notifications to `LoggingNotificationChannel` rather than external SMTP/SMS providers; password reset, MFA, rate limiting, and multi-region clustering are omitted.

---

## 3. Role Responsibilities

| Role | Primary Responsibilities | Restricted / Forbidden Actions |
| --- | --- | --- |
| **Anonymous / Public** | Browse active public tender summaries (`PUBLISHED`, `CLOSED`, `AWARDED`), view `/actuator/health`, register as `BUYER` or `SELLER`, log in. | Cannot read `DRAFT` or `CANCELLED` tenders; cannot view bids, evaluations, approvals, awards, or audit logs; cannot self-register as `ADMIN`. |
| **`BUYER`** (Purchasing Org) | Create `DRAFT` tenders; edit/delete own org's drafts; publish own org's drafts; close own org's tenders once deadline passes; cancel eligible pre-award tenders; view non-withdrawn bids & evaluations after closure; approve or reject/return pending award recommendations on own org's tenders; view own tender audit log. | Cannot edit/publish/close/cancel another buyer organization's tender; cannot submit bids; cannot evaluate bids or create recommendations; cannot inspect sealed bids before deadline and tender closure. |
| **`SELLER`** (Supplier Org) | Browse open `PUBLISHED` tenders; submit one active bid per tender before `submissionDeadline`; view, edit, or soft-withdraw own org's bid before deadline/closing; view finalized awards (`/api/awards/mine`, `/api/awards/tender/{tenderId}`). | Cannot create/manage tenders; cannot inspect competitor bids; cannot maintain multiple active bids on the same tender; cannot edit/withdraw after deadline or closure; cannot evaluate, view evaluations, inspect audit logs, or approve awards. |
| **`ADMIN`** (Evaluation Committee) | Bootstrapped via environment variables; open and evaluate closed bids; update/delete evaluations while unlocked; rank bids under `WEIGHTED_SCORE`/`QCBS`/`LOWEST_PRICE`; recommend a compliant winner (justifying any deviation from rank #1); inspect audit logs and awards. | Cannot self-register via `/api/auth/register`; cannot evaluate bids while a tender is `DRAFT`/`PUBLISHED`/`CANCELLED` or before its deadline; cannot mutate evaluations while a recommendation is `PENDING_APPROVAL`; cannot unilaterally bypass `BUYER` approval to finalize an award. |

---

## 4. End-to-End Tender-to-Award Workflow

For complete request/response payloads and HTTP status codes, see [API_CONTRACT.md](API_CONTRACT.md) and [AUTH_API_CONTRACT.md](AUTH_API_CONTRACT.md).

1. **Account Setup & Auth (`AuthController`):** `BUYER` and `SELLER` register via `POST /api/auth/register` and authenticate via `POST /api/auth/login` to obtain a bearer JWT. `ADMIN` is bootstrapped via `BOOTSTRAP_ADMIN_EMAIL` / `BOOTSTRAP_ADMIN_PASSWORD` (`AdminBootstrap`).
2. **Draft & Publish (`TenderController`):** Owning `BUYER` creates a `DRAFT` tender (`POST /api/tenders`), optionally edits/deletes while `DRAFT`, and publishes (`POST /api/tenders/{id}/publish`) to `PUBLISHED`.
3. **Sealed Bidding (`BidController`):** `SELLER` submits a sealed bid (`POST /api/bids`) before `submissionDeadline`. `BidValidationChain` enforces role/org eligibility, `PUBLISHED` status, UTC deadline, uniqueness (`uq_bid_tender_supplier`, supporting reactivation of `WITHDRAWN` bids before deadline), budget ceiling, and proposal presence. Pre-closure bid opening (`GET /api/bids/tender/{tenderId}`) returns `403`.
4. **Tender Closing (`TenderController`):** Once UTC `now >= submissionDeadline`, the owning `BUYER` closes the tender (`POST /api/tenders/{id}/close`), transitioning `PUBLISHED -> CLOSED` and blocking further bidding changes.
5. **Evaluation & Ranking (`EvaluationController`):** `ADMIN` evaluates closed non-withdrawn bids (`POST /api/evaluations`, `PUT /api/evaluations/{id}`, `DELETE /api/evaluations/{id}`) and ranks candidates via `GET /api/evaluations/tender/{tenderId}/ranking` (`ScoringStrategyFactory`: `WEIGHTED_SCORE`, `QCBS`, `LOWEST_PRICE`).
6. **Recommendation (`ApprovalController`):** Once all active bids are evaluated, `ADMIN` recommends a compliant bid (`POST /api/approvals`), deriving stage `PENDING_APPROVAL` and publishing `RecommendationSubmittedEvent` after commit.
7. **Approval or Return (`ApprovalController` & `AwardController`):** Owning `BUYER` lists `GET /api/approvals/pending` and either approves (`POST /api/approvals/{tenderId}/approve`) — atomically transitioning `Tender.status -> AWARDED`, recording `ApprovalDecision(APPROVED)` + single `ContractAward` + `AuditLog`, and publishing `TenderDecisionRecordedEvent` + `ContractAwardedEvent` — or rejects/returns (`POST /api/approvals/{tenderId}/reject`) with comments so the committee can re-evaluate.

---

## 5. Implementation Status & Verification Evidence (`develop` post-PR #17)

All core backend, frontend, Docker, and CI deliverables are merged on `develop` (`1633908` / PR #17):

- **Merged Modules:**
  - **Auth & Security:** `AuthController`, `AuthService`, `JwtService`, `JwtAuthenticationFilter`, `SecurityConfig`, `JpaAuthAccountGateway`, `JpaRevokedTokenStore`, `AdminBootstrap`.
  - **Persistence:** Flyway migrations `V1__init_schema.sql` (11 tables) and `V2__seed_roles.sql`, JPA entities, and Spring Data repositories (`com.tenderhaat.domain.*`).
  - **Domain Controllers, Services & Patterns:** `TenderController`/`TenderService` (`TenderStateMachine`, `TenderSpecifications`), `BidController`/`BidService` (`BidValidationChain` + 5 handlers), `EvaluationController`/`EvaluationService` (`ScoringStrategyFactory` + `WeightedScoringStrategy`, `QualityCostScoringStrategy`, `LowestPriceScoringStrategy`), `ApprovalController`/`AwardController`/`AuditController`/`ApprovalService`/`ProcurementWorkflowSupport`, and `ProcurementNotificationObserver` (`LoggingNotificationChannel`).
  - **Frontend & Infrastructure:** Role-aware UI (`src/main/resources/static/*`), `Dockerfile`, `docker-compose.yml`, `render.yaml`, `docs/DEPLOYMENT.md`, and `.github/workflows/ci.yml`.
- **Verified CI & Test Evidence (see [TEST_PLAN.md](TEST_PLAN.md)):**
  - **68 Surefire unit & WebMvc slice tests** across 16 test classes (including 24 service-layer unit tests and 19 pattern tests).
  - **29 Failsafe PostgreSQL + Flyway integration tests** across 5 IT classes (23 controller/API ITs including `TenderHaatApiIntegrationIT` and `EvaluationApprovalAwardIT`, plus 6 `@DataJpaTest` repository/migration ITs in `DatabaseMigrationAndRepositoryIT`).
  - **Combined `mvn -B -ntp clean verify` total:** **97 passing tests** (0 failures, 0 errors, 0 skipped), verified in GitHub Actions `develop` run #62 (`1633908`, `https://github.com/mehadi105/SEPM-FINAL-PROJECT/actions/runs/47551682256`), including red-to-green CI proof (runs #49/#50) and Docker Compose validation.
  - **Deployment Readiness Note:** `render.yaml` and the `ci.yml` `Deploy to Render` job (`production` environment) are configured; live Render deployment is triggered once the repository admin configures the GitHub `production` environment with `RENDER_DEPLOY_HOOK_URL` and Render service environment variables.
