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
