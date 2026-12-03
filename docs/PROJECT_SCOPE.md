# TenderHaat — Project Scope

**Course:** CSE 3220 — Software Engineering Lab
**Module Focus:** Procurement Domain, Role Boundaries & Workflow Scope (Roll 2207104)

## 1. Purpose and Academic Scope

TenderHaat is a role-based e-tendering and bid evaluation web application built with Java 21, Spring Boot 3.5, Spring Security, Spring Data JPA, Flyway, and PostgreSQL. Its goal is to demonstrate clean backend authorization, server-enforced tender lifecycle rules, sealed-bid confidentiality before closing, structured bid evaluation, and auditability in a collaborative team project.

### In Scope
- **Role-based accounts (`BUYER`, `SELLER`, `ADMIN`):**
  - Self-registration for `BUYER` and `SELLER` accounts (`SELLER` accounts require a non-blank `companyName`), with BCrypt password hashing (cost 12) and stateless HMAC-SHA256 JWT authentication.
  - Environment-bootstrapped `ADMIN` account for evaluation committee actions (public `ADMIN` self-registration is blocked with `403 Forbidden`).
  - Immediate token revocation on logout via a persistent JWT `jti` denylist (`RevokedTokenStore` backed by `revoked_tokens`).
- **Tender lifecycle management (`BUYER`):**
  - Creating draft tenders (`tenderCode`, `title`, `description`, `buyerOrg`, `createdBy`, `estimatedBudget`, UTC `submissionDeadline`) and configuring evaluation criteria.
  - Updating or deleting own `DRAFT` tenders, publishing tenders to `PUBLISHED`, closing expired tenders after the actual deadline, and cancelling eligible pre-award tenders.
- **Confidential supplier bidding (`SELLER`):**
  - Discovering published tenders and submitting one bid per `(tender_id, supplier_org_id)` before `submissionDeadline`.
  - Viewing, updating, withdrawing, or reactivating own withdrawn bids strictly prior to `submissionDeadline` while the tender remains `PUBLISHED`.
  - Server-side blocking of premature bid opening by buyers or committee members until the deadline has passed and the tender is closed.
- **Bid evaluation, recommendation, and award approval (`ADMIN` & `BUYER`):**
  - Committee (`ADMIN`) evaluating closed bids (`technicalScore`, `financialScore`, `remarks`, qualification status) and recording a recommendation (`ApprovalDecision`) for buyer review.
  - Purchasing owner (`BUYER`) reviewing recommendations and deciding `APPROVED`, `REJECTED`, or `RETURNED` for re-evaluation, finalizing a single `ContractAward` per tender upon approval.
- **Audit trail & notifications:**
  - Recording state-changing procurement actions in `audit_logs` per tender and issuing participant notifications (e.g., to winning suppliers on contract award).
- **Engineering & delivery requirements:**
  - PostgreSQL schema managed by Flyway migrations (`V1__init_schema.sql`, `V2__seed_roles.sql`), unit tests, PostgreSQL-backed integration tests, Docker Compose packaging, GitHub Actions CI (`Java 21 tests and package`), and Render deployment.

---

## 2. Out of Scope & Known Limitations

TenderHaat is an academic software engineering project, **not** an official government e-GP platform or production procurement system. The following are explicitly out of scope:

1. **Statutory / Legal Compliance:** Evaluation weights and scoring formulas are academic examples, not authoritative Bangladesh PPA/PPR e-GP rules. No tender security deposits, bank guarantees, or legally binding digital signatures are supported.
2. **Financial Transactions:** No payment gateway, invoicing, escrow, or contract billing integration.
3. **Cryptographic Bid Sealing:** Sealed-bid confidentiality is enforced at the API, authorization, repository-query, and state/deadline layers. Bid rows (`bids.amount`, `bids.technical_proposal`) are stored as standard database columns, so DB-level encryption/HSM sealing against a DBA is out of scope.
4. **Supplier KYB / Identity Verification:** `companyName` / `organizations` are self-declared during registration without trade license checks, TIN/VAT verification, or organization invitations.
5. **Tamper-Evident External Audit Logs:** Audit records are stored in application database rows (`audit_logs`) rather than an immutable append-only external log store.
6. **Enterprise Account & Ops Features:** Password reset, MFA, active session management UI, admin key rotation, rate limiting, and high-availability clustering are omitted.
7. **Full Source ZIP Availability Note:** The teammate starter pack (`TenderHaat_Team_Starter_Pack.zip`) supplied assignment guides, `SECURITY_NOTES.md`, `TEST_PLAN.md`, `START_HERE.md`, and `TenderHaat.postman_collection.json`, without bundling `TenderHaat_Complete_Project.zip` on disk. Scope and workflow contracts here are therefore anchored to the merged `develop` codebase and those starter-pack reference artifacts.

---

## 3. Role Responsibilities

| Role | Primary Responsibilities | Restricted / Forbidden Actions |
| --- | --- | --- |
| **Anonymous / Public** | Browse active public tender summaries (`PUBLISHED` / eligible non-draft, non-cancelled public listings), view `/actuator/health` and `/actuator/prometheus`, register as `BUYER` or `SELLER`, log in. | Cannot read `DRAFT` or `CANCELLED` tenders; cannot view bids, evaluations, approvals, or audit logs; cannot self-register as `ADMIN`. |
| **`BUYER`** (Purchasing Org) | Create `DRAFT` tenders; edit/delete own drafts; publish own drafts; close own tenders once deadline passes; cancel own pre-award tenders; view bids after closure; approve, reject, or return pending award recommendations on own tenders; view own tender audit log. | Cannot edit/publish/close/cancel another buyer organization's tender; cannot submit bids; cannot evaluate bids or create recommendations; cannot inspect sealed bids before tender closing. |
| **`SELLER`** (Supplier Org) | Browse open tenders; submit one bid per published tender before `submissionDeadline`; view, update, withdraw, or resubmit own bid before deadline/closing; read own notifications. | Cannot create/manage tenders; cannot inspect competitor bids; cannot submit multiple active bids for the same tender/org; cannot edit/withdraw/resubmit after deadline or closure; cannot evaluate or approve awards. |
| **`ADMIN`** (Evaluation Committee) | Bootstrapped via environment variables; open and evaluate bids after a tender closes; record/update evaluation scores, compliance/qualification status, and remarks; recommend a compliant winning bid for buyer approval; view tender audit logs. | Cannot self-register via `/api/auth/register`; cannot evaluate bids while a tender is still `DRAFT` or `PUBLISHED` or before its deadline; cannot unilaterally bypass `BUYER` approval to finalize a `ContractAward`. |

---

## 4. End-to-End Tender-to-Award Workflow & Endpoint Separation

Detailed HTTP contracts for currently merged endpoints live in [API_CONTRACT.md](API_CONTRACT.md) and [AUTH_API_CONTRACT.md](AUTH_API_CONTRACT.md). Below is the boundary between merged endpoints and planned procurement endpoints:

### 4.1 Merged Endpoints on `develop`
- `POST /api/auth/register`, `POST /api/auth/login`, `POST /api/auth/logout`, `GET /api/auth/me` (`AuthController`) — security rules and JWT validation are implemented, while persistence adapters (`AuthAccountGateway`, `RevokedTokenStore`) remain pending and currently return `503 Service Unavailable`.
- `GET /actuator/health`, `GET /actuator/prometheus`, and static UI assets (`/`, `/index.html`, `/app.js`, `/styles.css`, `/favicon.svg`).

### 4.2 Planned Procurement Workflow & Endpoints (Not Yet Merged)
1. **Draft & Publish (`BUYER`):** Buyer creates a `DRAFT` tender (`POST /api/tenders`), sets `estimatedBudget`, UTC `submissionDeadline`, and criteria, then publishes (`POST /api/tenders/{id}/publish`) to transition to `PUBLISHED`.
2. **Sealed Bidding (`SELLER`):** Suppliers submit bids (`POST /api/bids`) before the deadline, and may read (`GET /api/bids/mine`), update (`PUT /api/bids/{id}`), or withdraw (`DELETE /api/bids/{id}`) before `submissionDeadline`. Buyers and admins cannot open bids via `GET /api/bids/tender/{tenderId}` while the tender remains open.
3. **Tender Closing (`BUYER`):** Once UTC `now >= submissionDeadline`, the owning buyer closes the tender (`POST /api/tenders/{id}/close`), transitioning to `CLOSED` and freezing bidding.
4. **Evaluation (`ADMIN`):** The committee evaluates closed bids (`POST /api/evaluations`, `PUT /api/evaluations/{id}`, `GET /api/evaluations/tender/{tenderId}`), updating bid qualification status (`QUALIFIED`/`DISQUALIFIED`) and computing scores.
5. **Recommendation (`ADMIN`):** The committee recommends the top-ranked compliant bid (`POST /api/approvals`).
6. **Approval, Rejection, or Cancellation (`BUYER`):** The owning buyer inspects `GET /api/approvals/pending` and either approves (`POST /api/approvals/{id}/approve`) — transitioning to `AWARDED`, atomically creating `ContractAward` (`GET /api/awards/tender/{tenderId}`), writing `AuditLog` (`GET /api/audit/tender/{tenderId}`), and triggering winner notifications (`GET /api/notifications`) — or rejects/returns (`POST /api/approvals/{id}/reject`) so the committee can re-evaluate. Pre-award cancellation is handled via `POST /api/tenders/{id}/cancel`.

---

## 5. Current Implementation Status on `develop`

Reconciled against [API_CONTRACT.md](API_CONTRACT.md) and [TEST_PLAN.md](TEST_PLAN.md):

- **Implemented and merged on `develop`:**
  - Spring Boot 3.5.9 + Java 21 foundation (`pom.xml`, `TenderHaatApplication.java`, `.github/workflows/ci.yml` running `Java 21 tests and package` with PostgreSQL 16).
  - Environment-driven PostgreSQL and Flyway configuration (`application.yml`, `application-test.yml`, `.env.example`) and `TimeConfig` (`Clock.systemUTC()`).
  - Stateless JWT authentication, BCrypt (`12`), CSP headers, `SecurityConfig`, `SecurityRoles`, `AuthController`, `AuthService`, `JwtService`, `JwtAuthenticationFilter`, `GlobalExceptionHandler`, `ApiException`, and unimplemented gateway interfaces (`AuthAccountGateway`, `RevokedTokenStore`).
  - Flyway schema migrations (`V1__init_schema.sql` with 11 tables, `V2__seed_roles.sql`), JPA entities (`com.tenderhaat.domain.model.*`), and repositories (`com.tenderhaat.domain.repository.*`).
  - Static responsive UI preview shell (`index.html`, `styles.css`, `app.js`, `favicon.svg`).
  - **Verified test suites on `develop` (CI run [#22](https://github.com/mehadi105/SEPM-FINAL-PROJECT/actions/runs/47171804804) on commit `39be7d5`, `BUILD SUCCESS`):**
    - `21` unit/WebMvc tests: `AuthServiceContractTest` (6), `JwtServiceTest` (6), `PasswordEncoderTest` (2), `SecurityConfigAndAuthControllerTest` (7).
    - `6` PostgreSQL + Flyway repository integration tests: `DatabaseMigrationAndRepositoryIT` (6) running against `postgres:16-alpine` (`tenderhaat_test`).
- **Explicitly pending (not yet implemented or integration-tested):**
  - **PostgreSQL-backed authentication:** concrete `AuthAccountGateway` implementation wiring `AuthService` to `UserRepository`, `RoleRepository`, and `OrganizationRepository`.
  - **Persistent JWT revocation:** concrete `RevokedTokenStore` implementation wiring `JwtService` to `RevokedTokenRepository`.
  - **Admin bootstrap:** `AdminBootstrap` startup provisioning using `BOOTSTRAP_ADMIN_EMAIL` / `BOOTSTRAP_ADMIN_PASSWORD`.
  - **Procurement business & pattern layers:** domain controllers and services (`Tender`, `Bid`, `Evaluation`, `Approval`, `Award`, `Audit`, `Notification`, `Dashboard`), `TenderStateMachine`, `TenderSpecifications`, bid validation chain, evaluation scoring strategy/factory, domain event observers, plus the planned 42 domain service unit tests, 9 pattern unit tests, and 20 E2E HTTP integration tests (`TenderHaatApiIntegrationTest`).
