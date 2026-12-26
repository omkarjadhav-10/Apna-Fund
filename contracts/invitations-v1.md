# P03 · B1-M3 invitations v1

All paths below are under /api/v1. Authenticate with the Identity bearer. Use independent UUID Idempotency-Key headers for issuing and accepting. A timeout means unknown outcome. Retry the same operation with its original key. No automatic email or external message is sent.

## Issue

POST /funds/{fundId}/invitations as the current Admin of a Setup or Live fund. Body example

```json
{"email":"local-admin@example.invalid","code":"aa97ed56-9c32-4efa-a431-8df217cfd744"}
```

The app generates a fresh random UUID v4 code per invitation, separate from the request key. Keep it in memory for private sharing. Fund stores only hashes of the code and trimmed, lowercase email. 201 returns { "id": "<invitation UUID>", "expiresAt": "<UTC timestamp>" }. Lifetime is seven days from issue. A repeated key with the same details returns the same receipt. A changed request or reused code gives 409. Non-Admin gives 403, inaccessible fund gives 404 and invalid input gives 422.

## Accept

POST /invitations/{code}/accept with no body. The code is a UUID. Never include access tokens in links or log request paths containing codes. Identity binds the verified email digest to the signed subject on issue and refresh. Caller-supplied email, role and actor headers have no authority. Match exact normalized addresses without alias rewriting.

200 returns { "fundId": "<UUID>", "membershipId": "<UUID>", "status": "CATCH_UP_DUE" }. A matching retry returns the original receipt. Different keys cannot consume the same code twice. A linked account cannot join the same fund again. A stranger, unknown code or expired invitation gets 404 NOT_FOUND. An already accepted invitation for the same account under a fresh key gives 409. Ten redemption attempts per actor per minute, then 429. Missing credentials give 401 and unavailable storage gives 503.

GET /funds?includeSetup=true includes the invitee's pending membership as { "id": "<fund UUID>", "name": "Circle", "role": "MEMBER", "status": "CATCH_UP_DUE" }. No email, code, setup data, Live access or effective roster change. Financial catch-up and offline linking are separate tasks.
