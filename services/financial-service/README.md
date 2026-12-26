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

## O4 · Local confirmation and reads

From the repository root with Docker Desktop and JAVA_HOME set to JDK 21, run the shared setup on a new checkout. On an existing M3 checkout with credentials and certificates already generated, start at the Financial setup step.

```powershell
./infrastructure/setup.ps1
./services/financial-service/setup-local.ps1
./mvnw.cmd verify
./mvnw.cmd -f services/financial-service/pom.xml verify
docker compose up -d --wait postgres
./services/financial-service/seed-local.ps1
docker compose -f compose.yaml -f services/financial-service/compose.local.yaml up -d
```

Use the [Bruno runbook](../../docs/LOCAL_SETUP.md) with fresh synthetic data. The Financial overlay trusts the M3 certificate and adds the Financial certificate to the gateway. It passes runtime credentials only. Never commit .env, the private Bruno environment or .local. Stop the stack with `docker compose -f compose.yaml -f services/financial-service/compose.local.yaml stop`. Restarting preserves confirmations.

For the fixed roster, Financial forwards the verified actor JWT to Fund only for that actor. It keeps the payer role at submission and checks the current reviewer before locking. An Admin cannot confirm their own submission. Vice Admin is required for an Admin payment. Legacy O3 rows lack role snapshots. Only a distinct Admin may review those rows under the single-Admin fixed roster.

The week-one reconciliation supports contributions and excess paid into advances. Allocation applies to outstanding contributions as of paidOn, oldest first. A payment involving outstanding penalties, interest or catch-up requires separate accounting rules and is refused. Future use of advances, income sharing, reversals and mutable rosters require later changesets and transaction logic. Use a forward correction for deployed migrations.
