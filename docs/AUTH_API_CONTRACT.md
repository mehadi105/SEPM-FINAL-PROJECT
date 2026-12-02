# TenderHaat Authentication & Authorization API Contract

## Roles
- `ADMIN`: Procurement evaluation committee (provisioned via environment bootstrap only; **public self-registration is strictly disabled**).
- `BUYER`: Purchasing organization (creates/publishes tenders, reviews opened bids, approves/rejects awards).
- `SELLER`: Supplier/contractor (submits/updates/withdraws bids before tender deadline; requires non-blank `companyName`).

## Environment Variables
| Variable | Required | Default | Notes |
| --- | --- | --- | --- |
| `APP_JWT_SECRET` | Yes | None (fails fast) | Minimum 32 characters for HMAC-SHA256 signing (`app.jwt.secret`) |
| `APP_JWT_EXPIRY_MINUTES` | No | `120` | Token lifetime in minutes (`app.jwt.expiry-minutes`) |

## Endpoints (`/api/auth`)

### `POST /api/auth/register` (Public)
- **Request (`AuthDtos.RegisterRequest`):**
  ```json
  {
    "fullName": "Jane Buyer",
    "email": "buyer@example.com",
    "password": "strong-password-12plus",
    "role": "BUYER",
    "companyName": null
  }
  ```
- **Policy:**
  - `role` must be `BUYER` or `SELLER`. Requesting `ADMIN` returns `403 Forbidden`.
  - `SELLER` registration requires non-blank `companyName` (`400 Bad Request` otherwise).
- **Responses:** `201 Created` (`UserSummary`), `400 Bad Request`, `403 Forbidden`, `409 Conflict`, or `503 Service Unavailable` while `AuthAccountGateway` is awaiting the database layer.

### `POST /api/auth/login` (Public)
- **Request (`AuthDtos.LoginRequest`):**
  ```json
  {
    "email": "buyer@example.com",
    "password": "strong-password-12plus"
  }
  ```
- **Responses:** `200 OK` (`TokenResponse` with `token`, `tokenType: "Bearer"`, `expiresInMinutes`, `user`), `400 Bad Request`, `401 Unauthorized`, or `503 Service Unavailable` while `AuthAccountGateway` is awaiting the database layer.

### `POST /api/auth/logout` (Authenticated Bearer JWT)
- **Header:** `Authorization: Bearer <jwt>`
- **Responses:** `204 No Content`, `400 Bad Request`, `401 Unauthorized`, or `503 Service Unavailable` while `RevokedTokenStore` is awaiting the database layer.

### `GET /api/auth/me` (Authenticated Bearer JWT)
- **Header:** `Authorization: Bearer <jwt>`
- **Responses:** `200 OK` (`PrincipalView` with `email`, `role`, `authorities`, `authenticated`) or `401 Unauthorized`.

## Standard Error Response (`GlobalExceptionHandler.Problem`)
All `4xx`/`5xx` security and validation errors return sanitized JSON without stack traces:
```json
{
  "timestamp": "2026-12-02T19:00:00Z",
  "status": 401,
  "error": "Unauthorized",
  "message": "Authentication required",
  "path": "/api/auth/me"
}
```

## Database-Layer Integration Boundaries
1. `AuthAccountGateway` (`com.tenderhaat.auth`): implement using `User`/`AppUser` and `UserRepository`/`AccountRepository` for account registration and credential verification.
2. `RevokedTokenStore` (`com.tenderhaat.auth`): implement using `RevokedToken` and `RevokedTokenRepository` for persistent JWT `jti` revocation.
3. `UserDetailsService` & `AuthenticationManager`: wire once user persistence is delivered (optional in `JwtAuthenticationFilter`).
