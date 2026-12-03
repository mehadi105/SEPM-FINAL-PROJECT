# TenderHaat screen navigation

The static Spring Boot interface is served from `/`. The navigation and workspace
views are client-side screens; the backend remains responsible for authorization.

## Screens

| Screen | Behavior | API status |
| --- | --- | --- |
| Overview | Public landing screen with Buyer, Seller, and Admin workspace previews. | No tender data is fabricated; tender APIs are not integrated. |
| Sign in | Email/password form. Sends `email` and `password` to the login API, then validates the returned token with `/me`. | Connected; login can return `503` until account persistence is implemented. |
| Register | Full name, email, password, and Buyer/Seller role. Seller selection reveals a required company name. Admin is never offered. Successful registration returns to sign in; it does not auto-login. | Connected; registration can return `503` until account persistence is implemented. |
| Buyer workspace | Buyer role navigation after a verified login; otherwise available only as a clearly described layout preview from Overview. | Tender CRUD and buyer-specific API integration remain pending. |
| Seller workspace | Seller role navigation after a verified login; otherwise available only as a clearly described layout preview from Overview. | Tender discovery, bid APIs, and private submission data remain pending. |
| Admin workspace | Admin role navigation after a verified login; otherwise available only as a clearly described layout preview from Overview. | Evaluation and approval APIs remain pending. |

## Authentication API integration

Requests use the DTO fields and response shapes in `AUTH_API_CONTRACT.md` and
`AuthDtos`:

- `POST /api/auth/register` sends `fullName`, `email`, `password`, `role`, and
  `companyName` (`null` for Buyer). The `201 UserSummary` response is reported as
  account creation only; the user must sign in separately.
- `POST /api/auth/login` sends `email` and `password`. The UI verifies the
  `TokenResponse` shape, then calls `GET /api/auth/me` using its Bearer token.
  Authenticated role navigation is enabled only after the returned
  `PrincipalView` is authenticated and its email and role match the login response.
- `POST /api/auth/logout` sends the in-memory Bearer token. The frontend clears
  its local session even if the request fails and reports when server-side
  revocation could not be confirmed.

Registration validates the backend's full-name (2–120), password (12–128), email,
role, and seller company-name requirements. Passwords and tokens are never written
to browser storage. The token exists only in JavaScript memory and is lost on page
reload.

HTTP `400`, `401`, `403`, `409`, and `503` responses, malformed successful
responses, and network failures are presented as explicit form or status messages.
`503` is expected for registration/login while `AuthAccountGateway` has no
database-backed implementation, and for logout while `RevokedTokenStore` is
pending. No successful authentication or end-to-end database flow is claimed
without a real successful API response.

## Navigation, accessibility, and authorization

- Header role navigation is shown only after `/me` verifies the signed-in role.
- Overview workspace cards remain previews and do not authenticate or authorize.
- Login/register forms, API feedback, and view changes use accessible labels,
  native input validation, keyboard focus, and live status announcements.
- Responsive layouts preserve the existing mobile navigation and adapt the
  authentication card to narrow viewports.
- Frontend navigation visibility is only a user-interface convenience. The server
  must enforce identity, role, ownership, tender state, and deadlines on every
  protected request.

## Remaining integration

Authentication screens and calls are implemented against the published API
contract. Database-backed account registration, credential verification, and
token revocation remain blocked on the database layer. Tender listings, creation,
bidding, evaluation, and approvals are also outside this frontend assignment and
must use their confirmed backend contracts when implemented.
