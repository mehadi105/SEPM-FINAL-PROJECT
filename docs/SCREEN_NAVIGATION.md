# TenderHaat screen navigation

## Current Day 1 shell

The static Spring Boot interface is served from `/`. The header navigation and the
workspace preview links switch between four client-side views:

| View | What is visible now | Integration still required |
| --- | --- | --- |
| Overview | Product introduction and Buyer, Seller, and Admin entry points. No tender records or activity metrics are fabricated. | Public tender summaries and live platform information, once their APIs are available. |
| Buyer | Procurement workflow outline and an empty workspace state. Tender creation is visibly unavailable. | Authentication, buyer-authorized tender listing/details, draft creation, and tender lifecycle actions. |
| Seller | Empty public-opportunity state and a confidentiality reminder. Search and submission actions are visibly unavailable. | Public tender discovery, seller authentication, own-bid status, and deadline/state-validated bid submission. |
| Admin | Evaluation workflow outline and an empty committee workspace. Evaluation actions are visibly unavailable. | Administrator authentication, closed-bid evaluation queue, evaluation, recommendation, and authorization-checked decisions. |

The Log in and Register controls are disabled placeholders. No forms, simulated
results, test accounts, or successful procurement actions are presented. Selecting
a Buyer, Seller, or Admin view is only a way to preview the layout: it does not
authenticate a user, grant a role, or enforce authorization.

## Navigation and accessibility

- Header navigation buttons switch views without a page reload.
- The selected header item exposes `aria-current="page"`; view changes are
  announced through a polite live region and focus moves to the destination heading.
- A skip-to-content link, visible keyboard focus, semantic headings, and responsive
  layouts support keyboard and small-screen use.
- Disabled controls communicate that dependent services are not yet integrated.

## API and security boundary

No API requests are made by this Day 1 interface. The supplied
`TenderHaat_Team_Starter_Pack.zip` contains assignment and handoff documents, but
not the referenced `TenderHaat_Complete_Project.zip`; therefore no existing UI,
route names, or endpoint contract could be verified against that source.

Future integrations must use the backend's confirmed API contract rather than
assuming routes from these screen descriptions. In particular:

- The backend must enforce identity, role, ownership, tender state, and deadlines;
  hiding or disabling a frontend control is not authorization.
- Bid confidentiality and evaluation access must be enforced by server-side
  authorization, not by client-side view selection.
- Login, registration, authenticated navigation, API error handling, and real
  tender/bid data are intentionally deferred until their backend APIs are ready
  and Day 2 is approved.
