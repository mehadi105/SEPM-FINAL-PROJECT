# TenderHaat — State Transitions, Deadlines & Access Rules

**Module Focus:** Tender Lifecycle, Bid Window Invariants, Re-Evaluation, Ownership & Role Matrix (Roll 2207104)

> **Implementation Status (`develop` post-PR #17):** All lifecycle rules, state transitions, bid validation handlers, evaluation ranking/recommendation rules, and buyer approval/award workflows documented below are implemented and verified in `TenderStateMachine`, `TenderSpecifications`, `TenderService`, `BidValidationChain`, `BidService`, `EvaluationService`, `ApprovalService`, `ProcurementWorkflowSupport`, and `SecurityConfig`.
>
> **Five-State Persistence Model:** Per `V1__init_schema.sql` (`chk_tenders_status`) and `TenderStatus.java`, `tenders.status` persists exactly five states: `DRAFT`, `PUBLISHED`, `CLOSED`, `AWARDED`, and `CANCELLED`. Intermediate evaluation and approval sub-stages (`PENDING_EVALUATION`, `EVALUATING`, `PENDING_APPROVAL`) are **not** stored on `tenders.status`; instead, `ProcurementWorkflowSupport.deriveProgressStage(...)` derives `DerivedEvaluationStage` deterministically from `BidEvaluation`, `AuditLog` (`RECOMMENDATION_SUBMITTED` / `APPROVAL_*`), `ApprovalDecision`, and `ContractAward` records.

---

## 1. Tender Lifecycle, Derived Stages & Cancellation Model

### 1.1 Persisted `TenderStatus` & Derived `DerivedEvaluationStage` Flow

```text
                +-------(cancel by owning BUYER)-------+
                |                                      v
DRAFT ──(publish)──> PUBLISHED ──(close after deadline)──> CLOSED
  |                      |                                    |
  | (cancel)             +--(cancel pre/post-deadline)---+    | (cancel pre-award)
  v                                                      v    v
CANCELLED <-------------------------------------------+  CANCELLED
  ^                                                           |
  |                 [While tender.status == CLOSED]           |
  |                 PENDING_EVALUATION                        |
  |                    │ (create evaluation)                  |
  |                    ▼                                      |
  |                 EVALUATING <──(reject/return by BUYER)──┐ |
  |                    │ (recommend compliant bid)          │ |
  |                    ▼                                    │ |
  +-----(cancel)--- PENDING_APPROVAL ───────────────────────┘ |
                       │                                      |
                       │ (approve by owning BUYER)            |
                       ▼                                      v
                    AWARDED [Terminal]  <──(TenderStatus.AWARDED)
```

### 1.2 Persisted States & Public Browse Visibility

| `TenderStatus` | Derived Progress Stage(s) | Meaning | Public Browse Visibility (`GET /api/tenders`) |
| --- | --- | --- | --- |
| `DRAFT` | `DRAFT` | Initial state created by a `BUYER`. Editable and deletable only by the owning `buyerOrg`. | **Hidden** from public, `SELLER`, and other buyers. |
| `PUBLISHED` | `PUBLISHED` | Active tender open for sealed `SELLER` bids strictly while `now < submissionDeadline`. | **Visible** to public, `SELLER`, `BUYER`, and `ADMIN`. |
| `CLOSED` | `PENDING_EVALUATION`, `EVALUATING`, `PENDING_APPROVAL` | Deadline passed (`now >= submissionDeadline`) and owning `BUYER` closed the tender. Bids may be opened, evaluated, recommended, and approved/returned. | **Visible** (marked closed; bidding disabled). |
| `AWARDED` | `AWARDED` | Owning `BUYER` approved the recommendation; single `ContractAward` finalized. **Terminal state.** | **Visible** (awarded outcome). |
| `CANCELLED` | `CANCELLED` | Procurement withdrawn before award by owning `BUYER`. **Terminal state.** | **Hidden** from active/public listings (`GET /api/tenders`); detail accessible only to owning `BUYER` org or `ADMIN` (`403` otherwise). |

### 1.3 Cancellation Rules
- **Allowed Source States:** Any pre-award non-terminal persisted state (`DRAFT`, `PUBLISHED`, `CLOSED`), regardless of whether evaluations or recommendations occurred while `CLOSED`.
- **Authorized Actor:** Only the owning `BUYER` (`caller.organization.id == tender.buyerOrg.id`).
- **Deadline Restrictions:**
  - `DRAFT -> CANCELLED`: allowed at any time.
  - `PUBLISHED -> CANCELLED`: allowed **before or after** `submissionDeadline`.
  - `CLOSED -> CANCELLED`: allowed before `AWARDED` (no `ContractAward` exists).
- **Effect on Existing Bids & Post-Cancellation Confidentiality:**
  - `TenderService.cancel` transitions `tender.status` to `CANCELLED` and writes `TENDER_CANCELLED` to `audit_logs`. Because `TenderOpenForBiddingHandler` requires `PUBLISHED` and `EvaluationService`/`ApprovalService` require `CLOSED`, no further bid submissions, edits, withdrawals, evaluations, recommendations, or awards are permitted.
  - Existing bid rows retain their recorded status (`SUBMITTED` / `WITHDRAWN` / etc.), and if cancelled before `submissionDeadline` (or directly from `PUBLISHED` without closing), sealed bids **remain confidential**: `BidService` and `BidRepository.findOpenedBidsByTenderId` allow opening only when `tender.status` is `CLOSED` or `AWARDED` (so `/api/bids/tender/{tenderId}` stays `403 Forbidden` for `CANCELLED`). Each `SELLER` can still view their own bid via `/api/bids/mine`.

---

## 2. Valid State Transition Matrix & Evaluation / Selection Rules

### 2.1 Valid Transitions

| Current `TenderStatus` (Derived Stage) | Trigger / Action | Next `TenderStatus` (Derived Stage) | Actor & Ownership | Required Preconditions / Guards |
| --- | --- | --- | --- | --- |
| *(none)* | Create tender (`POST /api/tenders`) | `DRAFT` (`DRAFT`) | `BUYER` | Valid title, description, unique `tenderCode` (auto-generated if omitted), `estimatedBudget > 0`, future UTC `submissionDeadline`. |
| `DRAFT` | Publish (`POST /api/tenders/{id}/publish`) | `PUBLISHED` (`PUBLISHED`) | Owning `BUYER` | Valid non-blank fields, `estimatedBudget > 0`, and `submissionDeadline` strictly in future (`Clock.systemUTC()`). |
| `DRAFT` | Cancel (`POST /api/tenders/{id}/cancel`) | `CANCELLED` (`CANCELLED`) | Owning `BUYER` | Owning buyer organization check passes. |
| `PUBLISHED` | Close (`POST /api/tenders/{id}/close`) | `CLOSED` (`PENDING_EVALUATION`) | Owning `BUYER` | UTC `now >= submissionDeadline`. Premature closing returns `409 Conflict`. |
| `PUBLISHED` | Cancel (`POST /api/tenders/{id}/cancel`) | `CANCELLED` (`CANCELLED`) | Owning `BUYER` | Allowed pre/post-deadline; existing bids remain inaccessible via `/api/bids/tender/{tenderId}`. |
| `CLOSED` | Cancel (`POST /api/tenders/{id}/cancel`) | `CANCELLED` (`CANCELLED`) | Owning `BUYER` | Not yet `AWARDED`; blocks further evaluations/awards. |
| `CLOSED` (`PENDING_EVALUATION` / `EVALUATING`) | Evaluate / Update / Delete evaluation (`POST/PUT/DELETE /api/evaluations`) | `CLOSED` (`EVALUATING`) | `ADMIN` | Tender is `CLOSED` and `now >= submissionDeadline`; target bid is not `WITHDRAWN`; tender has no active pending recommendation (`PENDING_APPROVAL` locks evaluations). |
| `CLOSED` (`EVALUATING`) | Recommend winner (`POST /api/approvals`) | `CLOSED` (`PENDING_APPROVAL`) | `ADMIN` | No `ContractAward` and no active pending recommendation; all non-withdrawn bids evaluated; at least one compliant bid meets minimum technical threshold; non-blank comments required if deviating from #1 ranked compliant bid. |
| `CLOSED` (`PENDING_APPROVAL`) | Approve (`POST /api/approvals/{tenderId}/approve`) | `AWARDED` (`AWARDED`) | Owning `BUYER` | Active pending recommendation exists; winning bid is `QUALIFIED`; no existing `ContractAward`; commits `Tender.AWARDED`, bid statuses (`AWARDED`/`REJECTED`), `ApprovalDecision(APPROVED)`, `ContractAward`, and `AuditLog` atomically. |
| `CLOSED` (`PENDING_APPROVAL`) | Reject / Return (`POST /api/approvals/{tenderId}/reject`) | `CLOSED` (`EVALUATING`) | Owning `BUYER` | Active pending recommendation exists; non-blank `comments` required; decision is `RETURNED` (default) or `REJECTED` (`APPROVED` rejected with `400`); unlocks evaluation edits and re-recommendation. |

### 2.2 Re-Evaluation, Ranking, Tie-Breaking & Deviation Rules

1. **Handling Re-Evaluation vs. `uq_bid_evaluation_bid_evaluator`:**
   - `V1__init_schema.sql` enforces `UNIQUE (bid_id, evaluator_id)` on `bid_evaluations`.
   - **`POST /api/evaluations`** creates a `BidEvaluation` row for `(bid_id, evaluator_id)` and sets `bid.status` to `QUALIFIED` or `DISQUALIFIED`. Duplicate `POST` for the same `(bid_id, evaluator_id)` is rejected with `409 Conflict`.
   - **`PUT /api/evaluations/{id}`** updates an existing `BidEvaluation` row while the tender is `CLOSED` and not locked by an active `PENDING_APPROVAL` recommendation (including after a buyer rejects/returns via `POST /api/approvals/{tenderId}/reject`). Every update logs `EVALUATION_UPDATED` with prior and new technical/financial scores and bid status in `audit_logs`.
   - **`DELETE /api/evaluations/{id}`** removes an evaluation while unlocked and resets `bid.status` back to `SUBMITTED` if no evaluations remain on that bid.
2. **Winner Selection, Algorithms & Eligibility (`ScoringStrategyFactory`):**
   - `ScoringCriteria` supports `WEIGHTED_SCORE` (default 60% technical / 40% financial, min technical 50.00), `QCBS` (default 70% technical / 30% financial, min technical 70.00), and `LOWEST_PRICE` (normalizing `lowestAmount * 100 / bidAmount`, min technical 60.00, budget cap enforced).
   - Multi-evaluator scores per bid are averaged (`ProcurementWorkflowSupport.average(...)`), and eligibility requires `bid.status == QUALIFIED`, not `WITHDRAWN`/`DISQUALIFIED`, and `technicalScore >= minimumTechnicalScore`.
   - All non-withdrawn bids on the tender must have at least one evaluation before `POST /api/approvals` can recommend a winner (`409 Conflict` otherwise).
3. **Deterministic Tie-Breaking (`ProcurementWorkflowSupport.rankEvaluatedBids`):**
   - Candidates are sorted deterministically by:
     1. `eligibleForAward` (`true` first)
     2. `totalScore` descending
     3. `bid.amount` ascending
     4. `technicalScore` descending
     5. `bid.submittedAt` ascending (nulls last)
     6. `bid.id` ascending
4. **Justification for Deviations:**
   - Recommending any `QUALIFIED` eligible bid other than rank #1 requires non-blank `comments` on `ApprovalDtos.RecommendRequest` (`400 Bad Request` if blank). Recommending a `DISQUALIFIED` or ineligible bid fails with `409 Conflict`.

---

## 3. Illegal Transitions (Must Be Rejected)

`TenderStateMachine` and service guards reject illegal transitions with `409 Conflict` (or `400 Bad Request` for invalid inputs, `403 Forbidden` for unauthorized actors):

- **Skipping required stages:** `DRAFT -> CLOSED`, `DRAFT -> AWARDED`, `PUBLISHED -> AWARDED`, or recommending/evaluating before `CLOSED` and past `submissionDeadline` (`409 Conflict`).
- **Mutating locked tenders:** `PUT /api/tenders/{id}` or `DELETE /api/tenders/{id}` when `tender.status != DRAFT` -> `409 Conflict`.
- **Reopening or leaving terminal states (`AWARDED`, `CANCELLED`):** `AWARDED -> CANCELLED`, `AWARDED -> CLOSED`, issuing a second `ContractAward`, or any transition out of `CANCELLED` -> `409 Conflict`.
- **Premature closing:** `POST /api/tenders/{id}/close` when `Clock.instant().isBefore(submissionDeadline)` -> `409 Conflict`.
- **Evaluation during pending approval:** `POST`/`PUT`/`DELETE /api/evaluations` while an active `RECOMMENDATION_SUBMITTED` is pending buyer decision -> `409 Conflict` (buyer must reject/return first).
- **Repeat approvals/recommendations:** Recommending when one is already pending, or approving/rejecting when no pending recommendation exists -> `409 Conflict`.

---

## 4. Bid Deadlines, Withdrawal/Resubmission & Sealed-Bid Confidentiality

1. **UTC Time Authority:** All deadline checks compare against injected `Clock.systemUTC()` (`TimeConfig.java`).
2. **Submission Window (`POST /api/bids`):** Allowed only when `tender.status == PUBLISHED` and `now < submissionDeadline`, for an active `SELLER` whose `supplierOrg` is distinct from `tender.buyerOrg`.
3. **Edit & Soft-Withdrawal Window (`PUT /api/bids/{id}`, `DELETE /api/bids/{id}`):** Allowed only for the owning `SELLER` (`supplierOrg`) while `tender.status == PUBLISHED`, `now < submissionDeadline`, and `bid.status == SUBMITTED`. `DELETE /api/bids/{id}` transitions `bid.status` to `BidStatus.WITHDRAWN` rather than deleting the row.
4. **Resubmission & Unique Constraint Reconciliation (`uq_bid_tender_supplier`):**
   - If an active (`SUBMITTED`) bid already exists for `(tender_id, supplier_org_id)`, a second `POST /api/bids` is rejected with `409 Conflict`.
   - If the existing row is `WITHDRAWN` and `tender.status == PUBLISHED` with `now < submissionDeadline`, `BidService.submitBid` reactivates/updates that existing `(tender_id, supplier_org_id)` row (`amount`, `technicalProposal`, `submittedBy`, `status = SUBMITTED`) instead of inserting a duplicate row.
   - After deadline or closing, `WITHDRAWN` bids remain frozen and excluded from opened bid views and evaluations.
5. **Budget Invariant:** `bid.amount > 0` and `bid.amount <= tender.estimatedBudget` (`400 Bad Request` if violated).
6. **Sealed-Bid Opening Barrier:** Before `CLOSED`/`AWARDED` and `now >= submissionDeadline` (including `DRAFT`, `PUBLISHED`, and `CANCELLED` tenders), `GET /api/bids/tender/{tenderId}` and buyer/`ADMIN` `GET /api/bids/{id}` return `403 Forbidden`. Sellers can read only their own `supplierOrg` bids via `GET /api/bids/mine` or `GET /api/bids/{id}`.

---

## 5. Role Restrictions, Security Gates & Ownership Matrix

| Operation / Route | Security Gate (`SecurityConfig` + `@PreAuthorize`) | Anonymous | `BUYER` (Owner Org) | `BUYER` (Other Org) | `SELLER` (Own Bid) | `SELLER` (Other Org) | `ADMIN` |
| --- | --- | :---: | :---: | :---: | :---: | :---: | :---: |
| Self-register (`POST /api/auth/register`) | Public (`BUYER`/`SELLER` only) | Allowed | — | — | — | — | Blocked (`403`) |
| Browse active tenders (`GET /api/tenders`) | Public + `TenderSpecifications` (`PUBLISHED`, `CLOSED`, `AWARDED`) | Allowed | Allowed | Allowed | Allowed | Allowed | Allowed |
| View `DRAFT` / `CANCELLED` detail (`GET /api/tenders/{id}`) | Public + service visibility check | `403` | Allowed | `403` | `403` | `403` | Allowed (`CANCELLED`), `403` (`DRAFT`) |
| Create/edit/delete `DRAFT` (`POST/PUT/DELETE /api/tenders/**`) | `BUYER` | `401` | Allowed | `403` | `403` | `403` | `403` |
| Publish / Close / Cancel tender | `BUYER` | `401` | Allowed | `403` | `403` | `403` | `403` |
| Submit / update / withdraw bid | `SELLER` | `401` | `403` | `403` | Allowed (`now < deadline`) | `403` | `403` |
| View tender bids **before** closing (`GET /api/bids/tender/{id}`) | `BUYER` or `ADMIN` + sealed barrier | `401` | `403` | `403` | `403` (use `/api/bids/mine`) | `403` | `403` |
| View tender bids **after** closing (`CLOSED`/`AWARDED`, post-deadline) | `BUYER` or `ADMIN` | `401` | Allowed (non-withdrawn) | `403` | Own bid only (`/mine` or `/{id}`) | `403` | Allowed (non-withdrawn) |
| Evaluate / update / delete evaluations (`POST/PUT/DELETE /api/evaluations/**`) | `ADMIN` | `401` | `403` | `403` | `403` | `403` | Allowed (`CLOSED`, unlocked) |
| View evaluations & rankings (`GET /api/evaluations/**`) | `ADMIN` or `BUYER` | `401` | Allowed (post-close) | `403` | `403` | `403` | Allowed (post-close) |
| Recommend winner (`POST /api/approvals`) | `ADMIN` | `401` | `403` | `403` | `403` | `403` | Allowed (all active bids evaluated) |
| Approve / reject award (`POST /api/approvals/{tenderId}/approve\|reject`) | `BUYER` | `401` | Allowed | `403` | `403` | `403` | `403` |
| View tender awards (`GET /api/awards/tender/{id}`, `/mine`) | `ADMIN`, `BUYER`, `SELLER` | `401` | Allowed | Allowed (`/tender/{id}`); `/mine` scoped | Allowed (`/tender/{id}`); `/mine` scoped | Allowed (`/tender/{id}`); `/mine` scoped | Allowed |
| View tender audit log (`GET /api/audit/tender/{tenderId}`) | `ADMIN` or `BUYER` | `401` | Allowed | `403` | `403` | `403` | Allowed |
