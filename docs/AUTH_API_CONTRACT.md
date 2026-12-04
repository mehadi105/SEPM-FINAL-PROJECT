# TenderHaat Authentication & Authorization API Contract

## Roles
- `ADMIN`: Procurement evaluation committee (provisioned via `AdminBootstrap` environment variables only; **public self-registration is strictly disabled**).
- `BUYER`: Purchasing organization (creates/publishes tenders, reviews opened bids, approves/rejects awards; requires non-blank `companyName` to provision its `BUYER` organization).
- `SELLER`: Supplier/contractor (submits/updates/withdraws bids before tender deadline; requires non-blank `companyName` to provision its `SUPPLIER` organization).

## Environment Variables
| Variable | Required | Default | Notes |
| --- | --- | --- | --- |
| `APP_JWT_SECRET` | Yes | None (fails fast) | Minimum 32 characters for HMAC-SHA256 signing (`app.jwt.secret`) |
| `APP_JWT_EXPIRY_MINUTES` | No | `120` | Token lifetime in minutes (`app.jwt.expiry-minutes`) |
| `BOOTSTRAP_ADMIN_EMAIL` | Only when bootstrapping admin | Empty (disabled) | Initial `ADMIN` email (`app.bootstrap.admin.email`); must be paired with `BOOTSTRAP_ADMIN_PASSWORD` |
| `BOOTSTRAP_ADMIN_PASSWORD` | Only when bootstrapping admin | Empty (no default password) | Minimum 12 characters (`app.bootstrap.admin.password`); fails fast if invalid or paired improperly |

## Endpoints (`/api/auth`)

### `POST /api/auth/register` (Public)
- **Request (`AuthDtos.RegisterRequest`):**
  ```json
  {
    "fullName": "Jane Buyer",
    "email": "buyer@example.com",
    "password": "strong-password-12plus",
    "role": "BUYER",
    "companyName": "Acme Procurement Authority"
  }
  ```
- **Policy:**
  - `role` must be `BUYER` or `SELLER`. Requesting `ADMIN` returns `403 Forbidden` (`"Administrator self-registration is disabled"`).
  - **Both `BUYER` and `SELLER`** must supply a non-blank `companyName` (`2..160` characters after trimming; returns `400 Bad Request` otherwise).
  - `BUYER` registration provisions a dedicated `Organization` with `OrgType.BUYER`; `SELLER` registration provisions a dedicated `Organization` with `OrgType.SUPPLIER`.
  - Duplicate email (`409 Conflict`) and duplicate organization name (`409 Conflict`) are rejected; users cannot join an existing organization merely by submitting its name.
- **Responses:** `201 Created` (`UserSummary`), `400 Bad Request`, `403 Forbidden`, `409 Conflict`.

### `POST /api/auth/login` (Public)
- **Request (`AuthDtos.LoginRequest`):**
  ```json
  {
    "email": "buyer@example.com",
    "password": "strong-password-12plus"
  }
  ```
- **Policy:**
  - Verifies BCrypt password hash via `JpaAuthAccountGateway`. Invalid email or password returns `401 Unauthorized`.
  - Disabled accounts (`is_active = false`) are rejected with `403 Forbidden` (`"Account is disabled"`).
- **Responses:** `200 OK` (`TokenResponse` with `token`, `tokenType: "Bearer"`, `expiresInMinutes`, `user`), `400 Bad Request`, `401 Unauthorized`, `403 Forbidden`.

### `POST /api/auth/logout` (Authenticated Bearer JWT)
- **Header:** `Authorization: Bearer <jwt>`
- **Policy:** Verifies the JWT and persists its `jti` (and optional `user_id`) in `revoked_tokens` via `JpaRevokedTokenStore`. Subsequent requests with the revoked token return `401 Unauthorized`.
- **Responses:** `204 No Content`, `400 Bad Request`, `401 Unauthorized`.

### `GET /api/auth/me` (Authenticated Bearer JWT)
- **Header:** `Authorization: Bearer <jwt>`
- **Policy:** Verifies the JWT signature, expiry, revocation status, and active account state (`is_active = true`).
- **Responses:** `200 OK` (`PrincipalView` with `email`, `role`, `authorities`, `authenticated`) or `401 Unauthorized`.

## Coordinated Frontend Contract Change (Action for UI Developer `2207092`)
Previously, registration allowed `BUYER` accounts with `companyName: null`, and `index.html` / `app.js` only revealed and required `#register-company-name` when `role === "SELLER"`. Because tender creation requires a persistent `buyer_org_id` (`organizations`) and users must not silently share organizations by name:
1. Show and require `#register-company-name` for **both `BUYER` and `SELLER`** in `index.html` and `app.js` (for example, label `"Organization / Company name"` with hint `"Required for Buyer and Seller accounts."`).
2. Always send `companyName` (trimmed, 2–160 characters) in `POST /api/auth/register` for both `BUYER` and `SELLER`.
3. Surface `409 Conflict` feedback cleanly when either the email or organization name is already registered.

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

## Database Persistence Adapters
1. `JpaAuthAccountGateway` (`com.tenderhaat.auth`): transactional adapter over `UserRepository`, `OrganizationRepository`, `RoleRepository`, and `PasswordEncoder`.
2. `JpaRevokedTokenStore` (`com.tenderhaat.auth`): persistent JWT `jti` revocation adapter over `RevokedTokenRepository` and `UserRepository`.
3. `AdminBootstrap` (`com.tenderhaat.config`): environment-driven startup `ADMIN` provisioning without default passwords.
