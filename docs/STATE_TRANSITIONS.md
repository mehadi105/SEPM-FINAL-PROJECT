# TenderHaat — State Transitions, Deadlines & Access Rules

**Module Focus:** Tender Lifecycle, Bid Window Invariants, Re-Evaluation, Ownership & Role Matrix (Roll 2207104)

> **Implementation status:** On `develop`, route-level security rules (`SecurityConfig.java`), UTC time (`TimeConfig.java`), and the PostgreSQL schema/JPA models (`V1__init_schema.sql`, `Tender`, `Bid`, `BidEvaluation`, `ApprovalDecision`, `ContractAward`, `AuditLog`) are merged. However, **none of the domain services (`TenderService`, `BidService`, `EvaluationService`, `ApprovalService`) or pattern classes (`TenderStateMachine`, `TenderSpecifications`) are merged yet**.
>
> **Schema reconciliation note:** `V1__init_schema.sql` (`chk_tenders_status`) and `TenderStatus.java` currently define 5 `TenderStatus` values (`DRAFT`, `PUBLISHED`, `CLOSED`, `AWARDED`, `CANCELLED`), while `BidStatus` defines `SUBMITTED`, `WITHDRAWN`, `UNDER_EVALUATION`, `QUALIFIED`, `DISQUALIFIED`, `AWARDED`, `REJECTED` and `DecisionType` defines `APPROVED`, `REJECTED`, `RETURNED`. In the target 7-state lifecycle below, adding explicit `EVALUATING` and `PENDING_APPROVAL` values to `TenderStatus` will require a small Flyway `V3` migration before `TenderStateMachine` persists them (or tracking those intermediate phases via `BidStatus` and `ApprovalDecision` on a `CLOSED` tender).

---

## 1. Tender Lifecycle & Cancellation Model

### 1.1 Lifecycle Diagram

```text
                +-------(cancel by owning BUYER)-------+
                |                                      v
DRAFT ──(publish)──> PUBLISHED ──(close after deadline)──> CLOSED
  |                      |                                    |
  | (cancel)             +--(cancel pre/post-deadline)---+    | (cancel pre-award)
  v                                                      v    v
CANCELLED <-------------------------------------------+  CANCELLED
  ^                                                           ^
  |                                                           |
  +------(cancel pre-award from EVALUATING/PENDING_APPROVAL)--+

(Evaluation & Approval sub-flow after CLOSED; requires V3 enum expansion if stored on TenderStatus)
CLOSED ──(evaluate bid)──> EVALUATING <──(reject/return by owning BUYER)──┐
                               |                                          |
                               | (recommend highest-ranked compliant bid) |
                               v                                          |
                       PENDING_APPROVAL ──────────────────────────────────┘
                               |
                               | (approve by owning BUYER)
                               v
                            AWARDED  [Terminal]
```

### 1.2 State Definitions & Public Browse Visibility

| State | Meaning | Public Browse Visibility (`GET /api/tenders`) |
| --- | --- | --- |
| `DRAFT` | Initial state created by a `BUYER`. Editable and deletable only by the owning buyer organization (`buyerOrg`). | **Hidden** from public, `SELLER`, and other buyers. |
| `PUBLISHED` | Active tender open for sealed `SELLER` bids strictly while `now < submissionDeadline`. | **Visible** to public, `SELLER`, `BUYER`, and `ADMIN`. |
| `CLOSED` | Deadline has passed (`now >= submissionDeadline`) and owning `BUYER` closed the tender. Sealed bids can now be opened. | **Visible** (marked closed; bidding disabled). |
| `EVALUATING` *(target)* | `ADMIN` committee has started evaluating opened bids, or owning `BUYER` rejected/returned a recommendation for re-evaluation. | **Visible** (evaluation in progress). |
| `PENDING_APPROVAL` *(target)* | `ADMIN` committee recommended a compliant bid; awaiting owning `BUYER` decision. | **Visible** (awaiting award decision). |
| `AWARDED` | Owning `BUYER` approved the recommendation; single `ContractAward` created. **Terminal state.** | **Visible** (awarded outcome). |
| `CANCELLED` | Procurement withdrawn before award by owning `BUYER`. **Terminal state.** | **Hidden** from active/public listings (`GET /api/tenders`); visible only to owning `BUYER`, `ADMIN`, and participating `SELLER`s (for own bid status). |

### 1.3 Cancellation Rules (Unified Across Diagram, Matrix & Guards)
- **Allowed Source States:** Any pre-award non-terminal state: `DRAFT`, `PUBLISHED`, `CLOSED`, and (when present) `EVALUATING` / `PENDING_APPROVAL`.
- **Authorized Actor:** Only the owning `BUYER` (`caller.organization.id == tender.buyerOrg.id`). `ADMIN` and `SELLER` cannot cancel a buyer's tender unless an explicit administrative override policy is added later.
- **Deadline Restrictions:**
  - `DRAFT -> CANCELLED`: allowed at any time (not yet published).
  - `PUBLISHED -> CANCELLED`: allowed **before or after** `submissionDeadline` (cancelling aborts procurement rather than opening bids).
  - `CLOSED` / `EVALUATING` / `PENDING_APPROVAL -> CANCELLED`: allowed before `AWARDED` (no `ContractAward` exists).
- **Impact on Existing Bids:** All existing active bids (`SUBMITTED`, `UNDER_EVALUATION`, `QUALIFIED`) on the cancelled tender become non-awardable and transition to `REJECTED` (except already `WITHDRAWN` or `DISQUALIFIED` bids, which retain their status). No new bids, edits, withdrawals, evaluations, recommendations, or awards are permitted.
- **Confidentiality After Cancellation:**
  - If cancelled **before** `submissionDeadline` (or directly from `PUBLISHED` without first passing deadline and closing), submitted bids **must remain sealed**: `/api/bids/tender/{tenderId}` stays `403 Forbidden` to both `BUYER` and `ADMIN` so a buyer cannot cancel early to inspect supplier quotes. Each `SELLER` may still view only their own submitted bid.
  - If cancelled after closing (`CLOSED` / `EVALUATING` / `PENDING_APPROVAL`), `CANCELLED` tenders remain hidden from public listings (`GET /api/tenders`).

---

## 2. Valid State Transition Matrix & Re-Evaluation / Winner Selection Rules

### 2.1 Valid Transitions

| Current State | Trigger / Action | Next State | Actor & Ownership | Required Preconditions / Guards |
| --- | --- | --- | --- | --- |
| *(none)* | Create tender (`POST /api/tenders`) | `DRAFT` | `BUYER` | Valid title, description, unique `tenderCode`, positive `estimatedBudget`, future UTC `submissionDeadline`, valid criteria weights. |
| `DRAFT` | Publish (`POST /api/tenders/{id}/publish`) | `PUBLISHED` | Owning `BUYER` | `submissionDeadline` strictly in future (`Clock.systemUTC()`); criteria weights valid (sum = 100 when configured). |
| `DRAFT` | Cancel (`POST /api/tenders/{id}/cancel`) | `CANCELLED` | Owning `BUYER` | No `ContractAward` exists. |
| `PUBLISHED` | Close (`POST /api/tenders/{id}/close`) | `CLOSED` | Owning `BUYER` | UTC `now >= submissionDeadline`. Closing before deadline is rejected. |
| `PUBLISHED` | Cancel (`POST /api/tenders/{id}/cancel`) | `CANCELLED` | Owning `BUYER` | Allowed pre/post-deadline; if pre-deadline, existing bids remain sealed (`403` to buyer/admin). |
| `CLOSED` | Cancel (`POST /api/tenders/{id}/cancel`) | `CANCELLED` | Owning `BUYER` | No `ContractAward` exists; active bids marked `REJECTED`. |
| `CLOSED` | Evaluate bid (`POST /api/evaluations`) | `EVALUATING` *(or stays `CLOSED` under V1 schema)* | `ADMIN` | Tender is closed and `now >= submissionDeadline`; target bid belongs to tender and `bid.status != WITHDRAWN`. |
| `EVALUATING` | Evaluate / Re-evaluate bid (`POST /api/evaluations` or `PUT /api/evaluations/{id}`) | `EVALUATING` | `ADMIN` | Initial evaluation creates unique `(bid_id, evaluator_id)` row; re-evaluation updates existing row via `PUT` (see §2.2). |
| `EVALUATING` | Cancel (`POST /api/tenders/{id}/cancel`) | `CANCELLED` | Owning `BUYER` | Allowed before `AWARDED`; active bids marked `REJECTED`. |
| `EVALUATING` | Recommend winner (`POST /api/approvals`) | `PENDING_APPROVAL` | `ADMIN` | Target bid is `QUALIFIED` (compliant); follows highest-rank/tie-break or includes deviation reason (see §2.2). |
| `PENDING_APPROVAL` | Cancel (`POST /api/tenders/{id}/cancel`) | `CANCELLED` | Owning `BUYER` | Allowed before `AWARDED`; pending recommendation closed and active bids marked `REJECTED`. |
| `PENDING_APPROVAL` | Approve (`POST /api/approvals/{id}/approve`) | `AWARDED` | Owning `BUYER` | Approval decision is pending; no existing `ContractAward` for `tender_id`; `ApprovalDecision`, `ContractAward`, and `AuditLog` commit atomically. |
| `PENDING_APPROVAL` | Reject / Return (`POST /api/approvals/{id}/reject`) | `EVALUATING` *(or `CLOSED` under V1 schema)* | Owning `BUYER` | Non-blank rejection `comments` recorded in `ApprovalDecision` (`REJECTED`/`RETURNED`); allows `ADMIN` to re-evaluate and submit a new recommendation. |

### 2.2 Evaluation Update, Winner Selection, Tie-Breaking & Deviation Rules

1. **Handling Re-Evaluation vs. `uq_bid_evaluation_bid_evaluator`:**
   - `V1__init_schema.sql` enforces `UNIQUE (bid_id, evaluator_id)` on `bid_evaluations`.
   - **`POST /api/evaluations`** creates the initial evaluation for `(bid_id, evaluator_id)` and transitions the bid to `UNDER_EVALUATION` / `QUALIFIED` / `DISQUALIFIED`. Submitting a second `POST /api/evaluations` for the same `(bid_id, evaluator_id)` is rejected with `409 Conflict`.
   - **`PUT /api/evaluations/{id}`** is the explicit update mechanism when an `ADMIN` revises scores or compliance while the tender is in `EVALUATING` (including after a `BUYER` rejects/returns a recommendation). Updates overwrite the current scores/remarks on that `BidEvaluation` row and **must** emit an `AuditLog` entry recording the prior and updated scores/remarks so no evaluation history is lost. Evaluation edits are locked (`409 Conflict`) once the tender becomes `AWARDED` or `CANCELLED`.
2. **Winner Selection & Ranking:**
   - Only bids with `bid.status == QUALIFIED` (compliant; never `WITHDRAWN` or `DISQUALIFIED`) are eligible for recommendation.
   - Eligible bids are ranked by the tender's evaluation strategy total score (descending for `WEIGHTED_SCORE`; lowest compliant price / highest normalized score for `LOWEST_PRICE`).
   - **Default selection:** The committee selects the **highest-ranked compliant bid**.
3. **Deterministic Tie-Breaking:**
   - If two or more compliant bids achieve the exact same total score (to 2 decimal places), ties are broken in deterministic order:
     1. Lower `bid.amount`
     2. Higher `technical_score`
     3. Earlier `bid.submittedAt` timestamp
4. **Justification for Deviations:**
   - If the `ADMIN` committee recommends a `QUALIFIED` bid that is **not** the #1 ranked bid (or overrides the tie-break order), `ApprovalDecision.comments` (and `AuditLog.details`) **must** contain a non-blank written justification explaining the deviation; otherwise the API rejects the recommendation with `400 Bad Request`. Recommending a `DISQUALIFIED` or `WITHDRAWN` bid is always rejected (`409 Conflict` / `400 Bad Request`).

---

## 3. Illegal Transitions (Must Be Rejected)

`TenderStateMachine` and service guards must reject every transition outside §1.3 and §2.1 with `409 Conflict` (or `400 Bad Request` for invalid payload/precondition, `403 Forbidden` for unauthorized actor):

- **Skipping required stages:**
  - `DRAFT -> CLOSED`, `DRAFT -> EVALUATING`, `DRAFT -> PENDING_APPROVAL`, `DRAFT -> AWARDED`.
  - `PUBLISHED -> EVALUATING`, `PUBLISHED -> PENDING_APPROVAL`, `PUBLISHED -> AWARDED`.
  - `CLOSED -> PENDING_APPROVAL` or `CLOSED -> AWARDED` without evaluated compliant bids.
- **Mutating locked tenders:**
  - `PUT /api/tenders/{id}` or `DELETE /api/tenders/{id}` in any state other than `DRAFT` -> `409 Conflict`.
- **Reopening or leaving terminal states (`AWARDED`, `CANCELLED`):**
  - `AWARDED -> CANCELLED`, `AWARDED -> EVALUATING`, `AWARDED -> PUBLISHED`, or issuing a second `ContractAward` -> `409 Conflict`.
  - Any transition out of `CANCELLED` (`CANCELLED -> DRAFT`, `CANCELLED -> PUBLISHED`, `CANCELLED -> CLOSED`, etc.) -> `409 Conflict`.
- **Premature closing:**
  - `POST /api/tenders/{id}/close` while `PUBLISHED` and `Clock.instant().isBefore(submissionDeadline)` -> `400 Bad Request` or `409 Conflict`.
- **Repeat approval decisions:**
  - Approving or rejecting when no pending recommendation exists or after `AWARDED` / `CANCELLED` -> `409 Conflict`.

---

## 4. Bid Deadlines, Withdrawal/Resubmission & Sealed-Bid Confidentiality

1. **UTC Time Authority:** All deadline checks compare against injected `Clock.systemUTC()` (`TimeConfig.java`), never client timestamps.
2. **Submission Window (`POST /api/bids`):**
   - Allowed only when `tender.status == PUBLISHED` and `now < submissionDeadline` (and caller is `SELLER` whose `supplierOrg` is not `tender.buyerOrg`).
   - Rejected at or after `submissionDeadline` or in any non-`PUBLISHED` state (`DRAFT`, `CLOSED`, `EVALUATING`, `PENDING_APPROVAL`, `AWARDED`, `CANCELLED`).
3. **Edit & Soft-Withdrawal Window (`PUT /api/bids/{id}`, `DELETE /api/bids/{id}`):**
   - Allowed only for the owning `SELLER` (`supplierOrg`) while `tender.status == PUBLISHED` and `now < submissionDeadline`.
   - **Soft Withdrawal (`DELETE /api/bids/{id}`):** Transitions `bid.status` to `BidStatus.WITHDRAWN` rather than deleting the database row, preserving the `bids` record and audit trail.
4. **Resubmission & Unique Constraint Reconciliation (`uq_bid_tender_supplier`):**
   - `V1__init_schema.sql` enforces `CONSTRAINT uq_bid_tender_supplier UNIQUE (tender_id, supplier_org_id)`.
   - **If `bid.status` is already active (`SUBMITTED`):** A second `POST /api/bids` from the same `supplierOrg` is rejected with `409 Conflict` (supplier must use `PUT /api/bids/{id}` to modify their active bid).
   - **If `bid.status == WITHDRAWN` and `now < submissionDeadline` (`tender.status == PUBLISHED`):** Resubmission **is permitted** before the deadline. To satisfy `uq_bid_tender_supplier` without inserting a duplicate row, `BidService` locates the existing `(tender_id, supplier_org_id)` row and **reactivates/updates it** (`amount`, `technicalProposal`, `submittedBy`, `submittedAt`, and resets `status = SUBMITTED`).
   - **After deadline or closing:** `WITHDRAWN` bids are frozen and cannot be reactivated or evaluated.
5. **Budget Invariant:** `bid.amount > 0` and `bid.amount <= tender.estimatedBudget` (`400 Bad Request` if violated).
6. **Sealed-Bid Opening Barrier:**
   - Before closing (`tender.status != CLOSED/AWARDED` or `now < submissionDeadline`, including tenders cancelled before deadline), `GET /api/bids/tender/{tenderId}` returns `403 Forbidden` to `BUYER`, `ADMIN`, and `SELLER`.
   - `BidRepository` enforces this at the persistence layer via `findOpenedBidsByTenderId` (restricting queries to `CLOSED`/`AWARDED`).
   - Sellers may only read their own `supplierOrg` bid via `GET /api/bids/mine`.

---

## 5. Role Restrictions, Security Gates & Ownership Matrix

Because `SecurityConfig.java` currently defaults unmapped `/api/**` routes to `.authenticated()`, each planned procurement endpoint requires explicit `SecurityConfig` / `@PreAuthorize` role rules **plus** service-layer ownership and state checks (and prevention of indirect bid leaks via audit logs, evaluations, and dashboards):

| Operation / Route | Security Role Gate | Anonymous | `BUYER` (Owner Org) | `BUYER` (Other Org) | `SELLER` (Own Bid) | `SELLER` (Other Org) | `ADMIN` |
| --- | --- | :---: | :---: | :---: | :---: | :---: | :---: |
| Self-register (`POST /api/auth/register`) | Public (`BUYER`/`SELLER` only) | Allowed | — | — | — | — | Blocked (`403`) |
| Browse active tenders (`GET /api/tenders`) | Public + `TenderSpecifications` filter (`!= DRAFT, CANCELLED`) | Allowed (active only) | Allowed | Allowed (active only) | Allowed (active only) | Allowed (active only) | Allowed |
| View `DRAFT` / `CANCELLED` detail (`GET /api/tenders/{id}`) | Public + service visibility check | `403`/`404` | Allowed | `403`/`404` | `403`/`404` (participating seller sees own bid status only) | `403`/`404` | Allowed for oversight (`CANCELLED`), restricted for private `DRAFT` |
| Create/edit/delete `DRAFT` (`POST/PUT/DELETE /api/tenders/**`) | `BUYER` | `401` | Allowed | `403` | `403` | `403` | `403` |
| Publish / Close / Cancel tender | `BUYER` *(update `SecurityConfig` for `/close`, `/cancel`)* | `401` | Allowed | `403` | `403` | `403` | `403` |
| Submit / update / withdraw bid | `SELLER` | `401` | `403` | `403` | Allowed (`now < deadline`) | `403` | `403` |
| View tender bids **before** closing (`GET /api/bids/tender/{id}`) | `BUYER` or `ADMIN` *(update `SecurityConfig`)* + post-close check | `401` | `403` | `403` | Use `/api/bids/mine` | `403` | `403` |
| View tender bids **after** closing (post-deadline `CLOSED`/`AWARDED`) | `BUYER` or `ADMIN` *(update `SecurityConfig`)* | `401` | Allowed | `403` | Own bid only | `403` | Allowed |
| Evaluate / re-evaluate bids (`POST/PUT /api/evaluations/**`) | `ADMIN` | `401` | `403` | `403` | `403` | `403` | Allowed (`CLOSED`/`EVALUATING`) |
| View evaluations (`GET /api/evaluations/tender/{id}`) | `ADMIN` or `BUYER` *(update `SecurityConfig`)* | `401` | Allowed (post-close) | `403` | `403` | `403` | Allowed (post-close) |
| Recommend winner (`POST /api/approvals`) | `ADMIN` | `401` | `403` | `403` | `403` | `403` | Allowed (compliant bid) |
| Approve / reject award (`POST /api/approvals/{id}/approve\|reject`) | `BUYER` | `401` | Allowed | `403` | `403` | `403` | `403` |
| View tender audit log (`GET /api/audit/tender/{id}`) | `BUYER` or `ADMIN` *(update `SecurityConfig`)*; masked pre-close bid details | `401` | Allowed | `403` | `403` | `403` | Allowed |

---

## 6. Day 2 Implementation Boundary (Roll 2207104)

With PR #7 (`V1__init_schema.sql`, `Tender`, `Bid`, and repositories) now merged on `develop`:
1. Wait for this Day 1 PR (#6) to pass CI and be merged by the lead (`2207105`).
2. After lead approval to begin Day 2, create `feature/day2-tender-rules-2207104` from the latest `develop` to implement `src/main/java/com/tenderhaat/pattern/TenderStateMachine.java` and `src/main/java/com/tenderhaat/pattern/TenderSpecifications.java` (along with unit tests and any required `TenderStatus` / `TenderRepository` coordination with the lead).
