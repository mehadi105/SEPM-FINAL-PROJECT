# TenderHaat — Testing Plan & Evidence Matrix

## 1. Current Repository Test Status

- **Implemented Unit & WebMvc Tests (`src/test/java/com/tenderhaat/unit/`):**
  - `AuthServiceContractTest` (6 tests): registration role validation, seller `companyName` requirement, unsupported role rejection, delegated registration/login, unavailable gateway `503` behavior, and bearer logout validation.
  - `JwtServiceTest` (6 tests): secret/expiry validation, token issuance/verification with `jti` and `uid`, tampered/malformed token rejection, clock-based expiration, `RevokedTokenStore` delegation, and `503` when store is unavailable.
  - `PasswordEncoderTest` (2 tests): BCrypt cost `12` configuration and salt uniqueness/verification.
  - `SecurityConfigAndAuthControllerTest` (7 tests): `@WebMvcTest` verification of JSON `401` responses, CSP headers, `/api/auth/me`, forbidden `ADMIN` self-registration, payload validation `400`, RBAC across `ADMIN`/`BUYER`/`SELLER`, and `/api/auth/logout`.
- **Implemented PostgreSQL & Flyway Integration Tests (`src/test/java/com/tenderhaat/integration/`):**
  - `DatabaseMigrationAndRepositoryIT` (6 tests): `@DataJpaTest` + `@ActiveProfiles("test")` + `@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)` running against real PostgreSQL (`tenderhaat_test` on `localhost:5432`) and verifying Flyway `V1__init_schema.sql` and `V2__seed_roles.sql`, Hibernate `ddl-auto=validate`, `User`/`Role`/`Organization` many-to-many persistence, duplicate email `DataIntegrityViolationException`, duplicate `(tender_id, supplier_org_id)` bid rejection and `BidRepository` confidentiality scoping, full `Tender -> Bid -> BidEvaluation -> ApprovalDecision -> ContractAward` lifecycle persistence, and `RevokedToken` + `AuditLog` persistence.
- **CI Workflow (`.github/workflows/ci.yml`):** Provisions a `postgres:16-alpine` service container (`tenderhaat_test` on port `5432`) and runs `mvn -B -ntp clean verify` on `ubuntu-latest` with Java 21 (`Java 21 tests and package`), executing both Surefire (`*Test`) and Failsafe (`*IT`) suites.

> Never report tests, PostgreSQL connections, Flyway migrations, or Docker builds as passing unless they have been genuinely executed and observed.

---

## 2. Planned Test Suites (Remaining Modules)

### 2.1 Planned Service Unit Tests (Pending Domain Services)

| Planned Test Class | Target Methods | Planned Scope | Current Status |
| --- | ---: | --- | --- |
| `TenderServiceTest` | 10 | Ownership checks, publishing rules, weight validation, closing, draft edit/delete | Planned (not implemented) |
| `BidServiceTest` | 11 | Role restrictions, validation chain, sealed confidentiality, deadline checks | Planned (not implemented) |
| `EvaluationServiceTest` | 6 | Evaluator role checks, duplicate review prevention, scoring, compliance threshold | Planned (not implemented) |
| `ApprovalServiceTest` | 7 | Award approval workflow, unauthorized approval rejection, repeat decision prevention, re-evaluation | Planned (not implemented) |
| `DashboardServiceTest` | 2 | Role-sensitive summary statistics | Planned (not implemented) |

### 2.2 Planned Design-Pattern Unit Tests (9 target methods)

- Planned unit tests covering legal/illegal tender state transitions, weighted scoring calculations, lowest-price threshold checks, eligibility rules, and validation chain short-circuiting. (**Current Status:** Planned — not implemented.)

### 2.3 Planned End-to-End HTTP Integration Tests (`TenderHaatApiIntegrationTest`)

- **Target class:** `TenderHaatApiIntegrationTest` using `@SpringBootTest`, `@AutoConfigureMockMvc`, the `test` profile (`src/test/resources/application-test.yml`, `tenderhaat_test`), Spring Security, and Flyway. (**Current Status:** Planned — awaiting domain controllers and auth persistence adapters.)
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

### 3.1 Database Isolation

| Purpose | Configuration File | Default URL | Default Database |
| --- | --- | --- | --- |
| Primary / Local Runtime | `src/main/resources/application.yml` | `${DB_URL:jdbc:postgresql://${DB_HOST:localhost}:${DB_PORT:5432}/${DB_NAME:tenderhaat}}` | `${DB_NAME:tenderhaat}` |
| Automated Tests (`test` profile) | `src/test/resources/application-test.yml` | `${TEST_DB_URL:jdbc:postgresql://localhost:5432/tenderhaat_test}` | `tenderhaat_test` |

- Database credentials (`DB_USERNAME`/`DB_USER`, `DB_PASSWORD`, `TEST_DB_USERNAME`, `TEST_DB_PASSWORD`), JWT settings (`APP_JWT_SECRET`, `APP_JWT_EXPIRY_MINUTES`), and bootstrap admin settings (`BOOTSTRAP_ADMIN_EMAIL`, `BOOTSTRAP_ADMIN_PASSWORD`) must come from environment variables in production/shared environments (`.env.example` provides placeholders; never commit `.env`).
- Automated tests target the separate `tenderhaat_test` database (never the primary `tenderhaat` runtime database). `DatabaseMigrationAndRepositoryIT` runs with `@ActiveProfiles("test")` and rolls back each test transaction cleanly.

### 3.2 Execution Flow

```bash
# Run unit tests only (no PostgreSQL required)
mvn -B -ntp test

# Run full build including Flyway + PostgreSQL repository integration tests (requires tenderhaat_test on localhost:5432)
mvn -B -ntp clean verify
```

The CI workflow `.github/workflows/ci.yml` runs a `postgres:16-alpine` service container (`tenderhaat_test`) and executes `mvn -B -ntp clean verify` under the `Java 21 tests and package` job.

---

## 4. Planned Verification & CI Failure-to-Fix Exercise

- **Planned manual verification (pending domain controllers):** verify role boundaries, sealed-bid confidentiality before closing, duplicate-bid and budget-limit rejections, draft/published state constraints, token revocation behavior, and `/actuator/health` readiness.
- **Planned red-to-green CI demonstration:** once pattern unit tests exist, create a temporary branch that intentionally changes a weighted score expectation from `80.00` to `81.00`, observe a real failing CI run, restore `80.00` in a follow-up commit, and capture the passing CI check before reviewed merge.

---

## 5. Evidence Matrix

```text
GitHub Actions run URL:  [pending push / CI run]
Run timestamp (UTC):     [pending push / CI run]
Auth & Security unit tests: 21 passed (AuthServiceContractTest: 6, JwtServiceTest: 6, PasswordEncoderTest: 2, SecurityConfigAndAuthControllerTest: 7)
Repository & Flyway IT:  6 passed in DatabaseMigrationAndRepositoryIT (PostgreSQL 16.16, tenderhaat_test, Flyway V1+V2, Hibernate ddl-auto=validate)
Domain Service unit tests: [0 implemented — pending domain services]
Pattern tests:           [0 implemented]
E2E API integration tests: [0 implemented — pending domain controllers]
Build status (`mvn -B -ntp clean verify`): BUILD SUCCESS (27 total tests: 21 unit + 6 IT, 0 failures, 0 errors, 0 skipped)
Render release ID:       [not deployed]
```
