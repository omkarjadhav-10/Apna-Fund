# P02 · B1-M2 · Fund setup v1

Fund owns the authenticated creation request. Financial owns effective rule versions, accounts and all money. This step stores only the original setup instructions. No transfer, activation or account bootstrap occurs.

POST /api/v1/funds with an Identity bearer, application/json and a UUID Idempotency-Key. Use [the example](setup-v1.json). The creator is the Setup Admin. Name is 1–100 nonblank characters after trimming. The real startDate is YYYY-MM-DD through today in India. The first contribution period starts in that month. Each later month must increase strictly and ends the prior period. End the history in or before the current month. Amounts are canonical unsigned decimal paise strings through signed 64-bit maximum. Contribution must be positive. Monthly interest is integer basis points. Loan months are positive, deadline is 1–31, grace days and interest are nonnegative. Use null for an uncapped penalty. Fields match Financial bootstrap v1.

201 returns { "id": "<uuid>", "name": "Sahyadri Circle", "role": "ADMIN", "setup": <original request> }. Reuse the exact key and body after an unknown outcome. Same actor and key with changed valid content returns 409 KEY_CONFLICT. Replaying after loss of access returns 404 NOT_FOUND. A different user has an independent key namespace. Missing authentication gives 401, invalid input such as reversed periods gives 422 INVALID_SETUP and database unavailability gives 503. Errors omit contacts.

GET /api/v1/funds?includeSetup=true adds owned Setup drafts to the existing items array, with the same shape as the POST response. The default list and all Live summaries remain unchanged. A Setup fund is never selectable as Live. No internal access route is exposed.
