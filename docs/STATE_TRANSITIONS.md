# TenderHaat — State Transitions, Deadlines & Access Rules

**Module Focus:** Tender Lifecycle, Bid Window Invariants, Evaluation Rules & Access Matrix (Roll 2207104)

> **Implementation status:** On the current `develop` branch, route-level role gates are configured in `SecurityConfig.java`, UTC time is provided by `TimeConfig.java` (`Clock.systemUTC()`), and the database enums/tables (`TenderStatus`, `BidStatus`, `DecisionType`, `V1__init_schema.sql`) are **merged**. `TenderStateMachine` and `TenderSpecifications` are **not yet merged** and will be implemented in the Day 2 PR (`feature/day2-tender-rules-2207104`).

---

## 1. Tender Lifecycle & Alignment with Merged Schema

### 1.1 Merged `TenderStatus` Enum vs. Workflow Sub-Stages
In the merged schema (`V1__init_schema.sql` `chk_tenders_status` and `TenderStatus.java`), `Tender.status` currently defines **5 persistent states**:
`DRAFT`, `PUBLISHED`, `CLOSED`, `AWARDED`, `CANCELLED`.

Meanwhile, `BidStatus.java` defines **7 bid states** (`SUBMITTED`, `WITHDRAWN`, `UNDER_EVALUATION`, `QUALIFIED`, `DISQUALIFIED`, `AWARDED`, `REJECTED`) and `DecisionType.java` defines **3 approval outcomes** (`APPROVED`, `REJECTED`, `RETURNED`).

Accordingly, evaluation and approval recommendation happen **while `Tender.status == CLOSED`** (using `BidStatus` and `ApprovalDecision` to track evaluation/recommendation progress), unless a future Flyway migration (`V3`) explicitly adds `EVALUATING` and `PENDING_APPROVAL` to `chk_tenders_status` and `TenderStatus`. The diagram and transition table below use the **5 persistent `TenderStatus` states** so they stay 100% consistent with `V1__init_schema.sql` and `BidRepository.findOpenedBidsByTenderId`:

```text
               (publish)                     (close after deadline)
  DRAFT ──────────────────────> PUBLISHED ──────────────────────────> CLOSED
    │                               │                                    │  ▲
    │ (cancel)                      │ (cancel)            (approve)      │  │ (cancel)
    ▼                               ▼               ┌────────────────────┘  │
CANCELLED <───────────────────── CANCELLED <────────┼───────────────────────┘
    ▲                                               │
    │                                               ▼
  (terminal)                                     AWARDED (terminal)

  Inside CLOSED:
    1. Committee evaluates bids: BidStatus -> UNDER_EVALUATION -> QUALIFIED / DISQUALIFIED
    2. Committee recommends compliant top bid -> creates pending recommendation / ApprovalDecision workflow
    3. Buyer decides:
         - APPROVED -> Tender becomes AWARDED, winning Bid -> AWARDED, others -> REJECTED
         - REJECTED / RETURNED -> Tender stays CLOSED; committee may update evaluations & re-recommend
```

### 1.2 State Definitions & Public Visibility
| `TenderStatus` | Meaning | Public Browse Visibility (`GET /api/tenders`) |
| --- | --- | --- |
| `DRAFT` | Initial state when a `BUYER` creates a tender. Editable and deletable only by the owning buyer organization. | Hidden (`DRAFT` never returned to public/sellers). |
| `PUBLISHED` | Active procurement open for sealed `SELLER` bids strictly before `submissionDeadline`. | Visible to public, `SELLER`, `BUYER`, and `ADMIN`. |
| `CLOSED` | Deadline has passed (`now >= submissionDeadline`) and owning buyer closed the tender. Bids are unsealed for `ADMIN` evaluation and `BUYER` decision. | Visible (closed status; bidding locked). |
| `AWARDED` | Owning `BUYER` approved a recommendation; single `ContractAward` created and winner notified. **Terminal state.** | Visible (awarded outcome). |
| `CANCELLED` | Tender withdrawn prior to award by owning `BUYER`. **Terminal state.** | Hidden from active public opportunities (`GET /api/tenders`). |

---

## 2. Valid State Transition Matrix

| Current `TenderStatus` | Trigger / Action | Next `TenderStatus` | Actor & Ownership | Required Preconditions / Guards |
| --- | --- | --- | --- | --- |
| *(none)* | Create tender (`POST /api/tenders`) | `DRAFT` | `BUYER` | Valid `tenderCode`, `title`, `description`, `estimatedBudget > 0`, future UTC `submissionDeadline`, valid `buyerOrg`. |
| `DRAFT` | Update / Delete draft (`PUT` / `DELETE /api/tenders/{id}`) | `DRAFT` / *(deleted)* | Owning `BUYER` | Tender belongs to caller's `buyerOrg` and `status == DRAFT`. |
| `DRAFT` | Publish (`POST /api/tenders/{id}/publish`) | `PUBLISHED` | Owning `BUYER` | Tender belongs to caller's `buyerOrg`; `submissionDeadline` is strictly in the future (UTC `Clock`). |
| `DRAFT` | Cancel (`POST /api/tenders/{id}/cancel`) | `CANCELLED` | Owning `BUYER` | Tender belongs to caller's `buyerOrg`; not yet awarded or cancelled. |
| `PUBLISHED` | Close (`POST /api/tenders/{id}/close`) | `CLOSED` | Owning `BUYER` | Tender belongs to caller's `buyerOrg`; current UTC `Clock.instant() >= submissionDeadline` (cannot close early). |
| `PUBLISHED` | Cancel (`POST /api/tenders/{id}/cancel`) | `CANCELLED` | Owning `BUYER` | Allowed before or after deadline provided tender is not `AWARDED`/`CANCELLED`; requires non-blank cancellation reason logged to `audit_logs`. |
| `CLOSED` | Cancel (`POST /api/tenders/{id}/cancel`) | `CANCELLED` | Owning `BUYER` | Allowed prior to `AWARDED` (e.g., if no compliant bids remain or procurement is aborted); requires non-blank cancellation reason in `audit_logs`. |
| `CLOSED` | Evaluate bid (`POST /api/evaluations` or `PUT /api/evaluations/{id}`) | `CLOSED` | `ADMIN` | Tender is `CLOSED` (not `DRAFT`, `PUBLISHED`, `AWARDED`, or `CANCELLED`); target bid belongs to this tender and is not `WITHDRAWN`. See §2.1 for re-evaluation rules. |
| `CLOSED` | Recommend compliant winner (`POST /api/approvals`) | `CLOSED` | `ADMIN` | At least one bid is evaluated as `QUALIFIED`; recommended bid is `QUALIFIED`; no pending unresolved recommendation exists. See §2.2 for ranking & tie rules. |
| `CLOSED` | Approve award (`POST /api/approvals/{id}/approve`) | `AWARDED` | Owning `BUYER` | Tender belongs to caller's `buyerOrg`; valid recommendation exists; no existing `ContractAward` for `tender_id`. Atomically records `ApprovalDecision(APPROVED)`, `ContractAward`, `BidStatus.AWARDED`/`REJECTED`, and `AuditLog`. |
| `CLOSED` | Reject / Return recommendation (`POST /api/approvals/{id}/reject`) | `CLOSED` | Owning `BUYER` | Tender belongs to caller's `buyerOrg`; non-blank `comments` required. Records `ApprovalDecision(REJECTED`/`RETURNED)` and allows `ADMIN` to update/re-evaluate bids and submit a new recommendation. |

### 2.1 Evaluation & Re-Evaluation Policy (`uq_bid_evaluation_bid_evaluator`)
`V1__init_schema.sql` enforces `UNIQUE (bid_id, evaluator_id)` on `bid_evaluations`:
- **Initial Evaluation (`POST /api/evaluations`):** An `ADMIN` evaluator submits `technicalScore`, `financialScore`, `remarks`, and bid qualification (`QUALIFIED` / `DISQUALIFIED`) for a `CLOSED` tender's non-withdrawn bid. A duplicate `POST` for the same `(bid_id, evaluator_id)` is rejected with `409 Conflict`.
- **Re-Evaluation After Buyer Rejection/Return:** Because `(bid_id, evaluator_id)` is unique, re-evaluation after `DecisionType.REJECTED` or `DecisionType.RETURNED` **updates the existing `BidEvaluation` row in place** (`PUT /api/evaluations/{id}`) and updates the bid's `BidStatus` (`QUALIFIED`/`DISQUALIFIED`) while recording the modification in `audit_logs`. Once `Tender.status` becomes `AWARDED` or `CANCELLED`, all evaluations are permanently immutable (`409 Conflict`).

### 2.2 Compliant Winner Selection, Tie-Breaking & Deviation Rules
- **Eligibility:** Only bids in `BidStatus.QUALIFIED` (passing compliance and within `estimatedBudget`) may be recommended. `DISQUALIFIED` or `WITHDRAWN` bids cannot be recommended (`400 Bad Request` / `409 Conflict`).
- **Ranking:** Qualified bids are ranked descending by total evaluation score (computed by the active `BidScoringStrategy`).
- **Deterministic Tie-Breaking:** If two or more `QUALIFIED` bids have identical total scores, ties are broken in order by:
  1. Lower `bid.amount` (better price value),
  2. Higher `technicalScore`,
  3. Earlier `bid.submittedAt` timestamp (then ascending `bid.id`).
- **Deviation Justification:** Recommending a `QUALIFIED` bid other than the #1 ranked bid requires a non-blank justification in `ApprovalDecision.comments` (missing justification returns `400 Bad Request`) and is recorded explicitly in `audit_logs`.

### 2.3 Cancellation Effects on Existing Bids & Confidentiality
- **Existing Bids:** When a tender transitions to `CANCELLED` (from `DRAFT`, `PUBLISHED`, or `CLOSED`), any existing `SUBMITTED`, `UNDER_EVALUATION`, or `QUALIFIED` bids are marked `REJECTED` (non-awardable) and no new bids, edits, withdrawals, evaluations, recommendations, or contract awards are permitted.
- **Post-Cancellation Confidentiality:** Cancelling a `PUBLISHED` tender **does not unseal** supplier bids. `BidRepository.findOpenedBidsByTenderId` intentionally restricts opened-bid queries to `CLOSED` and `AWARDED` only — never `CANCELLED`. If a tender is cancelled before closing, buyer and competitor users remain blocked (`403 Forbidden`) from viewing submitted bid amounts and technical proposals; only the owning `SELLER` can view their own historical bid via `/api/bids/mine`.

---

## 3. Illegal Transitions (Must Be Rejected)

`TenderStateMachine` and service guards must reject every transition not listed in §2 with `409 Conflict` (state conflict), `400 Bad Request` (validation/precondition failure), or `403 Forbidden` (role/ownership failure):

- **Skipping lifecycle stages:** `DRAFT -> CLOSED`, `DRAFT -> AWARDED`, and `PUBLISHED -> AWARDED` are illegal (`409 Conflict`).
- **Premature closing:** `POST /api/tenders/{id}/close` while `PUBLISHED` and `Clock.instant().isBefore(submissionDeadline)` must fail (`400 Bad Request` or `409 Conflict`).
- **Mutating non-draft tenders:** `PUT /api/tenders/{id}` or `DELETE /api/tenders/{id}` when `status != DRAFT` must return `409 Conflict`.
- **Terminal state immutability:**
  - Any transition out of `AWARDED` (including `AWARDED -> CANCELLED`, `AWARDED -> CLOSED`, re-evaluation, or issuing a second `ContractAward`) is forbidden (`409 Conflict`).
  - Any transition out of `CANCELLED` (reopening to `DRAFT`, `PUBLISHED`, `CLOSED`, or `AWARDED`) is forbidden (`409 Conflict`).
- **Evaluating or approving outside `CLOSED`:** Evaluating bids or creating/deciding approvals while `status` is `DRAFT`, `PUBLISHED`, `AWARDED`, or `CANCELLED` is rejected (`409 Conflict`).

---

## 4. Bid Deadlines, Withdrawal/Resubmission & Sealed-Bid Rules

1. **UTC Time Authority:** All deadline checks compare against `Clock.systemUTC()` (`TimeConfig`), never client-supplied timestamps.
2. **Submission Window (`POST /api/bids`):** Allowed only when `tender.status == PUBLISHED`, `now < submissionDeadline`, `amount > 0` and `amount <= tender.estimatedBudget`, and caller's supplier `Organization` is distinct from `tender.buyerOrg`.
3. **Withdrawal & Resubmission Model (`uq_bid_tender_supplier`):**
   - `V1__init_schema.sql` enforces `UNIQUE (tender_id, supplier_org_id)` on `bids`, and `BidStatus` includes `WITHDRAWN`.
   - **Withdrawal (`DELETE /api/bids/{id}`):** Allowed only for the owning `SELLER` while `tender.status == PUBLISHED` and `now < submissionDeadline`. Rather than hard-deleting the row (which would break audit history), withdrawal transitions `bid.status` to `WITHDRAWN`.
   - **Resubmission before deadline:** Permitted **only** while `tender.status == PUBLISHED` and `now < submissionDeadline`. Because `(tender_id, supplier_org_id)` is unique in `bids`, resubmission **reactivates and updates the existing `WITHDRAWN` row** (`WITHDRAWN -> SUBMITTED` with new `amount`, `technicalProposal`, and timestamp) instead of inserting a duplicate row. Attempting to submit a second bid while an active (`SUBMITTED`) bid exists returns `409 Conflict`.
   - **Post-deadline / closed freeze:** At or after `submissionDeadline`, or once `tender.status != PUBLISHED`, `SUBMITTED` bids cannot be edited or withdrawn and `WITHDRAWN` bids cannot be reactivated (`409 Conflict`).
4. **Sealed-Bid Confidentiality:**
   - While `tender.status` is `DRAFT` or `PUBLISHED` (or `now < submissionDeadline`), `GET /api/bids/tender/{tenderId}` must return `403 Forbidden` to `BUYER`, `ADMIN`, and `SELLER`.
   - Before closing, only the authenticated `SELLER` belonging to `bid.supplierOrg` may view their own bid via `GET /api/bids/mine`.
   - After `CLOSED` (and `now >= submissionDeadline`) or `AWARDED`, `ADMIN` and the owning `BUYER` may open bids via `BidRepository.findOpenedBidsByTenderId`. `CANCELLED` tenders never expose bids if cancelled before closing.

---

## 5. Role Restrictions, `SecurityConfig` Enforcement & Ownership Matrix

> **Security note:** Several planned routes (`/api/tenders/*/close`, `/api/tenders/*/cancel`, `/api/bids/tender/*`, `/api/evaluations/tender/*`, `/api/awards/**`, `/api/audit/**`) currently fall through to `.requestMatchers("/api/**").authenticated()` in `SecurityConfig.java`. Each controller PR **must** pair explicit `SecurityConfig` / `@PreAuthorize` role gates with service-level organization ownership and state/deadline checks below.

| Operation / Endpoint | Anonymous | `BUYER` (Owner Org) | `BUYER` (Other Org) | `SELLER` (Own Bid/Org) | `SELLER` (Other Org) | `ADMIN` |
| --- | :---: | :---: | :---: | :---: | :---: | :---: |
| Self-register (`POST /api/auth/register`) | `BUYER`/`SELLER` only | — | — | — | — | Blocked (`403`) |
| Browse public tenders (`GET /api/tenders`) | Allowed (excludes `DRAFT`/`CANCELLED`) | Allowed | Allowed | Allowed | Allowed | Allowed |
| View `DRAFT` or `CANCELLED` tender (`GET /api/tenders/{id}`) | Denied (`403`/`404`) | Allowed | Denied (`403`) | Denied (`403`) | Denied (`403`) | Allowed for oversight (`CANCELLED` bids stay sealed) |
| Create/edit/delete `DRAFT` tender | `401` | Allowed | Denied (`403`) | `403` | `403` | `403` |
| Publish, close (`>= deadline`), or cancel pre-award tender | `401` | Allowed | Denied (`403`) | `403` | `403` | `403` |
| Submit/update/withdraw/reactivate bid (before deadline) | `401` | `403` | `403` | Allowed | Denied (`403`) | `403` |
| View own bids (`GET /api/bids/mine`) | `401` | `403` | `403` | Allowed | Denied (`403`) | `403` |
| View tender bids **before** closing (`GET /api/bids/tender/{id}`) | `401` | Denied (`403`) | Denied (`403`) | Denied (`403`) | Denied (`403`) | Denied (`403`) |
| View tender bids **after** `CLOSED`/`AWARDED` | `401` | Allowed | Denied (`403`) | Own bid only (`/mine`) | Denied (`403`) | Allowed |
| Evaluate/re-evaluate bids & recommend winner (`CLOSED` only) | `401` | `403` | `403` | `403` | `403` | Allowed |
| Approve or reject/return recommendation (`CLOSED` only) | `401` | Allowed | Denied (`403`) | `403` | `403` | `403` |
| View tender audit log (`GET /api/audit/tender/{id}`) | `401` | Allowed (pre-closing bid details redacted) | Denied (`403`) | `403` | `403` | Allowed (pre-closing bid details redacted) |
| View dashboard (`GET /api/dashboard/**`) | `401` | Own org stats (no open-bid prices) | Own org stats only | Own org stats only | Own org stats only | System-wide (no open-bid amounts) |

---

## 6. Day 2 Implementation Boundary (Roll 2207104)

With PR #7 (`feature/day2-db-schema-1707055`) merged into `develop`, once this Day 1 documentation PR merges and the lead approves Day 2:
1. Create a new branch `feature/day2-tender-rules-2207104` off `develop`.
2. Implement `src/main/java/com/tenderhaat/pattern/TenderStateMachine.java` and `src/main/java/com/tenderhaat/pattern/TenderSpecifications.java` aligned with `Tender`, `TenderStatus`, `TenderRepository`, and `Clock` (`TimeConfig`), plus comprehensive unit tests.
