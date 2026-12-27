# P03 · Offline members v1

All routes use /api/v1 and Identity bearer authentication. Only the current Admin of a Setup or Live fund can list or add offline members or generate a linking invitation.

POST /funds/{fundId}/members/offline with a UUID Idempotency-Key and {"displayName":"Demo person"} returns 201 with {"id":"<membership UUID>","displayName":"Demo person","joinedOn":"2026-12-10","status":"CATCH_UP_DUE"}. The date is today's IST business date. A trimmed name of 1–100 characters is required. Same names are allowed. No account, active roster entry or opening approval is created. Identical retries return the original result. Changed input returns 409. Use the original key after a timeout.

GET /funds/{fundId}/members/offline returns items ordered by display name and ID. Each includes the above fields plus linked (boolean). No email or user identifier is returned. Caller outside fund → 404 NOT_FOUND, ordinary member → 403 FORBIDDEN, invalid name → 422 INVALID_NAME, unavailable store → 503.

Use [the invitation contract](invitations-v1.md) with an additional membershipId on issue to link a particular record. A foreign target is masked with 404. A fresh invitation replaces earlier codes for that membership. An already linked target or duplicate account returns 409. Redeem using the matching verified Google email. The receipt contains the original membershipId and preserved status. Linking changes only account ownership. No balance transfer, consent, activation or roster change is implied.
