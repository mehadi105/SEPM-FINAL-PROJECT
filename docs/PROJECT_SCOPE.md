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
  - Creating draft tenders with category, budget, UTC submission deadline, target delivery days, evaluation method, and criteria weights (`priceWeight`, `technicalWeight`, `experienceWeight`, `deliveryWeight`).
  - Updating or deleting own `DRAFT` tenders, publishing tenders to `PUBLISHED`, closing expired tenders after the actual deadline, and cancelling eligible tenders.
- **Confidential supplier bidding (`SELLER`):**
  - Discovering published tenders and submitting one sealed bid per `(tender_id, seller_id)` before `submissionDeadline`.
  - Viewing, updating, or withdrawing own bids strictly prior to deadline/closing.
  - Server-side blocking of premature bid opening by buyers or committee members until the deadline has passed and the tender is closed.
- **Bid evaluation, recommendation, and award approval (`ADMIN` & `BUYER`):**
  - Committee (`ADMIN`) evaluating closed bids with compliance checks, technical scores, and strategy-based total scoring, then recommending a compliant winner.
  - Purchasing owner (`BUYER`) reviewing pending recommendations and either approving (`AWARDED`) or rejecting back to `EVALUATING` for re-evaluation.
- **Audit trail & notifications:**
  - Recording state-changing procurement actions per tender and issuing notifications (e.g., to winning suppliers on contract award).
- **Engineering & delivery requirements:**
  - PostgreSQL schema managed by Flyway migrations, unit tests, PostgreSQL-backed HTTP integration tests, Docker Compose packaging, GitHub Actions CI (`Java 21 tests and package`), and Render deployment.

---

## 2. Out of Scope & Known Limitations

TenderHaat is an academic software engineering project, **not** an official government e-GP platform or production procurement system. The following are explicitly out of scope:

1. **Statutory / Legal Compliance:** Evaluation weights and scoring formulas are academic examples, not authoritative Bangladesh PPA/PPR e-GP rules. No tender security deposits, bank guarantees, or legally binding digital signatures are supported.
2. **Financial Transactions:** No payment gateway, invoicing, escrow, or contract billing integration.
3. **Cryptographic Bid Sealing:** Sealed-bid confidentiality is enforced at the API, authorization, and state/deadline layers. Bid rows are stored as standard database columns, so DB-level encryption/HSM sealing against a DBA is out of scope.
4. **Supplier KYB / Identity Verification:** `companyName` is self-declared during registration without trade license checks, TIN/VAT verification, or organization invitations.
5. **Tamper-Evident External Audit Logs:** Audit records are stored in application database tables rather than an immutable append-only external log store.
6. **Enterprise Account & Ops Features:** Password reset, MFA, active session management UI, admin key rotation, rate limiting, and high-availability clustering are omitted.
7. **Full Source ZIP Availability Note:** The teammate starter pack (`TenderHaat_Team_Starter_Pack.zip`) supplied assignment guides, `SECURITY_NOTES.md`, `TEST_PLAN.md`, `START_HERE.md`, and `TenderHaat.postman_collection.json`, without bundling `TenderHaat_Complete_Project.zip` on disk. Scope and workflow contracts here are therefore anchored to the merged `develop` codebase and those starter-pack reference artifacts.

---

## 3. Role Responsibilities

| Role | Primary Responsibilities | Restricted / Forbidden Actions |
| --- | --- | --- |
| **Anonymous / Public** | Browse active public tender summaries (`PUBLISHED` / non-draft public listings), view `/actuator/health`, register as `BUYER` or `SELLER`, log in. | Cannot read `DRAFT` or `CANCELLED` tenders; cannot view bids, evaluations, approvals, or audit logs; cannot self-register as `ADMIN`. |
| **`BUYER`** (Purchasing Org) | Create `DRAFT` tenders; edit/delete own drafts; publish own drafts; close own tenders once deadline passes; view bids after closure; approve or reject pending award recommendations on own tenders; view tender audit log. | Cannot edit/publish/close another buyer's tender; cannot submit bids; cannot evaluate bids or create recommendations; cannot inspect sealed bids before tender closing. |
| **`SELLER`** (Supplier) | Browse open tenders; submit one bid per published tender before `submissionDeadline`; view, edit, or withdraw own bid before deadline/closing; read own notifications. | Cannot create/manage tenders; cannot inspect competitor bids; cannot submit duplicate bids on the same tender; cannot edit/withdraw after deadline or closure; cannot evaluate or approve awards. |
| **`ADMIN`** (Evaluation Committee) | Bootstrapped via environment variables; open and evaluate bids after a tender closes; record technical score, compliance flag, and notes; recommend a compliant winning bid for buyer approval. | Cannot self-register via `/api/auth/register`; cannot evaluate bids while a tender is still `PUBLISHED` or before its deadline; cannot unilaterally bypass `BUYER` approval to finalize an award. |

---

## 4. End-to-End Tender-to-Award Workflow

1. **Account Setup & Auth:** `BUYER` and `SELLER` register via `POST /api/auth/register` and authenticate via `POST /api/auth/login` to obtain a bearer JWT. `ADMIN` is provisioned via `BOOTSTRAP_ADMIN_EMAIL` / `BOOTSTRAP_ADMIN_PASSWORD`.
2. **Draft & Publish (`BUYER`):** Buyer creates a `DRAFT` tender (`POST /api/tenders`), sets budget, UTC `submissionDeadline`, `evaluationMethod`, and scoring weights summing to 100%, then publishes (`POST /api/tenders/{id}/publish`) to transition to `PUBLISHED`.
3. **Sealed Bidding (`SELLER`):** Suppliers submit bids (`POST /api/bids`) before the deadline. Each bid is validated for tender state, deadline, ownership/role, budget ceiling, and uniqueness (`(tender_id, seller_id)`). Buyers and admins cannot read submitted bids via `/api/bids/tender/{tenderId}` while the tender remains open.
4. **Tender Closing (`BUYER`):** Once UTC `now >= submissionDeadline`, the owning buyer closes the tender (`POST /api/tenders/{id}/close`), moving it to `CLOSED` and blocking any further bid submissions, edits, or withdrawals.
5. **Evaluation (`ADMIN`):** The committee evaluates closed bids (`POST /api/evaluations`), transitioning the tender to `EVALUATING`. Each evaluation records compliance status and technical score and computes the final score using the tender's configured strategy. Comparisons are available via `GET /api/evaluations/tender/{tenderId}`.
6. **Recommendation (`ADMIN`):** The committee recommends a compliant bid (`POST /api/approvals`), moving the tender to `PENDING_APPROVAL`.
7. **Approval or Rejection (`BUYER`):** The owning buyer inspects `GET /api/approvals/pending` and either approves (`POST /api/approvals/{id}/approve`) — transitioning the tender to `AWARDED`, creating the single unique award record (`GET /api/awards/tender/{tenderId}`), and notifying the winner (`GET /api/notifications`) — or rejects (`POST /api/approvals/{id}/reject`), returning the tender to `EVALUATING`.

---

## 5. Current Implementation Status on `develop`

To keep documentation strictly honest with the repository state:

- **Currently implemented and merged on `develop`:**
  - Spring Boot 3.5.9 + Java 21 project skeleton (`pom.xml`, `TenderHaatApplication.java`, `.github/workflows/ci.yml`).
  - Environment-driven PostgreSQL and Flyway configuration (`application.yml`, `application-test.yml`, `.env.example`) and `TimeConfig` (`Clock.systemUTC()`).
  - Stateless JWT authentication, BCrypt (`12` rounds), CSP headers, route-level role rules (`SecurityConfig`), `SecurityRoles`, `AuthController`, `AuthService`, `JwtService`, `JwtAuthenticationFilter`, `GlobalExceptionHandler`, `ApiException`, and persistence gateway interfaces (`AuthAccountGateway`, `RevokedTokenStore`) with 21 unit/MVC tests.
  - Static responsive UI preview shell (`index.html`, `styles.css`, `app.js`, `favicon.svg`) with auth/API calls visibly disabled.
- **Planned / Not yet merged on `develop`:**
  - JPA entities, repositories, Flyway `V1__init.sql` migration, and concrete `AuthAccountGateway`/`RevokedTokenStore` implementations (Day 2 schema PR).
  - Domain controllers and services for tenders, bids, evaluations, approvals, awards, audit logs, and notifications.
  - `TenderStateMachine`, `TenderSpecifications`, bid validation chain, evaluation scoring strategies/factory, and domain event observers.
