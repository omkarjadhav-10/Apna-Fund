# Local setup and Bruno runbook

This package supplies the design, skills, HTTP contract and Bruno requests. The Maven wrapper, Compose configuration, Android project and running APIs are sprint outputs. The commands below are acceptance steps once those files exist.

## Workstation

Install JDK 21, Docker with Compose, Node compatible with the selected Expo SDK, Android Studio with an Android emulator, and Bruno. Use the project Maven wrapper. Pin compatible Spring Boot and Cloud versions after verifying Gateway startup. Keep development environment values private.

| Component | Local setting |
|---|---|
| PostgreSQL 17 | localhost:5432, separate volume per working copy |
| Gateway | https://localhost:8080/api/v1 |
| Identity, Fund, Financial, Notification | internal ports 8081, 8082, 8083, 8084 |
| Android emulator | https://10.0.2.2:8080/api/v1 with trusted development certificate |

Mangesh supplies compose.yaml and an example environment with database names and variable names only. Provide local DB runtime and migration credentials, GOOGLE_CLIENT_ID, signing material and mobile API base URL outside Git. Keep FCM off until configured. Create four databases and verify each runtime role is isolated.

## Startup target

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
