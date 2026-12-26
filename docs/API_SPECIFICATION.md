# HTTP contracts

[Week-one OpenAPI](../contracts/week1.json) defines the executable demo subset. The remaining catalog describes the target MVP. All calls are synchronous. The gateway routes by [service ownership](ARCHITECTURE.md).

Base path `/api/v1`. Paths marked † start with `/funds/{fundId}`.

| Method and path | Who | Purpose |
|---|---|---|
| `POST /auth/google` | Anyone | Verify the Google ID token and issue app tokens |
| `POST /auth/refresh`, `POST /auth/logout` | User | Session handling |
| `GET /me` | User | Profile and memberships |
| `POST /funds`, `GET /funds` | User | Create a fund, list my funds |
| `POST /invitations/{code}/accept` | Invited user | Join |
| `GET /dashboard` † | All | Balances, my dues, this month's status |
| `GET /rules`, `POST /rules` † | All / Admin | View rules, add a version |
| `GET /members`, `GET /members/{id}` † | All | List and detail |
| `POST /members/offline` † | Admin | Add an offline member |
| `POST /invitations` † | Admin | Invite a new or offline member |
| `PUT /vice-admin` † | Admin | Choose the Vice Admin |
| `POST /handover`, `POST /handover/accept` † | Admin / new Admin | Transfer the role |
| `GET /charges?month=` † | All | Dues for everyone |
| `POST /charges/{id}/waive` † | Admin or Vice Admin | Waive with a reason |
| `GET /payments`, `POST /payments` † | All | List, or submit a UPI or cash payment |
| `POST /payments/{id}/confirm`, `/reject`, `/dispute` † | See Section 5 | Decide a payment |
| `GET /loans`, `POST /loans` † | All | List, or request a loan |
| `POST /loans/{id}/approve`, `/reject` † | Admin or Vice Admin | Decide a request |
| `POST /loans/{id}/disburse` † | Admin | Record money sent |
| `POST /loans/{id}/confirm-receipt`, `/dispute-receipt` † | Borrower or Vice Admin for Admin loan | Confirm or dispute money received |
| `POST /members/{id}/lift-restriction` † | Admin or Vice Admin | Allow borrowing again |
| `GET /adjustments`, `POST /adjustments` † | All / Admin | Expenses, income, special settlements |
| `POST /adjustments/{id}/confirm`, `/reject` † | Vice Admin | Second approval |
| `POST /exits`, `POST /exits/{id}/settle` † | Member / Admin | Leave the fund |
| `GET /ledger`, `POST /ledger/{id}/reverse` † | All / Admin | History and corrections |
| `GET /reports/statement?from=&to=` † | All | Meeting statement as PDF |
| `POST /opening-balances`, `POST /opening-balances/{id}/confirm` † | Admin / member | Migration |
| `POST /go-live` † | Admin | Finish Setup |

**API rules**
- The server checks membership and role on every request. A person outside the fund gets `404`, so the fund's existence is not revealed.
- Requests that record money need an `Idempotency-Key` header, so a double tap or retry cannot create two entries.
- Actions that use cash lock the fund row, so two approvals cannot use the same money.

**Scheduled jobs (India time)**

| Job | When |
|---|---|
| Create contributions and interest, apply advances | 1st of the month, 00:05 |
| Add penalties | Daily |
| Mark loans Overdue, expire reservations | Daily |
| Send reminders for dues and pending confirmations | Daily |

Each job must be safe to run twice, and must catch up on missed days.

## Additional routes under /api/v1

| Method and path | Rule |
|---|---|
| GET /notifications, POST /notifications/{id}/read, PUT /devices | Current user only |
| GET /funds/{fundId}/ledger/{id} | Member with masked fields |
| POST /funds/{fundId}/exits/{id}/accept or /cancel | Independent review on acceptance, no cancellation after payment |
| POST /funds/{fundId}/loans/{id}/disputes/{caseId}/resolve or /votes | Vice Admin or eligible majority when conflicted |
| POST /funds/{fundId}/recovery, POST /funds/{fundId}/recovery/{id}/votes | Vice Admin opens, active members vote once |
| POST /funds/{fundId}/ledger/{id}/reverse/confirm | Independent review where required |
| POST /funds/{fundId}/opening-balances/{id}/seal | Balanced and fully confirmed batch only |

## Shared conventions

Bearer access token. ISO dates and UTC timestamps. UUIDs for identifiers. Serialize monetary values as decimal strings in paise to avoid JavaScript precision loss. Lists return items and optional nextCursor in stable date and ID order. Use 201 for creation, 200 for actions, 401 for absent authentication, 403 for forbidden roles, 404 for inaccessible funds, 409 for conflicting state or key reuse, 422 for validation and 503 for unavailable dependencies. Errors carry code, message and traceId. Example 409 body:

```json
{"code":"ALREADY_DECIDED","message":"Refresh this payment before continuing.","traceId":"demo-17"}
```

## Internal REST contracts

- GET /internal/v1/funds/{fundId}/access?actorId=…&on=… returns membershipId, role, status, fundStatus, rosterVersion and permitted effective roster. Validate the delegated actor. Exclude contact details.
- POST /internal/v1/funds/{fundId}/permits with operationId, expectedVersion and actorId returns permitId or 409. POST /permits/{id}/complete relative to the same fund carries an optional membership transition. GET /internal/v1/operations/{id} reads financial outcome. POST /internal/v1/operations/{id}/fence serializes abandonment against commit.
- POST /internal/v1/notifications with operationId, recipientId, fundId, template and resourceId returns the same notification ID on retry. Never include sensitive payment details.
- Internal endpoints require service identity and stay off public gateway routes. Bound connection and response timeouts. Only retry mutations with the original key and identical body.
