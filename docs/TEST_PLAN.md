# TenderHaat — Initial Testing Plan & Evidence Matrix

## 1. Current Repository Test Status (`develop`, Day 1)

- **Implemented tests on `develop`:** None. No `src/test/java/` test files exist on `develop` yet.
- **Database, Flyway, and Docker execution status:** **Not executed.** PostgreSQL, Flyway migrations, and Docker Compose are not configured or executed on `develop` yet.
- **Current CI workflow (`.github/workflows/ci.yml`):** Runs `mvn -B -ntp clean verify` on `ubuntu-latest` with Java 21 (`Java 21 tests and package`) as a Day 1 skeleton build only.

> Never report tests, PostgreSQL connections, Flyway migrations, or Docker builds as passing unless they have been genuinely executed and observed.

---

## 2. Planned Test Suites (Not Yet Implemented on `develop`)

The following test suites are **planned** targets based on the TenderHaat starter-pack `reference_docs/TEST_PLAN.md`. None of these test classes exist on `develop` yet.

### 2.1 Planned Service Unit Tests (42 target methods)

| Planned Test Class | Target Methods | Planned Scope | Current Status |
| --- | ---: | --- | --- |
| `TenderServiceTest` | 10 | Ownership checks, publishing rules, weight validation, closing, draft edit/delete | Planned (not implemented) |
| `BidServiceTest` | 11 | Role restrictions, validation chain, sealed confidentiality, deadline checks | Planned (not implemented) |
| `EvaluationServiceTest` | 6 | Evaluator role checks, duplicate review prevention, scoring, compliance threshold | Planned (not implemented) |
| `ApprovalServiceTest` | 7 | Award approval workflow, unauthorized approval rejection, repeat decision prevention, re-evaluation | Planned (not implemented) |
| `AuthServiceTest` | 6 | Account registration, role restrictions, duplicate email checks, password encoding, token issuance/revocation | Planned (not implemented) |
| `DashboardServiceTest` | 2 | Role-sensitive summary statistics | Planned (not implemented) |

### 2.2 Planned Design-Pattern Unit Tests (9 target methods)

- Planned unit tests covering legal/illegal tender state transitions, weighted scoring calculations, lowest-price threshold checks, eligibility rules, and validation chain short-circuiting. (**Current Status:** Planned — not implemented.)

### 2.3 Planned HTTP Integration Tests (20 target methods)

- **Target class:** `TenderHaatApiIntegrationTest` using `@SpringBootTest`, `@AutoConfigureMockMvc`, the `test` profile (`src/test/resources/application-test.yml`), PostgreSQL on port `5433`, Spring Security, and Flyway. (**Current Status:** Planned — not implemented or executed.)
- **Planned scenarios:**
  1. Public active tender listing succeeds.
  2. Anonymous tender creation is rejected.
  3. Non-buyer role is forbidden from creating tenders.
  4. Buyer can create a draft tender.
  5. Public user cannot read a draft tender.
  6. Supplier can submit a sealed bid.
  7. Duplicate supplier bid on the same tender is rejected.
  8. Buyer cannot open bids before the submission deadline.
  9. Another supplier cannot read a competitor's bid.
  10. Another supplier cannot edit a competitor's bid.
  11. Supplier can update own bid before closing.
  12. Supplier can withdraw own bid before closing.
  13. Bid evaluation is blocked until deadline and tender closure.
  14. Administrator can evaluate a closed bid.
  15. Administrator self-registration is blocked.
  16. Invalid tender criteria weight sum is rejected.
  17. Valid login succeeds and issues an access token.
  18. Unrelated buyer cannot approve an award.
  19. Expired bidding window rejects new bids.
  20. Buyer can open bids after tender closure.

---

## 3. Database & Environment Configuration for Testing

### 3.1 Port Isolation

| Purpose | Configuration File | Default Host & Port | Default Database |
| --- | --- | --- | --- |
| Primary / Local Runtime | `src/main/resources/application.yml` | `${DB_HOST:localhost}:${DB_PORT:5432}` | `${DB_NAME:tenderhaat}` |
| Automated Tests (`test` profile) | `src/test/resources/application-test.yml` | `${TEST_DB_HOST:localhost}:${TEST_DB_PORT:5433}` | `${TEST_DB_NAME:tenderhaat_test}` |

- Database credentials (`DB_USER`, `DB_PASSWORD`), JWT settings (`APP_JWT_SECRET`, `APP_JWT_EXPIRY_MINUTES`), and bootstrap admin settings (`BOOTSTRAP_ADMIN_EMAIL`, `BOOTSTRAP_ADMIN_PASSWORD`) must come from environment variables only (`.env.example` provides placeholders; never commit `.env`).
- Automated tests must use the separate port `5433` test database and never target the primary `5432` database.

### 3.2 Planned Execution Flow (Once Tests, Schema, and PostgreSQL Are Available)

```bash
cp .env.example .env
# Edit .env with local/test values (never commit .env)
set -a; source .env; set +a
mvn -B -ntp clean verify
```

In future CI updates, a dedicated PostgreSQL service container will be configured alongside `mvn -B -ntp clean verify` while preserving the existing CI check name `Java 21 tests and package`.

---

## 4. Planned Verification & CI Failure-to-Fix Exercise

- **Planned manual verification (pending implementation):** verify role boundaries, sealed-bid confidentiality before closing, duplicate-bid and budget-limit rejections, draft/published state constraints, token revocation behavior, and `/actuator/health` readiness.
- **Planned red-to-green CI demonstration (per `reference_docs/GIT_WORKFLOW.md`):** once pattern unit tests exist, create a temporary branch that intentionally changes a weighted score expectation from `80.00` to `81.00`, observe a real failing CI run, restore `80.00` in a follow-up commit, and capture the passing CI check before reviewed merge.

---

## 5. Evidence Matrix (Pending Execution)

```text
GitHub Actions run URL:  [pending genuine run]
Run timestamp (UTC):     [pending genuine run]
Service unit tests:      [0 implemented on develop]
Pattern tests:           [0 implemented on develop]
Integration tests:       [0 implemented on develop / PostgreSQL not connected]
Flyway migration check:  [not executed]
Build status:            [pending]
Docker build status:     [not configured on develop]
Render release ID:       [not deployed]
```
