# TenderHaat screen navigation

The static Spring Boot interface is served from `/`. The navigation and workspace
views are client-side screens; the backend remains responsible for authorization.

## Screens

| Screen | Behavior | API status |
| --- | --- | --- |
| Overview | Public landing screen with role entry points and public tender browse access. | Authentication and tender APIs are connected when available. |
| Public tenders | Filters and lists public tender summaries, then opens public tender details. The public browse can filter by status, keyword, budget, and open-only state. | Uses `GET /api/tenders` and `GET /api/tenders/{id}`. |
| Sign in | Email/password form. Sends `email` and `password` to the login API, then validates the returned token with `/me`. | Connected to the authentication API. |
| Register | Full name, email, password, Buyer/Seller role, and organization/company name. Buyer and Seller require an organization name. Admin is never offered. | Uses `POST /api/auth/register`; success returns to sign in without auto-login. |
| Buyer workspace | Authenticated role workspace for My tenders, creating drafts, editing drafts, tender details, publish, close, cancel, and delete actions. | Uses the tender endpoints below. Backend authorization and tender state rules remain authoritative. |
| Seller workspace | Seller role navigation after a verified login. Bid and submission screens remain previews. | Bid APIs remain pending. |
| Admin workspace | Admin role navigation after a verified login. Evaluation screens remain previews. | Evaluation and approval APIs remain pending. |

## Authentication API integration

Requests use the DTO fields and response shapes in `AUTH_API_CONTRACT.md` and
`AuthDtos`:

- `POST /api/auth/register` sends `fullName`, `email`, `password`, `role`, and
  `companyName` for both Buyer and Seller organizations. The `201 UserSummary` response is reported as
  account creation only; the user must sign in separately.
- `POST /api/auth/login` sends `email` and `password`. The UI verifies the
  `TokenResponse` shape, then calls `GET /api/auth/me` using its Bearer token.
  Authenticated role navigation is enabled only after the returned
  `PrincipalView` is authenticated and its email and role match the login response.
- `POST /api/auth/logout` sends the in-memory Bearer token. The frontend clears
  its local session even if the request fails and reports when server-side
  revocation could not be confirmed.

Registration validates the backend's full-name (2–120), password (12–128), email,
role, and organization/company-name requirements for both Buyer and Seller. Passwords and tokens are never written
to browser storage. The token exists only in JavaScript memory and is lost on page
reload.

HTTP `400`, `401`, `403`, `409`, and `503` responses, malformed successful
responses, and network failures are presented as explicit form or status messages.
`503` is expected for registration/login while `AuthAccountGateway` has no
database-backed implementation, and for logout while `RevokedTokenStore` is
pending. No successful authentication or end-to-end database flow is claimed
without a real successful API response.

## Tender API integration

The Buyer dashboard and public directory use the DTO fields and routes from
`API_CONTRACT.md` and `TenderDtos`:

- `GET /api/tenders` browses public tenders with optional `status`, `keyword`,
  `minBudget`, `maxBudget`, and `openOnly` query parameters.
- `GET /api/tenders/{id}` opens public tender details, with service-level
  visibility restrictions.
- `GET /api/tenders/mine` lists tenders owned by the authenticated Buyer
  organization. Optional `status` and `keyword` filters are included.
- `POST /api/tenders` creates a draft using `tenderCode`, `title`, `description`,
  `submissionDeadline`, and `estimatedBudget`.
- `PUT /api/tenders/{id}` edits the title, description, deadline, and budget of
  a draft only. The existing tender code is not changed.
- `DELETE /api/tenders/{id}` deletes a draft.
- `POST /api/tenders/{id}/publish`, `/close`, and `/cancel` apply server-enforced
  state transitions. Cancel sends an optional `CancelTenderRequest` with a reason.

The UI displays loading and API error states, validates form fields locally, and
uses status badges for `DRAFT`, `PUBLISHED`, `CLOSED`, `AWARDED`, and `CANCELLED`.
It disables mutation actions that depend on unauthenticated access, but never
claims an action succeeded until the API response succeeds. Premature close,
invalid state, ownership, and deadline violations are rejected by the backend.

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

Authentication and Buyer tender management screens are implemented against the
published API contracts. Live database-backed success depends on the available
backend environment and data. Bid submission, evaluation, approval, and
dashboard APIs remain outside this frontend assignment until their controllers
and DTO contracts are merged.
