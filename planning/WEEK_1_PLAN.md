# Seven-day local demonstration

Two backend developers × 2–3 hours × seven days gives 28–42 person-hours. This is a timebox. Aim for one Android contribution from entry through verification. Reserve the optional hour each day for integration, emulator setup and review.

| Day | [Mangesh](MANGESH_TASKS.md) | [Omkar](OMKAR_TASKS.md) | Shared checkpoint |
|---|---|---|---|
| 1 | M1 Parent Maven build, gateway, Compose and four isolated DB roles | O1 Review OpenAPI, Bruno variables and seed IDs | Freeze demo contract |
| 2 | M2 Identity service and test accounts | O2 Financial account, operation key, charges and ledger changesets | Agree subject and fund IDs |
| 3 | M3 Fund read service and prepared Live group | O3 Submit payment with validation | Swap mock lookup for HTTP |
| 4 | M4 Expo dev build, navigation and sign-in | O4 Confirm payment and read ledger | Run Bruno through gateway |
| 5 | M5 Fund switch and route to Home | O5 Build Home, Pay and pending review screens | Connect Android screens |
| 6 | M6 Integrate auth and review permissions | O6 Connect confirmation and ledger UI | Run two sessions |
| 7 | M7 Second-device demo and setup notes | O7 Race test and demo evidence | Replay after restart |

## Scope cut

Use a prepared Live group and fixed roster. Seed one outstanding contribution. This exercises real PostgreSQL writes and a read-only membership lookup. Keep fund creation, enrollment, automated monthly charges, notifications and real payment-app handoff for the next slices. If Google configuration is unavailable, isolate synthetic identities in a local-only test profile and label authentication unverified. Keep role checks active. If time is short, perform reviewer action in Bruno and mark the missing Android step incomplete. Never waive reconciliation or duplicate protection.

## Demo script

1. Open two sessions as a member and Admin. Verify zero cash and ₹700 outstanding for the member.
2. Submit a synthetic UPI reference. Observe SUBMITTED and zero cash. Refresh, then repeat the request with the same key.
3. Check self-confirmation fails. Admin checks the synthetic fixture, confirms once and retries the identical decision.
4. Refresh both screens. Assert one contribution of 70000 paise, zero remaining member dues and ₹700 total. Restart services without resetting PostgreSQL and repeat reads.
5. Record build, trace IDs, observed amounts and any mocked boundaries. No real funds change hands.
