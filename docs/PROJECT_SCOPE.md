# TenderHaat — Project Scope

**Course:** CSE 3220 — Software Engineering Lab
**Module Focus:** Procurement Domain, Role Boundaries & Workflow Scope (Roll 2207104)

## 1. Purpose and Academic Scope

TenderHaat is a role-based e-tendering and bid evaluation web application built with Java 21, Spring Boot 3.5, Spring Security, Spring Data JPA, Flyway, and PostgreSQL. Its goal is to demonstrate clean backend authorization, server-enforced tender lifecycle rules, sealed-bid confidentiality before closing, structured bid evaluation, and auditability in a collaborative team project.

### In Scope
- **Role-based accounts (`BUYER`, `SELLER`, `ADMIN`):**
  - Self-registration for `BUYER` and `SELLER` accounts (`SELLER` accounts require a non-blank `companyName`), with BCrypt password hashing (cost 12) and stateless HMAC-SHA256 JWT authentication.
  - Environment-bootstrapped `ADMIN` account for evaluation committee actions (public `ADMIN` self-registration is blocked with `403 Forbidden`).
  - Immediate token revocation on logout via a persistent JWT `jti` denylist (`RevokedTokenStore`).
- **Tender lifecycle management (`BUYER`):**
  - Creating draft tenders (`tenderCode`, title, description, `estimatedBudget`, UTC `submissionDeadline`, and scoring configuration) within the buyer's organization (`buyerOrg`).
  - Updating or deleting own `DRAFT` tenders, publishing tenders to `PUBLISHED`, closing expired tenders after the actual deadline, and cancelling eligible pre-award tenders.
- **Confidential supplier bidding (`SELLER`):**
  - Discovering published tenders and submitting one bid per `(tender_id, supplier_org_id)` before `submissionDeadline`.
  - Viewing, updating, or withdrawing own bid strictly prior to deadline/closing.
  - Server-side blocking of premature bid opening by buyers or committee members until the deadline has passed and the tender is closed.
- **Bid evaluation, recommendation, and award approval (`ADMIN` & `BUYER`):**
  - Committee (`ADMIN`) evaluating closed bids with technical/financial scores, compliance decisions, and strategy-based ranking, then recommending a compliant winner.
  - Purchasing owner (`BUYER`) reviewing pending recommendations and either approving (`AWARDED`, creating a single `ContractAward`) or rejecting/returning for re-evaluation.
- **Audit trail & notifications:**
  - Recording state-changing procurement actions in `audit_logs` and issuing notifications on key outcomes such as contract award.
- **Engineering & delivery requirements:**
  - PostgreSQL schema managed by Flyway migrations, unit tests, PostgreSQL-backed integration tests, Docker Compose packaging, GitHub Actions CI (`Java 21 tests and package`), and Render deployment.

---

## 2. Out of Scope & Known Limitations

TenderHaat is an academic software engineering project, **not** an official government e-GP platform or production procurement system. The following are explicitly out of scope:

1. **Statutory / Legal Compliance:** Evaluation weights and scoring formulas are academic examples, not authoritative Bangladesh PPA/PPR e-GP rules. No tender security deposits, bank guarantees, or legally binding digital signatures are supported.
2. **Financial Transactions:** No payment gateway, invoicing, escrow, or contract billing integration.
3. **Cryptographic Bid Sealing:** Sealed-bid confidentiality is enforced at the API, repository query, authorization, and state/deadline layers. Bid rows are stored as standard database columns, so DB-level encryption/HSM sealing against a DBA is out of scope.
4. **Supplier KYB / Identity Verification:** Organization names and registration numbers are self-declared without external trade license checks, TIN/VAT verification, or organization invitation workflows.
5. **Tamper-Evident External Audit Logs:** Audit records are stored in the `audit_logs` relational table rather than an immutable append-only external log store.
6. **Enterprise Account & Ops Features:** Password reset, MFA, active session management UI, admin key rotation, rate limiting, and high-availability clustering are omitted.
7. **Full Source ZIP Availability Note:** The teammate starter pack (`TenderHaat_Team_Starter_Pack.zip`) supplied assignment guides, `SECURITY_NOTES.md`, `TEST_PLAN.md`, `START_HERE.md`, and `TenderHaat.postman_collection.json`, without bundling `TenderHaat_Complete_Project.zip` on disk. Planned domain/controller contracts here are therefore anchored to the merged `develop` codebase (including `V1__init_schema.sql` and JPA entities) and the starter-pack reference artifacts.

---

## 3. Role Responsibilities

| Role | Primary Responsibilities | Restricted / Forbidden Actions |
| --- | --- | --- |
| **Anonymous / Public** | Browse active public tender summaries (excluding `DRAFT` and `CANCELLED`), view `/actuator/health`, register as `BUYER` or `SELLER`, log in. | Cannot read `DRAFT` or `CANCELLED` tenders; cannot view bids, evaluations, approvals, or audit logs; cannot self-register as `ADMIN`. |
| **`BUYER`** (Purchasing Org) | Create `DRAFT` tenders; edit/delete own org's drafts; publish own org's drafts; close own org's tenders once deadline passes; cancel eligible pre-award tenders; view bids after closure; approve or reject pending award recommendations on own org's tenders; view own tender audit log. | Cannot edit/publish/close/cancel another buyer organization's tender; cannot submit bids; cannot evaluate bids or create recommendations; cannot inspect sealed bids before tender closing. |
| **`SELLER`** (Supplier Org) | Browse open `PUBLISHED` tenders; submit one bid per tender before `submissionDeadline`; view, edit, or withdraw own org's bid before deadline/closing; read own notifications. | Cannot create/manage tenders; cannot inspect competitor bids; cannot maintain multiple active bids on the same tender; cannot edit/withdraw after deadline or closure; cannot evaluate or approve awards. |
| **`ADMIN`** (Evaluation Committee) | Bootstrapped via environment variables; open and evaluate bids after a tender closes; record technical/financial scores, compliance status, and remarks; recommend the highest-ranked compliant bid (or justify deviations) for buyer approval. | Cannot self-register via `/api/auth/register`; cannot evaluate bids while a tender is still `PUBLISHED` or before its deadline; cannot unilaterally bypass `BUYER` approval to finalize an award. |

---

## 4. End-to-End Tender-to-Award Workflow

For current implemented vs. planned HTTP routes, see [API_CONTRACT.md](API_CONTRACT.md) and [AUTH_API_CONTRACT.md](AUTH_API_CONTRACT.md).

1. **Account Setup & Auth (Auth API merged; DB adapters pending):** `BUYER` and `SELLER` register via `POST /api/auth/register` and authenticate via `POST /api/auth/login` to obtain a bearer JWT. `ADMIN` is planned to be provisioned via `BOOTSTRAP_ADMIN_EMAIL` / `BOOTSTRAP_ADMIN_PASSWORD`.
2. **Draft & Publish (`BUYER`, planned):** Buyer creates a `DRAFT` tender (`POST /api/tenders`), sets budget, UTC `submissionDeadline`, and evaluation criteria, then publishes (`POST /api/tenders/{id}/publish`) to transition to `PUBLISHED`.
3. **Sealed Bidding (`SELLER`, planned):** Suppliers submit bids (`POST /api/bids`) before the deadline. Each bid is validated for tender state, deadline, role/ownership, budget ceiling, and uniqueness (`uq_bid_tender_supplier` on `(tender_id, supplier_org_id)`). Buyers and admins cannot read submitted bids via `/api/bids/tender/{tenderId}` while the tender remains open.
4. **Tender Closing (`BUYER`, planned):** Once UTC `now >= submissionDeadline`, the owning buyer closes the tender (`POST /api/tenders/{id}/close`), moving it to `CLOSED` and blocking any further bid submissions, edits, or withdrawals.
5. **Evaluation (`ADMIN`, planned):** The committee evaluates closed bids (`POST /api/evaluations` / `PUT /api/evaluations/{id}`), recording `technical_score`, `financial_score`, and remarks in `bid_evaluations` and updating bid status (`UNDER_EVALUATION`, `QUALIFIED`, `DISQUALIFIED`).
6. **Recommendation (`ADMIN`, planned):** The committee recommends the highest-ranked compliant bid (`POST /api/approvals`), recording a written justification if deviating from top rank or tie-break order.
7. **Approval or Rejection (`BUYER`, planned):** The owning buyer inspects pending decisions (`GET /api/approvals/pending`) and either approves (`POST /api/approvals/{id}/approve`) — recording `ApprovalDecision.APPROVED`, transitioning the tender to `AWARDED`, creating the single unique `ContractAward` (`GET /api/awards/tender/{tenderId}`), and writing an atomic `AuditLog` — or rejects/returns (`POST /api/approvals/{id}/reject`) so the committee can re-evaluate.

---

## 5. Current Implementation Status & Test Reconciliation on `develop`

To keep project scope strictly accurate against [API_CONTRACT.md](API_CONTRACT.md) and [TEST_PLAN.md](TEST_PLAN.md):

### 5.1 Merged and Verified on `develop`
- **Build & CI Skeleton:** `pom.xml` (Spring Boot 3.5.9, Java 21), `TenderHaatApplication.java`, `TimeConfig` (`Clock.systemUTC()`), `ApiException`, `GlobalExceptionHandler`, `.env.example`, `application.yml`, `application-test.yml`, and `.github/workflows/ci.yml` (`Java 21 tests and package` with PostgreSQL 16 service container).
- **Auth & Security Contract Layer:** `SecurityConfig` (stateless JWT, BCrypt cost 12, CSP headers, route RBAC), `SecurityRoles`, `AuthController` (`/api/auth/register`, `/api/auth/login`, `/api/auth/logout`, `/api/auth/me`), `AuthService`, `JwtService`, `JwtAuthenticationFilter`, `RestAuthenticationEntryPoint`, `RestAccessDeniedHandler`, and interface boundaries `AuthAccountGateway` and `RevokedTokenStore`.
- **PostgreSQL Schema & Repositories (PR #7):** Flyway migrations `V1__init_schema.sql` (11 tables) and `V2__seed_roles.sql`, JPA models (`com.tenderhaat.domain.model.*`), and Spring Data repositories (`com.tenderhaat.domain.repository.*`, including `BidRepository` sealed-bid scoped queries).
- **Static UI Shell:** Responsive preview shell under `src/main/resources/static/` with login/register and workspace actions visibly disabled until backend endpoints are wired.
- **Verified CI Evidence (`TEST_PLAN.md` reconciliation):**
  - PR #7 merge run on `develop` (`39be7d5`, GitHub Actions run #22: `https://github.com/mehadi105/SEPM-FINAL-PROJECT/actions/runs/47171804804`, `2026-12-03T18:15:53Z`) completed with `conclusion: success`:
    - **21 Auth & Security unit/MVC tests passed** (`AuthServiceContractTest`: 6, `JwtServiceTest`: 6, `PasswordEncoderTest`: 2, `SecurityConfigAndAuthControllerTest`: 7).
    - **6 PostgreSQL + Flyway repository integration tests passed** (`DatabaseMigrationAndRepositoryIT` against `postgres:16-alpine` `tenderhaat_test` with `ddl-auto: validate`).

### 5.2 Pending Implementation & Integration Verification
The following components are **not yet implemented or end-to-end verified** on `develop`:
- **PostgreSQL-Backed Auth Adapter (`AuthAccountGateway`):** Although `User`, `Organization`, `Role`, and repositories are merged, `AuthAccountGateway` is not wired to PostgreSQL yet (`/api/auth/register` and `/api/auth/login` still return `503 Service Unavailable` at runtime outside mocked unit tests).
- **Persistent Token Revocation (`RevokedTokenStore`):** Although `RevokedToken` and `RevokedTokenRepository` exist, `RevokedTokenStore` is not wired yet (`/api/auth/logout` still returns `503 Service Unavailable`).
- **Admin Bootstrap:** Environment-based `ADMIN` user provisioning (`BOOTSTRAP_ADMIN_EMAIL` / `BOOTSTRAP_ADMIN_PASSWORD`) is not implemented yet.
- **Domain Services, Controllers, & Patterns:** `TenderController`, `BidController`, `EvaluationController`, `ApprovalController`, `DashboardController`, `Award`/`Audit`/`Notification` endpoints, `TenderStateMachine`, `TenderSpecifications`, bid validation chain, evaluation scoring strategy/factory, and domain event observers are pending.
- **Planned Domain & E2E Tests:** The 42 planned service unit tests, 9 planned design-pattern tests, and 20 planned `TenderHaatApiIntegrationTest` scenarios in `docs/TEST_PLAN.md` are still at `0` implemented.
