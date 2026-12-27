# B1-M5 · Prepare opening balances

POST /api/v1/funds/{fundId}/prepare-opening as the active creator Admin of a saved Setup fund. Send an Identity bearer and an empty object. This is a singleton action per fund. Fund assigns and persists the private UUID idempotency key and roster version before making any network call. No credentials or actor, roster or money fields come from the client body. The API can be retried across restarts without keeping a key on the phone.

Fund authenticates the caller and delegates the verified raw JWT plus its own dedicated service credential to [Financial bootstrap](bootstrap-bruno/11-BootstrapSavedSetup.bru). Financial checks the actor and phase via the private access snapshot and fetches the saved rules by ID. Transactions and balances stay in Financial.

201 returns the original receipt, including fundId, accountId, openingBatchId, batchVersion 1 and cashPaise and outstandingPrincipalPaise both "0". The receipt describes creation only. Read GET /api/v1/funds/{fundId}/opening-balances for current progress using [Financial v1](financial-bootstrap-v1.json). DRAFT is not an approval or activation. No internal route is exposed by Gateway.

401 requires a new session. Missing, inaccessible and Live funds give 404. A stale or conflicting operation gives 409. Invalid setup gives 422. On timeout or 503 the outcome is unknown. Check progress before retrying the same fund. Never clear the saved Setup or recreate the account.

## Local verification

Run services/financial-service/setup-local.ps1 from the repository root after infrastructure/setup.ps1, even for an existing checkout. Restart Fund and Financial with the Financial compose overlay after building both jars and applying Financial migrations. The ignored .env holds a dedicated FINANCIAL_BOOTSTRAP_TOKEN shared only by these two services. Fund trusts the local Financial certificate. Without configuration, preparation fails closed.

In PowerShell, set `$env:NODE_EXTRA_CA_CERTS=(Resolve-Path .local/gateway.pem).Path` and run `node infrastructure/check-bootstrap.mjs --bru` with the local Bruno CLI installed. Each run saves two synthetic funds and checks replay, draft recovery, separation and access through the gateway. Omit --bru to run just the HTTP checks.
