# P02 · B1-M6 opening review and activation

For a saved Setup, the active creator Admin calls GET /api/v1/funds/{fundId}/opening-member with an Identity bearer. It returns their own membershipId (UUID) and current rosterVersion (integer) as of today in India. Pending memberships cannot participate. Use the Financial opening entry, own review, confirmation, progress and seal routes in financial-bootstrap-v1.json. Replace the complete revision on correction. Never confirm automatically.

POST /api/v1/funds/{fundId}/go-live requires the same bearer and a UUID Idempotency-Key. Example synthetic body

    {"sealId":"00000000-0000-4000-8000-000000000012","openingBatchId":"00000000-0000-4000-8000-000000000013","batchVersion":2,"rosterVersion":1}

Fund verifies Financial's immutable receipt privately against all four fields and the fund, then changes Setup to Live only if the actor and roster remain current. No membership changes. 200 returns {"fundId":"00000000-0000-4000-8000-000000000001","status":"LIVE"}. An identical retry by the same authorized creator returns the original result. A changed request, missing seal or stale version returns 409. Outsiders receive 404. On 503 or timeout check My Funds and retry the identical request and key. No balance or member details appear in the receipt.

Run infrastructure/check-bootstrap.mjs with --live using the local gateway CA. This creates synthetic local funds.
