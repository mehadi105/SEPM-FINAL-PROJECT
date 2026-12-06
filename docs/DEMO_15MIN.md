# TenderHaat 15-minute presentation and demo

## Before the session

Use a disposable PostgreSQL database and confirm the application health endpoint is `UP`. Prepare one Buyer, two Sellers in distinct organizations, and the bootstrapped Admin. Keep credentials and JWTs off screen. Have one **open** tender with a future deadline and one **closed** tender with two evaluated bids and a pending recommendation; the second tender prevents a live deadline from delaying the presentation. Rehearse the full path using [the five-minute click-through](DEMO_CLICK_THROUGH_5MIN.md). Open the TenderHaat Grafana dashboard through the VPS SSH tunnel, and keep the GitHub Actions run and Render health URL ready if those services are configured.

## Presentation schedule

| Time | Presenter and screen | Demonstration or talking points |
| --- | --- | --- |
| 0:00–1:30 | Team lead: title and problem | Explain the Buyer, Seller, and Admin roles and the tender-to-award lifecycle. State that bids are sealed until the deadline and closure. |
| 1:30–3:00 | Architecture diagram in `README.md` | Walk through Spring Security/JWT, controllers, services, JPA/Flyway/PostgreSQL, and the six patterns. Show the ER diagram and its user-role join table. |
| 3:00–5:00 | Buyer UI | Create a draft tender, show draft-only editing, then publish. Show the public tender listing and organization ownership. |
| 5:00–7:00 | Seller UI | Submit bids as two separate Seller organizations. Show that each Seller sees its own proposal only. Use separate browser profiles or sign out fully between accounts. |
| 7:00–8:00 | Security gate | Attempt to inspect open-tender bids as Buyer or Admin; explain the `403` response. Do not claim early closing is supported. |
| 8:00–10:30 | Admin UI on prepared closed tender | Show post-deadline bids, technical and financial scores, ranking algorithms, and the recommendation. Explain State, Chain of Responsibility, Strategy, and Factory in the corresponding action. |
| 10:30–12:00 | Buyer and Seller UI | Show the pending recommendation, approve it, and display the award to the winning and non-winning Sellers. Mention the transaction and audit log. |
| 12:00–13:15 | GitHub and deployments | Show a reviewed PR into `develop`, the release PR into `main`, and the passing test and Docker jobs. Open the live VPS URL. If Render was separately enabled and verified, show its deploy job and health endpoint. |
| 13:15–14:15 | Grafana dashboard | Show scrape health `1`, request rate, response time, JVM memory, and uptime. Generate a few public tender requests if the graphs are empty. |
| 14:15–15:00 | Test evidence and wrap-up | Show the CI test summary, mention PostgreSQL-backed integration tests, and invite questions. |

## Rehearsal checks

1. Both Sellers are in different organizations, and neither can view the other's bid before closure.
2. The prepared closed tender's deadline is in the past, has two bids, and is ready for the Admin/Buyer path.
3. The Buyer and Seller browser sessions are distinct; no credentials appear in screenshots or screen sharing.
4. The GitHub workflow shows `test` and `docker` success for the release. Present Render automation only if its opt-in variable is enabled and its deploy job succeeded.
5. The VPS health endpoint returns `UP` and Grafana's scrape health is `1`. If Render is used, its submitted URL also returns `UP`.

If an external service is unavailable, state that it was not verified and show the configuration and CI evidence rather than claiming a live deployment.
