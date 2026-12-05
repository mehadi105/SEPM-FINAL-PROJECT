# TenderHaat 5-minute demo click-through

## Rehearsal setup

- Run the app at `http://localhost:8080/` with PostgreSQL and Flyway enabled.
- Register a Buyer and two Seller accounts with distinct organization names, then sign in once to verify each account. Registration is intentionally listed as setup because switching accounts and entering credentials would otherwise dominate a five-minute demo.
- Confirm the bootstrap Admin from `.env` can sign in. Do not show credentials on screen.
- Use a disposable demo database. Have the Buyer create and publish a tender with a deadline about two minutes after the demo starts. Use a budget of `100000`, and keep both bids below that amount.
- Prepare both Seller proposals (at least 10 characters) and the score values below. The run is a fast-paced target; the deadline is enforced by the server, so allow extra time if the tender is not yet due.

## Five-minute run

| Time | Account and clicks | What to call out |
| --- | --- | --- |
| 0:00–0:40 | Buyer: log in, open **Create tender**, enter a short title/description, budget, and future deadline, then **Create draft**. Open the draft and choose **Publish**. | Draft and published states are explicit; the tender is owned by this Buyer organization. |
| 0:40–1:35 | Seller A: log in, refresh **Open tenders**, open the tender, submit a sealed bid (for example `82000`). Log out. Seller B: log in and submit a different bid (for example `76000`). | Each supplier submits only for its own organization. In **My bids**, each seller can see only its own amount and proposal; neither proposal is exposed to the other seller while the tender is open. |
| 1:35–2:05 | Return to the Seller B view while the deadline is still open; refresh **My bids** and **Open tenders**. Do not attempt to open the Admin evaluation queue yet. | Bid details are private before close. A premature close/evaluation should remain unavailable; do not imply an early close succeeded. |
| 2:05–3:20 | Once the deadline has passed, owning Buyer: log in, open **My tenders**, and choose **Close**. Admin: log in, refresh **Eligible for evaluation**, open the tender, score both bids (e.g. technical `88` / `90`, financial `80` / `95`, both qualified), and submit a weighted-score recommendation. | In the current API, only the owning Buyer can close a tender; Admin evaluates after closure and deadline. Opened bid details are available only after the backend confirms both conditions. |
| 3:20–4:20 | Buyer: log in, open **Recommendations & awards**, review the recommendation, and choose **Return for re-evaluation**. Admin: update a score if needed and submit a new recommendation. Buyer: refresh and **Approve and award** the final recommendation. | Show the return path and the final award as separate decisions; verify the awarded-contract card appears. |
| 4:20–5:00 | Winning Seller: log in, refresh **My bids**, choose **View tender award result**, and confirm the result loads. Repeat with the other Seller to show its non-winning result. | The seller-facing result is readable and matches the final award; no internal evaluation controls are exposed. |

If the deadline has not elapsed by the close/evaluation segment, pause on the public tender/status view until it does. Never alter the application clock or claim the server accepted an early close.

## Screenshot checklist

Capture clean browser screenshots at 100% zoom with no credentials visible:

1. Public overview.
2. Buyer draft and published tender states.
3. Seller A's own bid while the tender remains open.
4. Seller B's own bid while the tender remains open (capture separately; do not expose one organization's proposal in the other's view).
5. Admin's post-deadline bid comparison and ranking.
6. Buyer return/recommendation and final awarded-contract view.
7. Seller award result for the winner and the other supplier.

Save them under `docs/demo-screenshots/` using names such as `01-overview.png` through `07-seller-results.png`. Do not capture or include real passwords, tokens, or unrelated browser tabs.

## Walkthrough status

This script is a rehearsal aid, not evidence that the walkthrough passed. Screenshots and UI observations must be added after a successful run against a live local PostgreSQL-backed app.
