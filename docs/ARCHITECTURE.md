# Apna Fund · Local system architecture

Four independently built Spring Boot services and a stateless gateway. One PostgreSQL 17 instance hosts four isolated databases. All service calls use synchronous HTTP REST. No Redis, broker or cloud messaging infrastructure for inter-service communication. FCM is the device push provider. Cloud selection and deployment are deferred.

```mermaid
flowchart TB
    A[Android · Expo] --> G[Spring Cloud Gateway · 8080]
    G --> I[Identity · 8081]
    G --> F[Fund · 8082]
    G --> L[Financial · 8083]
    G --> N[Notification · 8084]
    I --> Google[Google Sign-In]
    L -->|access and roster| F
    F -->|after commit| N
    L -->|after commit| N
    N --> FCM[Firebase Cloud Messaging]
    subgraph PG[PostgreSQL 17]
      D1[(identity_db)]
      D2[(fund_db)]
      D3[(financial_db)]
      D4[(notification_db)]
    end
    I --> D1
    F --> D2
    L --> D3
    N --> D4
```

[Editable diagram](../diagrams/architecture.mmd) · [ERD](../diagrams/database-erd.mmd) · [HTTP contracts](API_SPECIFICATION.md)

## Boundaries and routing

| Target | Gateway routes under /api/v1 | Authoritative data | Owner |
|---|---|---|---|
| Identity | /auth/**, /me profile | Google subject, profile and token sessions | Mangesh |
| Fund | /funds, /invitations/** and fund-scoped members, invitations, vice-admin, handover, recovery | Setup, lifecycle, membership intervals, role history and recovery ballots | Mangesh |
| Financial | Other documented fund-scoped financial endpoints including rules, opening checks, dashboard, loan disputes and statements | All amounts, effective rules, reserves, eligibility facts, balances and journal | Omkar |
| Notification | /devices, /notifications/** | Devices, deduplicated deliveries and inbox | Omkar |

Use explicit route allowlists. Gateway composes GET /me from Identity and GET /funds, exposing partial failure as retriable. For go-live the client first seals an opening check in Financial. Fund verifies that immutable seal via REST before switching to Live. Financial verifies Live status before accepting ordinary activity. Never hold a database lock during a network request.

## Consistency design

1. Authenticate at gateway and service. Financial requests a fresh Fund access snapshot with actor, fund, role, status, membership version and effective roster for the transaction date. Fail closed on timeout. No cross-database foreign keys or joins.
2. For a financial change acquire a short Fund operation permit bound to actor, operation ID and version. Serialize permit acquisition against membership changes in Fund. An open permit prevents conflicting roster or officer changes. Recheck actor and versions on acquisition.
3. In one Financial transaction lock the financial fund row, check idempotency and business constraints, allocate charges, append entries, update projections and check the invariant. Commit the operation result with its key. Return the original result for a matching retry.
4. Release the permit after commit or rollback. If a process dies, reconcile by operation ID. For an unknown outcome, atomically fence that ID in Financial before releasing in Fund so a delayed writer cannot commit. Keep changes blocked during an outage. Test crash and restart before enabling concurrent handover. The week-one fixed roster can omit this protocol while roster writes remain disabled.
5. Catch-up and exit change two databases. Persist the intended transition with the financial result, call Fund synchronously with operation ID and expected version, retain the permit until applied. Show pending synchronization if unavailable. Replay the same transition to completion. Never repeat cash movement. Never let a stale Active state generate fresh dues after a frozen exit.
6. Send notifications after commit through REST. Record delivery status beside the originating operation and retry failed HTTP requests on a bounded local schedule. Notification stores a unique recipient and action key. Failed push cannot roll back a posting. No external queue. This retry pattern is a design proposal.

## Failure behavior

| Fault | Observable result | Recovery |
|---|---|---|
| Access lookup unavailable | 503, no new entry | Retry same intent after recovery |
| Response lost after commit | Unknown status in UI | Reuse key and refresh ledger |
| Two simultaneous approvals | Locked balance recomputed for second caller | Offer allowable smaller amount or reject |
| Clock gap | Missing cycle marker | Replay in IST chronological order with unique keys |
| Invariant mismatch | Rollback, sanitized trace and error | Reconcile inputs before replay |
| FCM unavailable | Committed result visible in app | Retry delivery, record exhausted attempts |

## Implementation baseline

Java 21, Maven wrapper, compatible stable Spring Boot and Spring Cloud Gateway releases pinned together in the parent build after a Java 21 compatibility smoke test. Spring Data JPA/Hibernate, explicit locking SQL where necessary, Liquibase per service, Lombok and MapStruct. Use JUnit 5, Mockito, PostgreSQL Testcontainers and Bruno. Publish reviewed Swagger/OpenAPI contracts before wiring clients.

Android uses TypeScript and React Native with an Expo development build. Organize screens by feature with one typed HTTP client, localized resources and fund-scoped read caches. Keep writes online. A service owns its migrations and can ship without a shared entity library.

## Design records

- Keep cash, loans, dues, advances, exits and reports together so reconciliation runs inside a single transaction.
- Keep profile and membership separate. A global identity has different permissions in each fund.
- Scale and host later. Preserve independent process configuration, health checks and per-database restore procedures. Avoid dependencies on a particular cloud.

[Authentication](../diagrams/authentication-flow.mmd) · [Payments](../diagrams/payment-flow.mmd) · [Loans](../diagrams/loan-flow.mmd) · [Exits](../diagrams/settlement-flow.mmd)
