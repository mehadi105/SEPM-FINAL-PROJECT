# TenderHaat

**Secure E-Tendering & Bid Evaluation Platform**
CSE 3220 — Software Engineering Lab

## Overview

TenderHaat is a role-based e-tendering and bid evaluation platform designed for academic software engineering collaboration. Purchasing organizations (`BUYER`) publish tenders with structured evaluation criteria, suppliers (`SELLER`) submit confidential bids prior to server-enforced deadlines, and the evaluation committee (`ADMIN`) evaluates opened proposals and recommends compliant awards for buyer approval.

## Architecture

```mermaid
flowchart TD
    Browser[Browser and API clients] --> Security[Spring Security and JWT filter]
    Security --> Controllers[Seven REST controllers]
    Controllers --> Services[Auth, tender, bid, evaluation and approval services]
    Services --> Patterns[State, Specification, Validation Chain, Strategy and Factory]
    Services --> Events[Post-commit Observer notifications]
    Services --> Repositories[Spring Data JPA repositories]
    Repositories --> PostgreSQL[(PostgreSQL 16)]
    Flyway[Flyway migrations] --> PostgreSQL
    Prometheus[Prometheus] -->|scrape /actuator/prometheus| Actuator[Spring Boot Actuator]
    Actuator --> Services
    Grafana[Grafana dashboard] --> Prometheus
```

The service layer enforces tender state transitions, sealed bid deadlines, role and organization access, and award transactions. See [the architecture guide](docs/ARCHITECTURE.md) for the design patterns and concurrency rules.

## Entity Relationship Diagram

```mermaid
erDiagram
    ORGANIZATIONS o|--o{ USERS : employs
    USERS ||--o{ USER_ROLES : has
    ROLES ||--o{ USER_ROLES : grants
    ORGANIZATIONS ||--o{ TENDERS : publishes
    USERS ||--o{ TENDERS : creates
    TENDERS ||--o{ BIDS : receives
    ORGANIZATIONS ||--o{ BIDS : submits
    USERS ||--o{ BIDS : submits
    BIDS ||--o{ BID_EVALUATIONS : receives
    USERS ||--o{ BID_EVALUATIONS : evaluates
    TENDERS ||--o{ APPROVAL_DECISIONS : records
    USERS ||--o{ APPROVAL_DECISIONS : decides
    TENDERS ||--o| CONTRACT_AWARDS : results_in
    BIDS ||--o| CONTRACT_AWARDS : wins
    USERS ||--o{ CONTRACT_AWARDS : awards
    USERS o|--o{ REVOKED_TOKENS : revokes
    USERS o|--o{ AUDIT_LOGS : acts_in
```

The 11 PostgreSQL tables are created by [the initial schema migration](src/main/resources/db/migration/V1__init_schema.sql). `USER_ROLES` is the many-to-many join table for users and roles.

## API Endpoints

| Area | Methods and paths | Access |
| --- | --- | --- |
| Authentication | `POST /api/auth/register`, `POST /api/auth/login`, `POST /api/auth/logout`, `GET /api/auth/me` | Public registration/login; JWT for logout/me |
| Tenders | `GET/POST /api/tenders`, `GET /api/tenders/mine`, `GET/PUT/DELETE /api/tenders/{id}`, `POST /api/tenders/{id}/publish`, `POST /api/tenders/{id}/close`, `POST /api/tenders/{id}/cancel` | Public browse; owning BUYER for changes |
| Bids | `POST /api/bids`, `GET /api/bids/mine`, `GET/PUT/DELETE /api/bids/{id}`, `GET /api/bids/tender/{tenderId}` | SELLER submission; owning BUYER/ADMIN after close |
| Evaluations | `POST /api/evaluations`, `GET/PUT/DELETE /api/evaluations/{id}`, `GET /api/evaluations/tender/{tenderId}`, `GET /api/evaluations/tender/{tenderId}/ranking` | ADMIN writes; owning BUYER/ADMIN reads after close |
| Approvals | `POST /api/approvals`, `GET /api/approvals/pending`, `GET /api/approvals/tender/{tenderId}`, `POST /api/approvals/{tenderId}/approve`, `POST /api/approvals/{tenderId}/reject` | ADMIN recommends; owning BUYER decides |
| Awards and audit | `GET /api/awards/tender/{tenderId}`, `GET /api/awards/mine`, `GET /api/audit/tender/{tenderId}` | Authenticated, with organization scoping for audit |
| Operations | `GET /actuator/health`, `GET /actuator/prometheus` | Public health and metrics endpoints |

Request fields, status codes, and authorization edge cases are in [the API contract](docs/API_CONTRACT.md) and [authentication contract](docs/AUTH_API_CONTRACT.md).

## Tech Stack

- **Language & Runtime:** Java 21
- **Framework:** Spring Boot 3.5 (Web, Data JPA, Security, Validation, Actuator)
- **Database & Migrations:** PostgreSQL 16, Flyway
- **Authentication:** Stateless JWT (`java-jwt`) & BCrypt
- **Containerization & CI:** Docker (multi-stage Java 21), Docker Compose, Apache Maven, GitHub Actions

## Prerequisites

- Java 21 (Eclipse Temurin / OpenJDK 21 — ensure `JAVA_HOME` points to JDK 21)
- Apache Maven 3.9+
- PostgreSQL 16 (for local `mvn clean verify` against `tenderhaat_test`)
- Docker Engine & Docker Compose v2+ (for containerized execution)

## Environment Configuration

Copy the environment template and set real local values (never commit `.env`):

```bash
cp .env.example .env
```

Required variables for runtime and Docker Compose:

- `DB_NAME`, `DB_USER`, `DB_PASSWORD`: PostgreSQL database name and credentials.
- `APP_JWT_SECRET`: HMAC-SHA256 signing secret (minimum 32 characters).
- `APP_JWT_EXPIRY_MINUTES`: JWT lifetime in minutes (default `120`).
- `BOOTSTRAP_ADMIN_EMAIL`, `BOOTSTRAP_ADMIN_PASSWORD`: Optional initial `ADMIN` account bootstrap (password must be at least 12 characters when set).
- `GRAFANA_ADMIN_PASSWORD`: Grafana administrator password; set a unique strong value before starting Compose.

## Build & Verify (Maven)

```bash
# Run unit & WebMvc tests only (no PostgreSQL required)
mvn -B -ntp test

# Run full build including Flyway migrations and PostgreSQL-backed integration tests
mvn -B -ntp clean verify
```

Integration tests use the `test` profile (`src/test/resources/application-test.yml`) targeting `TEST_DB_URL` (default `jdbc:postgresql://localhost:5432/tenderhaat_test`).

## Run with Docker & Docker Compose

1. Ensure `.env` exists with valid `DB_USER`, `DB_PASSWORD`, and `APP_JWT_SECRET` (minimum 32 characters).
2. Build and start PostgreSQL 16, the Spring Boot application, Prometheus, and Grafana:

```bash
docker compose up --build -d
```

3. Check container health and application readiness:

```bash
docker compose ps
curl http://localhost:8080/actuator/health
```

- PostgreSQL data is persisted in the named `postgres_data` volume across restarts.
- `app` waits for PostgreSQL `pg_isready` health before starting and exposes `/actuator/health` and `/actuator/prometheus`.
- Prometheus scrapes `app:8080/actuator/prometheus` every 15 seconds and retains metrics for 7 days. Grafana is available at `http://127.0.0.1:3000` with the provisioned **TenderHaat application** dashboard. Both services persist their data in named volumes. Keep `SERVER_PORT=8080` for this static scrape target.
- Stop containers while preserving database state: `docker compose down` (or `docker compose down -v` to also remove the `postgres_data` volume).

To build the production multi-stage image directly:

```bash
docker build -t tenderhaat:local .
```

## CI/CD & Render Deployment

`.github/workflows/ci.yml` runs on pushes (`feature/**`, `develop`, `main`), pull requests, and manual `workflow_dispatch`:

1. **`Java 21 tests and package`**: provisions a `postgres:16-alpine` service container (`tenderhaat_test`) and runs `mvn -B -ntp clean verify`.
2. **`Docker image build`** (`needs: test`): runs only after Maven and PostgreSQL verification passes, validates `docker compose --env-file .env.example config`, and builds the Docker image.
3. **`Deploy to Render`** (`needs: [test, docker]`): runs on `main` only when the repository variable `RENDER_DEPLOY_ENABLED` is `true`. It triggers `RENDER_DEPLOY_HOOK_URL` in the `production` GitHub Actions environment and optionally polls `/actuator/health`. For the current VPS-only deployment, leave this variable unset so the Render job is skipped.

Render infrastructure is declared in `render.yaml` (Docker web service + PostgreSQL 16 database). See [the Render deployment guide](docs/DEPLOYMENT.md) for hook and environment setup. The Render service URL must be submitted separately once its live health endpoint has been verified.

## VPS Deployment and Monitoring

The additional VPS deployment is served at [https://tenderhaat.patronbd.shop](https://tenderhaat.patronbd.shop). On the VPS, `docker-compose.vps.yml` builds the Java 21 application and runs it with PostgreSQL on an internal Docker network; the app binds to `127.0.0.1:8080`, where Nginx proxies HTTPS traffic. Certbot manages the TLS certificate. `setup-vps.sh` creates `.env` with random database, JWT, admin, and Grafana passwords when needed, then starts the stack. The PostgreSQL port and Prometheus are not published to the public network.

```bash
cd /var/tenderhaat
./setup-vps.sh
docker compose -f docker-compose.vps.yml ps
curl -fsS https://tenderhaat.patronbd.shop/actuator/health
```

For a new VPS, point the domain DNS record at the server, install Nginx and Certbot, configure `reverse-proxy/nginx-tenderhaat.conf` with the domain, then run `certbot --nginx -d tenderhaat.patronbd.shop`. See [the VPS guide](VPS_DEPLOY.md) for the full setup, backups, and restore steps.

Grafana listens only on VPS loopback at `GRAFANA_PORT` (`3000` by default; the current VPS uses `3001` because `3000` is occupied). Connect securely to the current VPS with `ssh -L 3001:127.0.0.1:3001 <vps-user>@<vps-host>`, then open `http://127.0.0.1:3001` and log in as `admin` with `GRAFANA_ADMIN_PASSWORD` from the VPS `.env`. The provisioned dashboard shows the Prometheus target, HTTP requests by status, average response time, JVM heap, process CPU, and uptime. Verify the scrape with `docker compose -f docker-compose.vps.yml exec prometheus wget -qO- 'http://127.0.0.1:9090/api/v1/query?query=up%7Bjob%3D%22tenderhaat%22%7D'` and check for value `1`.

## Collaboration Workflow

1. Branch off the latest `develop` using `feature/<module-or-task>`.
2. Keep commits focused and free of secrets or build artifacts (`target/`, `.env`).
3. Open a Pull Request targeting `develop`.
4. Ensure GitHub Actions CI (`Java 21 tests and package`) passes and obtain at least one teammate review approval before merging.
5. Release verified integration milestones from `develop` to `main` via Pull Request.

For the assessed walkthrough, use the [15-minute presentation and demo plan](docs/DEMO_15MIN.md).
