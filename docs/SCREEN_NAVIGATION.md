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
| Buyer workspace | Lists and manages owned tenders; reviews post-close recommendations, compares opened bid summaries, approves or returns/rejects recommendations, and views awarded contracts. | Uses tender, bid-opening, evaluation-ranking, approval, and award endpoints. Backend ownership/state checks remain authoritative. |
| Seller workspace | Browses published open tenders, submits and edits sealed bids, withdraws active bids, views own submission status/details, and views awards for its organization. | Uses public tender browse plus seller-scoped bid and award endpoints. |
| Admin workspace | Lists closed tenders, opens bids only after closure and deadline, compares bids, records technical/financial scores and qualification, ranks eligible bids, and recommends an award. | Uses bid-opening, evaluation, ranking, and recommendation endpoints. |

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

HTTP `400`, `401`, `403`, `409`, and `5xx` responses, malformed successful
responses, and network failures are presented as explicit form or status messages.
The merged backend includes PostgreSQL-backed account registration and token
revocation adapters. The UI only reports success after a valid API response.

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

## Seller bid integration

- `GET /api/tenders?status=PUBLISHED&openOnly=true` lists active opportunities.
  The UI reads the public tender detail before showing a submission form and
  validates that the tender is still published/open, the amount is positive and
  no greater than the estimated budget, and the technical proposal is 10–20,000
  characters.
- `POST /api/bids` submits `tenderId`, `amount`, and `technicalProposal`.
  `GET /api/bids/mine` displays only the authenticated Seller organization's
  own bids. `PUT /api/bids/{id}` edits an active submission, and
  `DELETE /api/bids/{id}` withdraws it. Deadline, ownership, duplicate and
  tender-state constraints are enforced by the API; rejected responses are
  shown without claiming success. Once a submission is finalized as awarded or
  rejected, `GET /api/awards/tender/{tenderId}` displays that tender's result.
- Own bid amount, proposal and status are presented only in the authenticated
  Seller workspace. `GET /api/awards/mine` displays finalized awards scoped by
  the server to the Seller organization.

## Admin evaluation and Buyer approval

- The evaluation queue is assembled from `GET /api/tenders?status=CLOSED`;
  there is no separate dashboard/queue endpoint. Before requesting opened bids,
  the UI verifies the returned tender is `CLOSED` (or `AWARDED`) and its
  submission deadline has passed. It then requests the server-protected
  `GET /api/bids/tender/{tenderId}` and evaluation/ranking endpoints. The API
  remains responsible for authorization and sealed-bid confidentiality.
- Admin scores are sent to `POST /api/evaluations` or `PUT
  /api/evaluations/{id}` with technical and financial scores in the range
  0–100, a qualification decision, and optional remarks. The ranking view uses
  `GET /api/evaluations/tender/{tenderId}/ranking` with the selected scoring
  algorithm and criteria. Recommendations use `POST /api/approvals` and require
  a justification when they differ from the top eligible bid.
- Buyer recommendations load from `GET /api/approvals/pending`. The Buyer
  reviews the recommendation and post-close ranking, then records approval via
  `POST /api/approvals/{tenderId}/approve` or return/rejection via
  `POST /api/approvals/{tenderId}/reject`. Award results use
  `GET /api/awards/mine`. The API controls ownership, transition state, and
  single-award integrity.

## Navigation, accessibility, and authorization

- Header role navigation is shown only after `/me` verifies the signed-in role.
- Overview workspace cards are entry points only; they do not authenticate or authorize.
- Login/register forms, API feedback, and view changes use accessible labels,
  native input validation, keyboard focus, and live status announcements.
- Responsive layouts preserve the existing mobile navigation and adapt the
  authentication card to narrow viewports.
- Frontend navigation visibility is only a user-interface convenience. The server
  must enforce identity, role, ownership, tender state, and deadlines on every
  protected request.

## Scope notes

- There is no dedicated dashboard API; queue screens are assembled from the
  implemented tender, bid, evaluation, approval, and award endpoints.
- Notification delivery and audit history are not shown as separate screens.
  They remain backend concerns and are not simulated by the frontend.
- Sealed-bid confidentiality must be enforced by the backend on every request.
  Client-side status/deadline checks only prevent premature display and do not
  replace API authorization.
