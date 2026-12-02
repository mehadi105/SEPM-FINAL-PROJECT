# TenderHaat — State Transitions, Deadlines & Access Rules

**Module Focus:** Tender Lifecycle, Bid Window Invariants, Role & Ownership Matrix (Roll 2207104)

> **Implementation status:** On the current `develop` branch, route-level role gates are configured in `SecurityConfig.java`, and UTC time is provided by `TimeConfig.java` (`Clock.systemUTC()`). `Tender`, `Bid`, `TenderStateMachine`, and `TenderSpecifications` are **not yet merged** into `develop`; `TenderStateMachine` and `TenderSpecifications` will be implemented in the Day 2 PR (`feature/day2-tender-rules-2207104`) after the Day 2 database schema PR merges.

---

## 1. Tender Lifecycle Overview

The canonical happy-path tender lifecycle is:

```text
DRAFT ──(publish)──> PUBLISHED ──(close after deadline)──> CLOSED
  │                      │                                    │
  │ (cancel)             │ (cancel before award)              ▼
  ▼                      ▼                                EVALUATING <──(reject recommendation)──┐
CANCELLED            CANCELLED                                │                                  │
                                                              │ (recommend compliant bid)        │
                                                              ▼                                  │
                                                      PENDING_APPROVAL ──────────────────────────┘
                                                              │
                                                              │ (approve award)
                                                              ▼
                                                           AWARDED
```

### State Definitions
| State | Meaning | Public Browse Visibility |
| --- | --- | --- |
| `DRAFT` | Initial state when a `BUYER` creates a tender. Editable and deletable only by the owning buyer. | Hidden from public and `SELLER` listings. |
| `PUBLISHED` | Active procurement open for sealed `SELLER` bids until `submissionDeadline`. | Visible to public, `SELLER`, `BUYER`, and `ADMIN`. |
| `CLOSED` | Submission window has passed (`now >= submissionDeadline`) and owning buyer has closed the tender. Bids can now be opened for evaluation. | Visible (closed status); no new bids accepted. |
| `EVALUATING` | `ADMIN` committee has begun evaluating opened bids, or a buyer rejected a prior recommendation for re-evaluation. | Visible (status reflects evaluation in progress). |
| `PENDING_APPROVAL` | `ADMIN` committee has recommended a compliant winning bid; awaiting owning `BUYER` decision. | Visible (awaiting award decision). |
| `AWARDED` | Owning `BUYER` approved the recommendation; single `Award` record finalized and winner notified. **Terminal state.** | Visible (awarded outcome). |
| `CANCELLED` | Tender withdrawn before completion by owning `BUYER` (or authorized cancel path). **Terminal state.** | Hidden from active/public browse opportunities. |

---

## 2. Valid State Transition Matrix

| Current State | Trigger / Action | Next State | Required Role & Ownership | Required Preconditions / Guards |
| --- | --- | --- | --- | --- |
| *(none)* | Create tender (`POST /api/tenders`) | `DRAFT` | `BUYER` | Valid title, description, category, positive budget, future `submissionDeadline`, evaluation weights summing to `100`. |
| `DRAFT` | Publish (`POST /api/tenders/{id}/publish`) | `PUBLISHED` | Owning `BUYER` | Criteria weights sum to `100`; `submissionDeadline` is strictly in the future (UTC `Clock`). |
| `DRAFT` | Cancel | `CANCELLED` | Owning `BUYER` | Tender has not been published or awarded. |
| `PUBLISHED` | Close (`POST /api/tenders/{id}/close`) | `CLOSED` | Owning `BUYER` | Current UTC time `>= submissionDeadline` (`Clock.systemUTC()`). Closing before deadline is rejected. |
| `PUBLISHED` | Cancel | `CANCELLED` | Owning `BUYER` | Tender is not yet `AWARDED`; cancelling blocks new bids and stops award progression. |
| `CLOSED` | Evaluate first bid (`POST /api/evaluations`) | `EVALUATING` | `ADMIN` | Tender is `CLOSED` (or already `EVALUATING`); target bid belongs to the tender and has not already been evaluated by this workflow rule. |
| `EVALUATING` | Evaluate remaining bids (`POST /api/evaluations`) | `EVALUATING` | `ADMIN` | Same as above; multiple bids on the same tender can be scored while in `EVALUATING`. |
| `EVALUATING` | Recommend winner (`POST /api/approvals`) | `PENDING_APPROVAL` | `ADMIN` | Target bid has an evaluation marked `compliant == true`; no active pending approval already exists for the tender. |
| `PENDING_APPROVAL` | Approve award (`POST /api/approvals/{id}/approve`) | `AWARDED` | Owning `BUYER` | Approval record is pending; tender has no existing `Award` record (unique award per tender). |
| `PENDING_APPROVAL` | Reject recommendation (`POST /api/approvals/{id}/reject`) | `EVALUATING` | Owning `BUYER` | Rejection reason provided; allows `ADMIN` to re-evaluate or recommend another compliant bid. |

---

## 3. Illegal Transitions (Must Be Rejected)

`TenderStateMachine` (and service guards) must reject any transition not explicitly permitted above with `409 Conflict` (state conflict) or `400 Bad Request` (precondition violation), and `403 Forbidden` for role/ownership violations:

- **Skipping lifecycle stages:**
  - `DRAFT -> CLOSED`, `DRAFT -> EVALUATING`, `DRAFT -> PENDING_APPROVAL`, `DRAFT -> AWARDED` (cannot skip `PUBLISHED` and closing).
  - `PUBLISHED -> EVALUATING`, `PUBLISHED -> PENDING_APPROVAL`, `PUBLISHED -> AWARDED` (bids cannot be evaluated or awarded while bidding is open).
  - `CLOSED -> PENDING_APPROVAL` or `CLOSED -> AWARDED` (must pass through `EVALUATING` with a compliant evaluated bid).
- **Mutating locked tenders:**
  - Editing (`PUT /api/tenders/{id}`) or deleting (`DELETE /api/tenders/{id}`) a tender once it leaves `DRAFT` (`PUBLISHED`, `CLOSED`, `EVALUATING`, `PENDING_APPROVAL`, `AWARDED`, `CANCELLED`) must return `409 Conflict`.
- **Reopening or reverting terminal states:**
  - Any transition out of `AWARDED` (including re-opening, re-evaluating, cancelling, or issuing a second award) is forbidden (`409 Conflict`).
  - Any transition out of `CANCELLED` (`CANCELLED -> DRAFT`, `CANCELLED -> PUBLISHED`, `CANCELLED -> CLOSED`, etc.) is forbidden (`409 Conflict`).
- **Premature closing:**
  - Calling `POST /api/tenders/{id}/close` while `PUBLISHED` and `Clock.instant().isBefore(submissionDeadline)` must fail (`400 Bad Request` or `409 Conflict`) so a buyer cannot cut off bidding early to peek at sealed bids.
- **Repeat approval decisions:**
  - Approving or rejecting an already decided approval record (`APPROVED` / `REJECTED`) must fail (`409 Conflict`).

---

## 4. Bid Deadlines & Sealed-Bid Confidentiality Rules

1. **UTC Time Authority:** All deadline checks must compare against `Clock.systemUTC()` (injected from `TimeConfig`), never client-supplied timestamps or uninjected `Instant.now()`.
2. **Submission Window (`POST /api/bids`):**
   - Allowed **only** when tender status is `PUBLISHED` **and** `now < submissionDeadline`.
   - Rejected if the tender is `DRAFT`, `CLOSED`, `EVALUATING`, `PENDING_APPROVAL`, `AWARDED`, or `CANCELLED`, or if `now >= submissionDeadline`.
3. **Edit & Withdrawal Window (`PUT /api/bids/{id}`, `DELETE /api/bids/{id}`):**
   - Allowed **only** for the owning `SELLER`, while the tender is still `PUBLISHED` and `now < submissionDeadline`.
   - Once the deadline expires or the tender is closed, supplier bids are frozen.
4. **One Bid per Supplier per Tender:**
   - Enforced at both the service validation layer and database unique constraint `(tender_id, seller_id)`; duplicate attempts return `409 Conflict`.
5. **Budget & Input Invariants:**
   - Bid `amount` must be positive and `<= tender.budget` (exceeding budget returns `400 Bad Request`).
6. **Sealed-Bid Opening Barrier (`GET /api/bids/tender/{tenderId}`):**
   - Before `CLOSED` (i.e., while `DRAFT` or `PUBLISHED`, or before `submissionDeadline`), requests by a `BUYER` or `ADMIN` to inspect tender bids must return `403 Forbidden`.
   - Before closing, only the authenticated `SELLER` who owns a specific bid may read their own bid via `GET /api/bids/mine` (or own bid detail). Competitors' bids are always `403 Forbidden` to other sellers.
   - After `CLOSED` (and deadline passed), the owning `BUYER` and `ADMIN` committee may open and inspect bids for that tender.

---

## 5. Role Restrictions & Ownership Matrix

| Operation / Resource | Anonymous | `BUYER` (Owner) | `BUYER` (Other Org) | `SELLER` (Own Bid) | `SELLER` (Other) | `ADMIN` |
| --- | :---: | :---: | :---: | :---: | :---: | :---: |
| Self-register (`POST /api/auth/register`) | Allowed (`BUYER`/`SELLER` only) | — | — | — | — | Blocked (`403`) |
| Browse active public tenders (`GET /api/tenders`) | Allowed | Allowed | Allowed | Allowed | Allowed | Allowed |
| View `DRAFT` or `CANCELLED` tender detail | Denied (`403`/`404`) | Allowed | Denied (`403`) | Denied (`403`) | Denied (`403`) | Restricted |
| Create / edit / delete `DRAFT` tender | `401` | Allowed | Denied (`403`) | `403` | `403` | `403` |
| Publish or close tender | `401` | Allowed | Denied (`403`) | `403` | `403` | `403` |
| Submit / update / withdraw bid (before deadline) | `401` | `403` | `403` | Allowed | Denied (`403`) | `403` |
| View tender bids **before** closing (`GET /api/bids/tender/{id}`) | `401` | Denied (`403`) | Denied (`403`) | Use `/api/bids/mine` | Denied (`403`) | Denied (`403`) |
| View tender bids **after** closing | `401` | Allowed | Denied (`403`) | Own bid only | Denied (`403`) | Allowed |
| Evaluate bids & recommend winner | `401` | `403` | `403` | `403` | `403` | Allowed (when `CLOSED`/`EVALUATING`) |
| Approve or reject pending recommendation | `401` | Allowed | Denied (`403`) | `403` | `403` | `403` |
| View tender audit log (`GET /api/audit/tender/{id}`) | `401` | Allowed | Denied (`403`) | `403` | `403` | Allowed |

---

## 6. Day 2 Implementation Boundary (Roll 2207104)

Per the team's Day 2 merge order (`DAY2_HANDOFF_AND_REVIEW.md`):
1. **Prerequisite:** Wait for the Day 2 database schema PR (`1707055`) to merge into `develop` (delivering `Tender`, `Bid`, `TenderStatus`, `EvaluationMethod`, repositories, and Flyway migration).
2. **Next PR (`feature/day2-tender-rules-2207104`):** Implement `src/main/java/com/tenderhaat/pattern/TenderStateMachine.java` and `src/main/java/com/tenderhaat/pattern/TenderSpecifications.java` along with unit tests covering legal/illegal transitions and specification filtering, then submit a reviewed PR into `develop`.
