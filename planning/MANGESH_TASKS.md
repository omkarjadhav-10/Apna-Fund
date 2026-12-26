# Mangesh · Local sprint

Own gateway/, infrastructure/, services/identity-service/, services/fund-service/, apps/mobile/src/features/{auth,funds} and mobile shell. Review the other developer’s contract changes. Each ID represents one day with a 2 h baseline and up to 1 h contingency.

| ID | Deliverable | Depends on | Done when |
|---|---|---|---|
| M1 | Parent Maven build, gateway, Compose and four isolated DB roles | None | Gateway health responds. Each runtime login reaches only its own database. |
| M2 | Identity service and test accounts | M1 | Distinct verified subjects receive access tokens. Reject an invalid sign-in. |
| M3 | Fund read service and prepared Live group | M2 | GET /funds and internal access fixture agree. Unknown membership returns 404. |
| M4 | Expo dev build, navigation and sign-in | M1, mock M2 | Open My Funds on emulator. Sign out clears session. |
| M5 | Fund switch and route to Home | M3, M4 | Pass selected ID and typed client to Omkar’s screens. Prevent stale data. |
| M6 | Integrate auth and review permissions | M5, O5 | Member cannot approve own payment. Admin can load pending items. |
| M7 | Second-device demo and setup notes | M6, O6 | Repeat with clean accounts and record limitations. |

If time runs short, follow [the scope cut](WEEK_1_PLAN.md). Continue with [later slices](FUTURE_BACKLOG.md).
