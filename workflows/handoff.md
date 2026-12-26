# Feature review

- Task, story, owner and peer
- Figma frame and before/after states
- Branch, changed paths and other developer’s integration point
- Endpoint, authorization, idempotency key scope and error example
- Schema change, rollback or forward correction
- Opening cash, principal, journal delta and closing totals if applicable
- Commands run and observed results by test ID
- Device, profile, mocked services and remaining unverified steps
- Next action, owner and unresolved decision

## M1 · Local foundation · feat/M1-local-foundation

Mangesh owns the root Maven build, gateway and infrastructure. Omkar is the O1/O2 reviewer. This supports P01 [Sign in 5:200](https://www.figma.com/design/W7vAVtwmUEeH2OsNG1w6Zk/Apna-Fund?node-id=5-200) and P05 [Pay 3:96](https://www.figma.com/design/W7vAVtwmUEeH2OsNG1w6Zk/Apna-Fund?node-id=3-96). M1 adds local startup to the documentation baseline. No UI or cash postings.

- Java 21, Maven wrapper verify passed four tests. GET /actuator/health returned 200 UP over local HTTPS. A spoofed actor on GET /api/v1/funds returned 401. Internal Fund access returned 404. The test server used HTTP and the Compose gateway used HTTPS.
- O1 review uses contracts/week1.json 1.0.0 directly. All seven operations matched one route each. Keep the /api/v1 prefix, Bruno keys and fixture UUID suffixes 0001 fund, 0002 member, 0003 Admin. Omkar to confirm Financial HTTPS 8083, Notification 8084 and internal health paths. M2 supplies token validation before protected traffic can pass. M3 supplies Active, outsider 404 and unavailable 503 access cases.
- Compose config and PostgreSQL 17 check.sh passed. Eight own-database connections, forty refused connections and schema privilege checks passed. See [local setup](../docs/LOCAL_SETUP.md) for credentials and volume recovery. O2 owns financial_db changesets. Grant financial_runtime SELECT and INSERT only on ledger_entries. No application tables or privileges seeded.
- No upstream services, device, identity provider or financial fixtures ran. T11 and T12 require O3/O4 and M2/M3. Check zero opening cash, pending 70000 paise, independent confirmation and a single 70000 paise posting on retry. No idempotency key applies to gateway health.

## O3 · Payment submission · feat/O3-payment-submit

Omkar owns Financial. Mangesh reviews the Identity principal and dated Fund lookup. P05 [Pay 3:96](https://www.figma.com/design/W7vAVtwmUEeH2OsNG1w6Zk/Apna-Fund?node-id=3-96), UPI 3:130, Reference 3:153 and Submitted 3:173. Android implementation belongs to O5.

- POST /api/v1/funds/{fundId}/payments preserves the O1 Submit contract. Use one UUID Idempotency-Key per intent. A lost response has unknown commit status. Retry the same fields, actor and key. The effective roster is checked on paidOn before locking the fund. A different actor, route or payload under the same fund and key returns 409 KEY_CONFLICT after authorization. A reused active UPI reference under a new key returns 409 REFERENCE_CONFLICT.
- Under services/financial-service, change o3-01 adds payments and scoped unique indexes. Use the existing seed-local.ps1 for the local demo. The upgrade applied one changeset after O2 and retained one 70000 paise due. Use a forward migration for corrections. Keep stored operation results for retries.
- Run `./mvnw.cmd -f services/financial-service/pom.xml verify` from root with Java 21 and Docker. T11 uses HTTP, disposable PostgreSQL 17, M1 roles, Liquibase and the O1 fixtures. Simultaneous and subsequent submissions returned 201 with the same ID. Changing 70000 to 70001 returned 409. One SUBMITTED row and one operation remained. Cash, principal, reserves, advance, gross settlement, residual and journal delta stayed zero. Dues stayed 70000. The actual payment date is 2026-12-10. No confirmation date exists yet.
- Synthetic bearer identity and loopback M3 HTTP responses are test-only. Checks cover 401, outsider 404, unavailable 503 and invalid inputs 422. The existing gateway suite passed separately. M1 denies protected traffic pending M2. No gateway-to-Financial success, live delegation or device test is claimed.
- For integration, M2 must supply an authenticated UUID principal. M3 must agree service delegation and provide FUND_URL and a private FUND_SERVICE_TOKEN. Configure TLS before connecting the gateway. Financial uses port 8083 on loopback, POSTGRES_PORT and FINANCIAL_RUNTIME_PASSWORD. O4 owns independent review, posting and T12.
