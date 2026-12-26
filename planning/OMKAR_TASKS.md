# Omkar · Local sprint

Own services/financial-service/, services/notification-service/, apps/mobile/src/features/{home,payments,ledger}, bruno/ and contracts/week1.json. Review the other developer’s contract changes. Each ID represents one day with a 2 h baseline and up to 1 h contingency.

| ID | Deliverable | Depends on | Done when |
|---|---|---|---|
| O1 | Review OpenAPI, Bruno variables and seed IDs | None | Run fixture review with Mangesh. Mock three membership outcomes. |
| O2 | Financial account, operation key, charges and ledger changesets | O1 | Seed one ₹700 due. Runtime cannot update journal. |
| O3 | Submit payment with validation | O2, mocked M3 | Retry returns same ID. Pending leaves cash at zero. |
| O4 | Confirm payment and read ledger | O3 | Single transaction allocates once and verifies cash. Repeat key returns same outcome. |
| O5 | Build Home, Pay and pending review screens | O1, contract mocks | Enter a synthetic reference. Loading and retry states preserve key. |
| O6 | Connect confirmation and ledger UI | O4, O5, M5 | Refresh both sessions to show ₹700 once. |
| O7 | Race test and demo evidence | O6 | Verify T11 and T12 with PostgreSQL and Bruno. Record remaining risks. |

If time runs short, follow [the scope cut](WEEK_1_PLAN.md). Continue with [later slices](FUTURE_BACKLOG.md).
