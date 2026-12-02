# TenderHaat — API Contract

## 1. Current Status on `develop`

On the current `develop` branch, **no custom REST API controllers (`@RestController`), request/response DTOs, or `/api/**` endpoints exist yet**.

The Java source tree currently contains only the Spring Boot entry point:
- `src/main/java/com/tenderhaat/TenderHaatApplication.java` (`@SpringBootApplication`, `@EnableScheduling`)

> No custom endpoints, controllers, DTOs, or unmerged feature branch contracts are documented here until their implementations are actually merged into `develop`.

---

## 2. Endpoints & Web Functionality Actually Present on `develop`

Based on `pom.xml` (`spring-boot-starter-web`, `spring-boot-starter-actuator`, `micrometer-registry-prometheus`) and `src/main/resources/application.yml`, the only HTTP endpoints currently configured on `develop` are Spring Boot Actuator management endpoints:

| Method | Path | Source | Configuration Notes |
| --- | --- | --- | --- |
| `GET` | `/actuator/health` | `spring-boot-starter-actuator` | Exposed via `management.endpoints.web.exposure.include: health,prometheus` with `management.endpoint.health.probes.enabled: true` in `src/main/resources/application.yml` |
| `GET` | `/actuator/prometheus` | `spring-boot-starter-actuator` + `micrometer-registry-prometheus` | Exposed via `management.endpoints.web.exposure.include: health,prometheus` in `src/main/resources/application.yml` |

### Runtime & Security Notes for Current `develop`

- **Custom API controllers:** None (`0` custom `@RestController` classes, `0` DTOs).
- **Security configuration:** `spring-boot-starter-security` is included in `pom.xml`, and no custom `SecurityFilterChain` bean exists on `develop` yet; therefore Spring Boot's default security behavior applies until security configuration is added.
- **Database / Flyway readiness:** `spring.datasource` (`localhost:5432/tenderhaat` via environment variables) and Flyway (`classpath:db/migration`) are configured in `src/main/resources/application.yml`, while schema migrations and JPA entities have not been added on `develop` yet. Runtime endpoint execution has not been verified against PostgreSQL.

---

## 3. Contract Maintenance Policy

As custom controllers and DTOs are reviewed and merged into `develop` in future tasks, each route, HTTP method, role requirement, request/response DTO, and error contract will be documented here directly from the merged Java source files.
