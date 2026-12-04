# TenderHaat — Testing Plan & Evidence Matrix

## 1. Current Repository Test Status

- **Implemented Unit & WebMvc Tests (`src/test/java/com/tenderhaat/unit/`, 43 tests):**
  - `AdminBootstrapTest` (3 tests): skipped when bootstrap env vars are unset, fail-fast on incomplete/weak credentials, and encoded `ADMIN` user creation.
  - `AuthServiceContractTest` (6 tests): registration role validation, `companyName` requirement for `BUYER` and `SELLER`, unsupported role rejection, delegated registration/login, unavailable gateway `503` behavior, and bearer logout validation.
  - `JwtServiceTest` (6 tests): secret/expiry validation, token issuance/verification with `jti` and `uid`, tampered/malformed token rejection, clock-based expiration, `RevokedTokenStore` delegation, and `503` when store is unavailable.
  - `PasswordEncoderTest` (2 tests): BCrypt cost `12` configuration and salt uniqueness/verification.
  - `SecurityConfigAndAuthControllerTest` (7 tests): `@WebMvcTest` verification of JSON `401` responses, CSP headers, `/api/auth/me`, forbidden `ADMIN` self-registration, payload validation `400`, RBAC across `ADMIN`/`BUYER`/`SELLER`, and `/api/auth/logout`.
  - `TenderControllerSecurityTest` (3 tests): `@WebMvcTest` verification of public `/api/tenders`, `BUYER`-only route protection (`/api/tenders/mine`, create/update/delete/publish/close/cancel), and `400` payload validation.
  - `TenderServiceTest` (6 tests): draft creation + audit log, validation/conflict/role checks, buyer own-list & budget bounds, draft/cancelled/public visibility, owning-buyer edit/delete guards, and publish/close/cancel rules.
  - `TenderSpecificationsTest` (4 tests): public visibility filtering (`PUBLISHED`/`CLOSED`/`AWARDED`), `DRAFT`/`CANCELLED` disjunction blocking, wildcard-escaped search text, and combined browse predicates.
  - `TenderStateMachineTest` (6 tests): legal transitions, deadline/budget checks on publish, premature close rejection, pre-award cancellation, non-draft edit blocks, and transition matrix invariants.
- **Implemented PostgreSQL & Flyway Integration Tests (`src/test/java/com/tenderhaat/integration/`, 14 tests):**
  - `AuthIntegrationIT` (6 tests): `@SpringBootTest` + `@AutoConfigureMockMvc` + `@ActiveProfiles("test")` verifying buyer/seller registration with dedicated organizations, login + `/api/auth/me`, duplicate email/org & `ADMIN` self-registration rejection, disabled account blocking, persistent token revocation in `revoked_tokens`, and bootstrapped `ADMIN` sign-in.
  - `DatabaseMigrationAndRepositoryIT` (6 tests): `@DataJpaTest` + `@ActiveProfiles("test")` + `@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)` running against real PostgreSQL (`tenderhaat_test`) and verifying Flyway `V1__init_schema.sql` and `V2__seed_roles.sql`, Hibernate `ddl-auto=validate`, `User`/`Role`/`Organization` persistence, unique email and `(tender_id, supplier_org_id)` constraints, `BidRepository` confidentiality scoping, full tender-to-award persistence, and `RevokedToken` + `AuditLog` persistence.
  - `IntegrationFixturesIT` (2 tests, extending reusable `AbstractControllerIntegrationTest` + `IntegrationTestFixtures`): verifies `/actuator/health` (`UP`) and reusable FK-safe cleanup plus `BUYER`/`SELLER`/`ADMIN`, `Tender`, and `Bid` fixture provisioning against real PostgreSQL for upcoming controller integration tests.
- **Reusable Integration-Test Fixtures (`src/test/java/com/tenderhaat/integration/fixture/`):**
  - `AbstractControllerIntegrationTest`: shared `@SpringBootTest`, `@AutoConfigureMockMvc`, `@ActiveProfiles("test")`, JWT/admin test properties, FK-safe reset lifecycle, and `MockMvc` JSON/Bearer request helpers.
  - `IntegrationTestFixtures`: reusable helpers to register/authenticate `BUYER`, `SELLER`, and bootstrapped `ADMIN` actors and persist `Tender` (`PUBLISHED`, expired `PUBLISHED`, `CLOSED`, `DRAFT`) and `Bid` fixtures.
- **CI Workflow (`.github/workflows/ci.yml`):** Provisions a `postgres:16-alpine` service container (`tenderhaat_test` on port `5432`) and runs `mvn -B -ntp clean verify` on `ubuntu-latest` with Java 21 under the `Java 21 tests and package` check, followed by the `Docker image build` job (`needs: test`) validating `docker compose --env-file .env.example config` and building the multi-stage `Dockerfile`.

> Never report tests, PostgreSQL connections, Flyway migrations, or Docker builds as passing unless they have been genuinely executed and observed.

---

## 2. Planned Test Suites (Remaining Modules)

### 2.1 Service Unit Tests Status

| Test Class | Target Methods | Scope | Current Status |
| --- | ---: | --- | --- |
| `TenderServiceTest` | 6 | Ownership checks, publishing rules, closing, cancellation, visibility, draft edit/delete | Implemented (6 tests passing) |
| `BidServiceTest` | 11 | Role restrictions, validation chain, sealed confidentiality, deadline checks | Planned (not implemented) |
| `EvaluationServiceTest` | 6 | Evaluator role checks, duplicate review prevention, scoring, compliance threshold | Planned (not implemented) |
| `ApprovalServiceTest` | 7 | Award approval workflow, unauthorized approval rejection, repeat decision prevention, re-evaluation | Planned (not implemented) |
| `DashboardServiceTest` | 2 | Role-sensitive summary statistics | Planned (not implemented) |

### 2.2 Design-Pattern Unit Tests

- `TenderStateMachineTest` (6 tests) and `TenderSpecificationsTest` (4 tests) are implemented and passing.
- Remaining planned unit tests cover bid validation chain short-circuiting, weighted scoring calculations, and lowest-price threshold checks. (**Current Status:** Planned — not implemented.)

### 2.3 Planned End-to-End HTTP Integration Tests (`TenderHaatApiIntegrationTest`)

- **Target class:** `TenderHaatApiIntegrationTest` extending `AbstractControllerIntegrationTest` (`@SpringBootTest`, `@AutoConfigureMockMvc`, `test` profile, `tenderhaat_test`, Flyway) using `IntegrationTestFixtures`. (**Current Status:** Planned — awaiting `BidController`, `EvaluationController`, and `ApprovalController`.)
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
- Automated tests target the separate `tenderhaat_test` database (never the primary `tenderhaat` runtime database). `DatabaseMigrationAndRepositoryIT` runs with `@ActiveProfiles("test")` and rolls back each test transaction cleanly; `AuthIntegrationIT` and `IntegrationFixturesIT` clean domain rows between tests while preserving Flyway-seeded `roles` and the bootstrapped admin user.

### 3.2 Execution Flow

```bash
# Run unit tests only (no PostgreSQL required)
mvn -B -ntp test

# Run full build including Flyway + PostgreSQL integration tests (requires tenderhaat_test on localhost:5432)
mvn -B -ntp clean verify

# Validate Docker Compose config and build container image
docker compose --env-file .env.example config
docker build -t tenderhaat:local .
```

The CI workflow `.github/workflows/ci.yml` runs a `postgres:16-alpine` service container (`tenderhaat_test`) and executes `mvn -B -ntp clean verify` under the `Java 21 tests and package` job before running `Docker image build`.

---

## 4. Planned Verification & CI Failure-to-Fix Exercise

- **Verified infrastructure checks:** `/actuator/health` readiness/liveness (`{"status":"UP","groups":["liveness","readiness"]}`), Flyway `V1` + `V2` migrations inside PostgreSQL 16 Docker Compose with named `postgres_data` volume, and non-root multi-stage Java 21 image build.
- **Planned manual verification (pending remaining domain controllers):** verify sealed-bid confidentiality before closing, duplicate-bid and budget-limit rejections, evaluation/approval workflows, and end-to-end token revocation flows.
- **Planned red-to-green CI demonstration:** once remaining pattern unit tests exist, create a temporary branch that intentionally changes a weighted score expectation from `80.00` to `81.00`, observe a real failing CI run, restore `80.00` in a follow-up commit, and capture the passing CI check before reviewed merge.

---

## 5. Evidence Matrix

```text
Branch:                        feature/phase3-docker-ci-1707055 (targeting develop)
Local Maven Verification:      mvn -B -ntp clean verify (Temurin JDK 21.0.13.1, PostgreSQL localhost:5432/tenderhaat_test)
Unit & WebMvc tests (Surefire): 43 passed (AdminBootstrapTest: 3, AuthServiceContractTest: 6, JwtServiceTest: 6, PasswordEncoderTest: 2, SecurityConfigAndAuthControllerTest: 7, TenderControllerSecurityTest: 3, TenderServiceTest: 6, TenderSpecificationsTest: 4, TenderStateMachineTest: 6)
Integration tests (Failsafe):  14 passed (AuthIntegrationIT: 6, DatabaseMigrationAndRepositoryIT: 6, IntegrationFixturesIT: 2; Flyway V1+V2, Hibernate ddl-auto=validate)
Build status (`mvn clean verify`): BUILD SUCCESS (57 total tests: 43 unit + 14 IT, 0 failures, 0 errors, 0 skipped; 36.313 s)
Docker image build:            docker build -t tenderhaat:local . -> exited 0 (maven:3.9-eclipse-temurin-21 -> eclipse-temurin:21-jre-alpine, non-root user)
Docker Compose config:         docker compose --env-file .env.example config -> exited 0
Docker Compose runtime test:   postgres:16-alpine (healthy via pg_isready) + app (healthy via /actuator/health -> {"status":"UP","groups":["liveness","readiness"]}); Flyway V1 & V2 applied (success=t); cleaned up with docker compose down -v
GitHub Actions run URL:        [pending push / PR CI run]
Render release ID:             [not deployed]
```
