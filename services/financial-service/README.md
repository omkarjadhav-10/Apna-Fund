# Financial database · O2

Omkar owns these Liquibase changesets. They depend on O1 fixtures and the existing M1 PostgreSQL 17 roles. P04 Home frame 1 shows the charge. P05 Pay and Submitted frames 2–5 consume it later.

## Local development

From the repository root with Docker Desktop running, use the existing local setup once. Choose a free POSTGRES_PORT in the ignored .env if necessary. Keep the checkout-specific Compose project name and volume.

```powershell
./infrastructure/setup.ps1
docker compose up -d --wait postgres
./services/financial-service/seed-local.ps1
docker compose port postgres 5432
python services/financial-service/verify.py
```

The seed script runs Liquibase 4.31.1 as financial_migration against the checkout's Compose financial_db. Only explicit local-demo context enables the fifth changeset. Running it again preserves data. Use financial_runtime for application queries. Do not grant the runtime role migration privileges. Apply forward changesets to correct deployed schemas.

## Opening state in paise

| State | Cash | Principal | Obligations | Reserves | Advance | Gross settlement | Residual | Journal rows |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Before demo seed | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| After seed and replay | 0 | 0 | 70000 | 0 | 0 | 0 | 0 | 0 |

Fund 0001, actor 0002, membership 0012. The December contribution arose on 2026-12-01. The O1 IST payment example uses 2026-12-10. A later independent confirmation records its own audit timestamp while retaining the payment date as the effective date. Nothing has been paid here. Both sides of the opening reconciliation are zero. Unpaid obligations do not contribute cash.

## Evidence and limits

The Python check creates and stops its own disposable instance. It reads O1 seed.json and the Fund access example, exercises the migration with and without local-demo and connects as financial_runtime. It checks duplicate charges, both duplicate key payloads, concurrent distinct keys, linked reversal uniqueness, foreign operations, rejected journal mutations and rollback after a deliberately inconsistent projection.

T11 and T12 have database prerequisites only. O3 must compare the principal, route and digest for a reused key and return the original response or a conflict. O4 must independently authorize, lock, allocate, post and reconcile in one transaction. The test's synthetic entries are rolled back. It does not exercise HTTP, payment timing, real approvals or a production reconciliation implementation.
