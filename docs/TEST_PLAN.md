# TenderHaat — Testing Plan & Evidence Matrix

## 1. Phase 4 Verified Test Inventory (`develop` + `feature/phase4-integration-release-1707055`)

### 1.1 Merged Backend & UI Prerequisites Verified on `develop`

All required backend and UI pull requests are merged into `develop` (head `5274219`):
- PR #6 (`feature/day1-scope-2207104`): Architecture, scope, and API contracts
- PR #7 (`feature/day2-db-schema-1707055`): PostgreSQL schema, Flyway `V1` + `V2`, JPA entities & repositories
- PR #8 (`feature/day2-auth-ui-2207092`): Authentication UI forms & API wiring
- PR #9 (`feature/phase3-auth-persistence-2207105`): PostgreSQL `AuthAccountGateway`, `RevokedTokenStore`, `AdminBootstrap`
- PR #10 (`feature/phase3-tender-core-2207104`): `TenderStateMachine`, `TenderSpecifications`, `TenderService`, `TenderController`
- PR #11 (`feature/phase3-docker-ci-1707055`): Multi-stage `Dockerfile`, `docker-compose.yml`, GitHub Actions CI
- PR #12 (`feature/phase3-buyer-ui-2207092`): Buyer tender dashboard & public browsing UI
- PR #13 (`feature/phase4-sealed-bidding-2207104`): `BidValidationChain`, `BidService`, `BidController`
- PR #14 (`feature/phase4-evaluation-awards-2207105`): Scoring strategies/factory, `EvaluationService`, `ApprovalService`, `EvaluationController`, `ApprovalController`, `AwardController`, `AuditController`, observer notifications

### 1.2 Maven Surefire Unit & WebMvc Slice Tests (68 Total)

| Category | Test Class | Count | Scope |
| --- | --- | ---: | --- |
| **Service-Layer Unit** | `AuthServiceContractTest` | 6 | Registration/role rules, gateway delegation, `503` handling, bearer logout |
| **Service-Layer Unit** | `TenderServiceTest` | 6 | Draft creation, visibility, ownership, publish/close/cancel rules |
| **Service-Layer Unit** | `BidServiceTest` | 5 | Sealed bid submission, duplicate/withdrawal handling, confidentiality, opening |
| **Service-Layer Unit** | `EvaluationServiceTest` | 4 | Pre-closure guard, duplicate/withdrawn rejection, CRUD + audit, deterministic ranking |
| **Service-Layer Unit** | `ApprovalServiceTest` | 3 | Justification rules, buyer ownership + award/event emission, return/re-evaluation |
| *Subtotal (Service-Layer)* | *5 service test classes* | **24** | *Exceeds teacher minimum of 20 service-layer unit tests* |
| **Pattern / Security / Config** | `AdminBootstrapTest` | 3 | Env-var skip, fail-fast weak/incomplete config, BCrypt `ADMIN` creation |
| **Pattern / Security / Config** | `BidValidationChainTest` | 6 | Chain of Responsibility short-circuiting across eligibility, state, deadline, budget |
| **Pattern / Security / Config** | `JwtServiceTest` | 6 | HMAC-SHA256 issuance/verification, clock expiration, `RevokedTokenStore` |
| **Pattern / Security / Config** | `PasswordEncoderTest` | 2 | BCrypt cost 12 and salt uniqueness |
| **Pattern / Security / Config** | `ScoringStrategyAndFactoryTest` | 4 | Factory resolution, weight normalization, `WEIGHTED_SCORE`, `QCBS`, `LOWEST_PRICE` |
| **Pattern / Security / Config** | `TenderSpecificationsTest` | 4 | Public visibility exclusions, wildcard escaping, combined browse filters |
| **Pattern / Security / Config** | `TenderStateMachineTest` | 6 | Legal state transitions, deadline/budget checks, terminal state guards |
| **WebMvc Security Slices** | `SecurityConfigAndAuthControllerTest` | 7 | JSON `401`, CSP headers, `/api/auth/me`, RBAC, `/api/auth/logout` |
| **WebMvc Security Slices** | `TenderControllerSecurityTest` | 3 | Public browse vs `BUYER`-only route gates and `400` validation |
| **WebMvc Security Slices** | `BidControllerSecurityTest` | 2 | `SELLER`/`BUYER`/`ADMIN` bid route gates and `400` validation |
| **WebMvc Security Slices** | `EvaluationAndApprovalControllerSecurityTest` | 1 | `ADMIN`/`BUYER`/`SELLER` route gates across evaluation, approval, audit routes |
| **Total Surefire** | **16 unit/slice test classes** | **68** | **0 failures, 0 errors, 0 skipped** |

> Note: Counting `com.tenderhaat.service.*` alone yields 18 tests (`TenderServiceTest`: 6, `BidServiceTest`: 5, `EvaluationServiceTest`: 4, `ApprovalServiceTest`: 3); including `AuthServiceContractTest` (6) gives **24** service-layer unit tests (and 30 if `JwtServiceTest` is included).

### 1.3 Maven Failsafe PostgreSQL + Flyway Integration Tests (29 Total)

Controller integration tests (`MockMvc` + Spring Security + PostgreSQL) are counted separately from repository integration tests (`@DataJpaTest`):

| Category | Test Class | Count | Scope |
| --- | --- | ---: | --- |
| **Controller / API Integration** | `AuthIntegrationIT` | 6 | Buyer/seller registration, login + `/api/auth/me`, conflicts, disabled accounts, persistent token revocation, bootstrapped `ADMIN` |
| **Controller / API Integration** | `EvaluationApprovalAwardIT` | 3 | Full post-closure eval/recommend/approve/award/notification flow, buyer return/re-eval loop, concurrent approval locking |
| **Controller / API Integration** | `IntegrationFixturesIT` | 2 | `/actuator/health` (`UP`) and fixture provisioning/visibility |
| **Controller / API Integration** | `TenderHaatApiIntegrationIT` | 12 | Registration/login/logout, unauthorized tender creation, role restrictions, buyer ownership, tender deadlines, bid budget/role checks, duplicate bids + resubmission, bid deadlines, sealed bid confidentiality, evaluation access, approval ownership, contract award + audit logs, return-for-re-evaluation |
| *Subtotal (Controller IT)* | *4 controller IT classes* | **23** | *Exceeds minimum 10 controller-level integration tests (`TenderHaatApiIntegrationIT` alone provides 12)* |
| **Repository / Flyway IT** | `DatabaseMigrationAndRepositoryIT` | 6 | `@DataJpaTest`: Flyway `V1`+`V2`, Hibernate `ddl-auto=validate`, unique constraints, sealed-bid query scoping, award/audit persistence |
| **Total Failsafe** | **5 integration test classes** | **29** | **0 failures, 0 errors, 0 skipped** |

**Combined `mvn -B -ntp clean verify` total:** **97 tests** (68 Surefire + 29 Failsafe), **0 failures, 0 errors, 0 skipped**.

---

## 2. Database & Environment Configuration for Testing

| Purpose | Configuration File | Default URL | Default Database |
| --- | --- | --- | --- |
| Primary / Local Runtime | `src/main/resources/application.yml` | `${DB_URL:jdbc:postgresql://${DB_HOST:localhost}:${DB_PORT:5432}/${DB_NAME:tenderhaat}}` | `${DB_NAME:tenderhaat}` |
| Automated Tests (`test` profile) | `src/test/resources/application-test.yml` | `${TEST_DB_URL:jdbc:postgresql://localhost:5432/tenderhaat_test}` | `tenderhaat_test` |

- Credentials (`DB_USER`/`DB_USERNAME`, `DB_PASSWORD`, `TEST_DB_USERNAME`, `TEST_DB_PASSWORD`), `APP_JWT_SECRET`, and `BOOTSTRAP_ADMIN_EMAIL`/`BOOTSTRAP_ADMIN_PASSWORD` are supplied strictly via environment variables (never committed; `.env.example` provides placeholders).

```bash
# Run unit & WebMvc tests only
mvn -B -ntp test

# Run full build including Flyway + PostgreSQL integration tests (requires tenderhaat_test on localhost:5432)
mvn -B -ntp clean verify

# Validate Docker Compose config, build image, and start stack
docker compose --env-file .env.example config
docker build -t tenderhaat:local .
docker compose up --build -d
```

---

## 3. Failing-then-Fixed Verification Evidence (Red -> Green)

1. **Intentional Failure Introduced (`cd7b6e1`):** Temporarily altered `ScoringStrategyAndFactoryTest.lowestPriceStrategyScoresLowestCompliantPriceAtHundredAndExcludesNonCompliant` expected score from `80.00` to `81.00`.
   - **Local Maven Surefire Failure (`mvn -B -ntp test`):**
     - `ScoringStrategyAndFactoryTest.lowestPriceStrategyScoresLowestCompliantPriceAtHundredAndExcludesNonCompliant:99 expected: <81.00> but was: <80.00>`
     - `Tests run: 68, Failures: 1, Errors: 0, Skipped: 0` -> `BUILD FAILURE`
   - **GitHub Actions CI Failure (Run #49):** `https://github.com/mehadi105/SEPM-FINAL-PROJECT/actions/runs/47540555408`
     - `Java 21 tests and package`: `failure` (`https://github.com/mehadi105/SEPM-FINAL-PROJECT/actions/runs/47540555408/job/145737625709`)
     - `Docker image build`: `skipped` (blocked by `needs: test`)
2. **Fix Applied (`fbc4c6f`):** Restored expected value `80.00` in `ScoringStrategyAndFactoryTest`.
   - **Local Maven Full Verification (`mvn -B -ntp clean verify`):** `BUILD SUCCESS` — 68 Surefire + 29 Failsafe = **97 tests passed**, 0 failures, 0 errors, 0 skipped (`01:04 min`).
   - **GitHub Actions CI Pass (Run #50):** `https://github.com/mehadi105/SEPM-FINAL-PROJECT/actions/runs/47541151823`
     - `Java 21 tests and package`: `success` (`https://github.com/mehadi105/SEPM-FINAL-PROJECT/actions/runs/47541151823/job/145739484880`)
     - `Docker image build`: `success` (`https://github.com/mehadi105/SEPM-FINAL-PROJECT/actions/runs/47541151823/job/145740053631`)
     - `Deploy to Render`: `skipped` (not triggered on feature/PR runs; manually triggered via `workflow_dispatch` on `main` rather than automatic on every `push` to `main`)

---

## 4. Docker & Deployment Readiness Evidence Matrix

```text
Branch:                        feature/phase4-integration-release-1707055 (targeting develop)
Local Maven Verification:      mvn -B -ntp clean verify (Temurin JDK 21.0.13.1, PostgreSQL 16.16 localhost:5432/tenderhaat_test)
Surefire Unit/WebMvc Tests:    68 passed (Service-layer: 24; Pattern/Security/Config: 31; WebMvc slices: 13)
Failsafe Integration Tests:    29 passed (Controller/API IT: 23 [TenderHaatApiIntegrationIT: 12, AuthIntegrationIT: 6, EvaluationApprovalAwardIT: 3, IntegrationFixturesIT: 2]; Repository/Flyway IT: 6)
Build Status:                  BUILD SUCCESS (97 total tests, 0 failures, 0 errors, 0 skipped; 01:04 min)
Docker Compose Config:         docker compose --env-file .env.example config -> exited 0
Docker Image Build:            docker build -t tenderhaat:local . -> exited 0 (Docker Engine 29.10.1, multi-stage Java 21, non-root tenderhaat user)
Docker Compose Runtime Check:  tenderhaat-postgres (postgres:16-alpine, healthy) + tenderhaat-app (healthy)
Actuator & API Probe:          GET /actuator/health -> {"status":"UP","groups":["liveness","readiness"]}; GET /api/tenders -> HTTP 200
Flyway & Seed Check:           flyway_schema_history -> 1 (init schema, success=t), 2 (seed roles, success=t); roles -> ADMIN, BUYER, SELLER; cleaned up via docker compose down -v
CI Red Run (Run #49):          https://github.com/mehadi105/SEPM-FINAL-PROJECT/actions/runs/47540555408 (failure)
CI Green Run (Run #50):        https://github.com/mehadi105/SEPM-FINAL-PROJECT/actions/runs/47541151823 (success)
Render & Protected Env Status: render.yaml Blueprint + ci.yml protected 'production' environment job ready (docs/DEPLOYMENT.md, manual workflow_dispatch on main); live Render deployment not yet triggered (GitHub Environments count = 0; requires repo admin to configure 'production' environment with RENDER_DEPLOY_HOOK_URL secret and Render dashboard admin bootstrap env vars)
```
