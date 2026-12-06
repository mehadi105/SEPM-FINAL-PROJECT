# TenderHaat

**Secure E-Tendering & Bid Evaluation Platform**
CSE 3220 — Software Engineering Lab

## Overview

TenderHaat is a role-based e-tendering and bid evaluation platform designed for academic software engineering collaboration. Purchasing organizations (`BUYER`) publish tenders with structured evaluation criteria, suppliers (`SELLER`) submit confidential bids prior to server-enforced deadlines, and the evaluation committee (`ADMIN`) evaluates opened proposals and recommends compliant awards for buyer approval.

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
2. Build and start PostgreSQL 16 and the Spring Boot application:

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
- Stop containers while preserving database state: `docker compose down` (or `docker compose down -v` to also remove the `postgres_data` volume).

To build the production multi-stage image directly:

```bash
docker build -t tenderhaat:local .
```

## CI/CD & Render Deployment

`.github/workflows/ci.yml` runs on pushes (`feature/**`, `develop`, `main`), pull requests, and manual `workflow_dispatch`:

1. **`Java 21 tests and package`**: provisions a `postgres:16-alpine` service container (`tenderhaat_test`) and runs `mvn -B -ntp clean verify`.
2. **`Docker image build`** (`needs: test`): runs only after Maven and PostgreSQL verification passes, validates `docker compose --env-file .env.example config`, and builds the Docker image.
3. **`Deploy to Render`** (`needs: [test, docker]`, manual `workflow_dispatch` on `main` only — not triggered automatically on `push` to `main`): triggers `RENDER_DEPLOY_HOOK_URL` inside the protected `production` GitHub Actions environment and optionally polls `/actuator/health`.

Render infrastructure is declared in `render.yaml` (Docker web service + PostgreSQL 16 database). See [docs/DEPLOYMENT.md](docs/DEPLOYMENT.md) for Render secret configuration and protected environment setup.

## Collaboration Workflow

1. Branch off the latest `develop` using `feature/<module-or-task>`.
2. Keep commits focused and free of secrets or build artifacts (`target/`, `.env`).
3. Open a Pull Request targeting `develop`.
4. Ensure GitHub Actions CI (`Java 21 tests and package`) passes and obtain at least one teammate review approval before merging.
5. Release verified integration milestones from `develop` to `main` via Pull Request.
