# TenderHaat

**Secure E-Tendering & Bid Evaluation Platform**
CSE 3220 — Software Engineering Lab

## Overview

TenderHaat is a role-based e-tendering and bid evaluation platform designed for academic software engineering collaboration. Purchasing organizations (`BUYER`) publish tenders with structured evaluation criteria, suppliers (`SELLER`) submit confidential bids prior to server-enforced deadlines, and the evaluation committee (`ADMIN`) evaluates opened proposals and recommends compliant awards for buyer approval.

## Tech Stack

- **Language & Runtime:** Java 21
- **Framework:** Spring Boot 3.5 (Web, Data JPA, Security, Validation, Actuator)
- **Database & Migrations:** PostgreSQL, Flyway
- **Authentication:** Stateless JWT (`java-jwt`) & BCrypt
- **Build & CI:** Apache Maven, GitHub Actions

## Prerequisites

- Java 21 (Temurin / OpenJDK 21)
- Apache Maven 3.9+

## Build & Verify

```bash
mvn -B -ntp clean verify
```

## Collaboration Workflow

1. Branch off the latest `develop` using `feature/<module-or-task>`.
2. Keep commits focused and free of secrets or build artifacts (`target/`, `.env`).
3. Open a Pull Request targeting `develop`.
4. Ensure GitHub Actions CI (`Java 21 tests and package`) passes and obtain at least one teammate review approval before merging.
5. Release verified integration milestones from `develop` to `main` via Pull Request.
