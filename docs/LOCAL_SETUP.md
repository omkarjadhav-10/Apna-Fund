# Local setup and Bruno runbook

M1 provides the Maven build, HTTPS gateway and isolated PostgreSQL databases. M2 adds Identity. Fund, Financial, Notification and the Android client follow in later slices.

## Workstation

Install JDK 21, Docker with Compose, Node compatible with the selected Expo SDK, Android Studio with an Android emulator, and Bruno. Use the project Maven wrapper. Pin compatible Spring Boot and Cloud versions after verifying Gateway startup. Keep development environment values private.

| Component | Local setting |
|---|---|
| PostgreSQL 17 | localhost:5432, separate volume per working copy |
| Gateway | https://localhost:8080/api/v1 |
| Identity, Fund, Financial, Notification | internal ports 8081, 8082, 8083, 8084 |
| Android emulator | https://10.0.2.2:8080/api/v1 with trusted development certificate |

Mangesh supplies compose.yaml and an example environment with database names and variable names only. Provide local DB runtime and migration credentials, GOOGLE_CLIENT_ID, signing material and mobile API base URL outside Git. Keep FCM off until configured. Create four databases and verify each runtime role is isolated.

## M1 local startup

Set JAVA_HOME to a JDK 21 directory for this terminal. Run from the repository root. The setup script creates private credentials, a checkout-specific Compose project name and a self-signed gateway certificate. Keep .env and .local private. If 5432 is busy, change POSTGRES_PORT in .env before starting.

```powershell
.\infrastructure\setup.ps1
docker compose config --quiet
.\mvnw.cmd verify
docker compose up -d --wait postgres gateway
docker compose exec -T postgres bash /check.sh
curl.exe --retry 20 --retry-all-errors --retry-delay 3 --cacert .local/gateway.pem -fsS https://localhost:8080/actuator/health
```

Allow time for Java startup. Expect eight successful role checks and gateway status UP. Restart the gateway after rebuilding the mounted jar. Use `docker compose stop` to retain data. Initialization runs only on an empty volume. Preserve the project name and credentials across restarts. For a fresh database use a new project name after stopping the old stack. For existing data apply reviewed privilege corrections and rotate passwords in PostgreSQL before updating the corresponding local values.

Each service uses its own database on postgres:5432 inside Compose. For example, Financial uses financial_db with financial_migration for Liquibase and financial_runtime for application traffic. Read the two passwords from FINANCIAL_MIGRATION_PASSWORD and FINANCIAL_RUNTIME_PASSWORD. Apply the same naming convention to Identity, Fund and Notification. Only pass the matching credentials to each service. The gateway uses no database credentials.

## M2 local identity

Run the M1 setup script again on an existing checkout to generate the private Identity TLS and token signing keys. After Maven verify, run `docker compose up -d postgres identity-service gateway`. Wait for both Java services to report startup in `docker compose logs --tail 10 identity-service gateway`. From the repository root run `python infrastructure/check_identity.py` with Python 3.

Compose selects the local profile. For Bruno SignIn, set googleIdToken to local-member, local-admin or local-outsider in a private environment. Their access token subjects are UUIDs ending in 0002, 0003 and 0004 respectively, with preceding digits zero. Fund determines membership and roles. Use a separate Identity database and key material for any non-fixture environment.

POST /api/v1/auth/google takes an idToken. POST /api/v1/auth/refresh takes a refreshToken and returns a new pair. Replace both tokens together. POST /api/v1/auth/logout takes a refreshToken and returns 204. Discard the client tokens on logout. Access tokens expire after ten minutes. Refresh tokens expire after 30 days and can be used once. Keep tokens out of logs and Git.

For M3 and O3, validate RS256 using the public signing certificate, issuer apna-identity and audience apna-api. The subject is the user UUID. Services must verify the token independently. Obtain the effective role from Fund.

## Later sprint startup target

From the monorepo root on Windows, run each long-lived process in its own terminal where needed.

```powershell
docker compose config --quiet
docker compose up -d postgres
.\mvnw.cmd verify
docker compose up -d --build identity-service fund-service financial-service gateway
docker compose ps
Set-Location apps/mobile
npm ci
npx expo run:android
```

Wait for database readiness and successful Liquibase status before loading the [synthetic fixture](../planning/PARALLEL_DEVELOPMENT.md). Check service readiness internally. On later slices include notification-service. Use docker compose stop to preserve records. If a device cannot connect, verify the emulator address, certificate trust and gateway port before retrying.

## Bruno

Open the [collection](../bruno/). Create a **private local** environment. Set baseUrl to the gateway path above, fundId to 00000000-0000-0000-0000-000000000001, paidOn to the fixture date in YYYY-MM-DD, reference to a new synthetic number and submitKey and confirmKey to distinct UUIDs. Keep keys stable for retries.

1. Run SignIn separately for each test identity with googleIdToken. Store accessToken privately as memberToken and adminToken respectively. Skip SignIn when using issued local fixture tokens.
2. Run Funds and Dashboard as member. Check cashPaise equals "0" and duesPaise equals "70000".
3. Submit once. Save paymentId from the response if the runtime variable is unavailable. Repeat with unchanged values and compare IDs.
4. Review as Admin. Check the pending reference before Confirm. Verify a separate member-token copy of Confirm fails with 403 using its own key.
5. Run Confirm twice using the same Admin key. Ledger must contain a single contribution. Rerun Dashboard and check cashPaise "70000" and duesPaise "0". Use fresh keys and a fresh fixture for a new run.

Do not commit environments, tokens, local certificates or bank details.

## M3 local Fund access

Rerun infrastructure/setup.ps1 with JAVA_HOME pointing to JDK 21. Run the Maven wrapper with verify and then `docker compose up -d postgres identity-service fund-service gateway`. After the three Java applications start, run `python -B infrastructure/check_fund.py`. The local Liquibase context seeds Demo Fund, an active member and an admin in fund_db. The local business clock is 2026-12-10 noon IST. JWT validation still uses real time.

Use GET /api/v1/funds with a user bearer through the gateway. The internal GET /internal/v1/funds/{fundId}/access?actorId={actorId}&on=2026-12-10 is only available directly via HTTPS on fund-service:8082 or loopback port 8082. Trust .local/fund-service.pem. Supply Authorization with Bearer followed by FUND_SERVICE_TOKEN and X-Actor-Token with the original raw user access JWT. Financial must derive actorId from that verified user token. Keep both credentials out of logs. A missing or mismatched credential returns 401. Unknown membership returns 404. Stop financial writes on lookup failure.
