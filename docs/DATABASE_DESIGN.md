# PostgreSQL 17 · Logical data design

[Relationship diagram](../diagrams/database-erd.mmd). UUID primary keys, timestamptz audit times, date for IST business dates, integer basis points, BIGINT paise. Each service has separate migration and runtime roles. Revoke cross-database CONNECT and schema privileges. Run Liquibase independently with Hibernate schema validation.

## Ownership

| Database | Tables |
|---|---|
| identity_db | users, sessions |
| fund_db | funds, memberships, invitations, role_history, membership_periods, operation_permits, recovery_cases, votes |
| financial_db | fund_accounts, fund_rules, charges, payments, payment_allocations, waivers, loans, income_shares, adjustments, exits, ledger_entries, opening_batches, opening_members, disputes, dispute_votes, operations, job_runs |
| notification_db | devices, notifications, delivery_attempts |

Audit tables are local to each service. External identifiers are opaque. Only enforce foreign keys inside one database. Use composite (fund_id, id) references on scoped parent rows to prevent accidental cross-fund relationships.

## Core columns

Scope business records by fund_id. Sessions, devices and global identity records are user-scoped. All amounts are whole paise in `BIGINT`. All tables have `id` and `created_at`.

| Table | Main columns |
|---|---|
| `users` | google_sub (unique), email, name, phone (optional) |
| `funds` | name, start_date, status, upi_id |
| `memberships` | user_id (empty for offline members), display_name, role, status, joined_on, active_from, exited_on, borrowing_restricted (Financial projection only) |
| `invitations` | membership_id, email, code_hash, expires_at, accepted_at |
| `fund_rules` | effective_from, contribution, interest_rate_bps, loan_limit, max_loan_months, deadline_day, grace_days, penalty_per_day, penalty_monthly_cap |
| `charges` | membership_id, type, cycle_month, charge_date, loan_id, amount, paid_amount, waived_amount, status |
| `payments` | membership_id, purpose, loan_id, method, amount, upi_ref, paid_on, status, recorded_by, confirmed_by, confirmed_at, idempotency_key |
| `payment_allocations` | payment_id, charge_id, loan_id, amount, kind |
| `waivers` | charge_id, amount, reason, requested_by, approved_by |
| `loans` | membership_id, requested_amount, approved_amount, outstanding, interest_rate_bps, rule_version_id, reason, status, decided_by, reserved_until, disbursed_on, due_on, receipt_status |
| `income_shares` | membership_id, ledger_entry_id, amount (negative for expenses and write-offs) |
| `adjustments` | type, category, amount, entry_date, description, status, recorded_by, confirmed_by |
| `exits` | membership_id, contributions, income_share, deductions, advance_refund, net_amount, status, frozen_on, settled_on |
| `ledger_entries` | entry_type, direction, amount, membership_id, source_type, source_id, effective_date, is_opening, reverses_id |
| `role_history` | membership_id, role, from_date, to_date, handover_amount |
| `notifications` | user_id, type, payload, read_at |
| `audit_log` | actor_id, action, entity_type, entity_id, before, after |

**Constraints that matter**
- `charges`: unique contribution per member and month; unique interest per loan and month; unique penalty per member and day.
- `payments`: unique `(fund_id, upi_ref)` where the status is not Rejected; unique `(fund_id, idempotency_key)`.
- `memberships`: one current Admin and at most one current Vice Admin per fund.
- `ledger_entries`: the application's database user has insert and read access only.

**Values**
- Charge types: `CONTRIBUTION`, `INTEREST`, `PENALTY`, `CATCH_UP`
- Ledger types: `CONTRIBUTION`, `INTEREST`, `PENALTY`, `OTHER_INCOME`, `ADVANCE_IN`, `ADVANCE_USED`, `ADVANCE_REFUND`, `LOAN_OUT`, `PRINCIPAL_IN`, `EXPENSE`, `WRITE_OFF`, `SETTLEMENT`, `OPENING`, `REVERSAL`

## Additional columns and constraints

| Entity | Fields and checks |
|---|---|
| sessions, devices | user_id, expiration, revoked_at, hashed refresh identifier or protected device token |
| membership_periods | membership_id, active_from, active_until, version. No overlapping periods. |
| operation_permits | operation_id unique, actor_id, roster_version, state, acquired_at. Index open permits per fund. |
| recovery_cases, disputes | subject_id, opened_by, electorate_version, state, resolution, resolved_at, reason |
| votes, dispute_votes | case_id, voter_membership_id, decision. Unique per case and voter. |
| fund_accounts | fund_id unique, opening_net, cash, outstanding_principal, reserved, waiting_exits, residual, version. Lock FOR UPDATE before cash changes. |
| opening_batches, opening_members | cutoff, version, cash, imported totals, difference, sealed_at, per-member components and confirmation. Bind imported loans to batch. |
| fund_rules | effective_from month unique per fund, version, import end month. Keep historical periods contiguous. |
| operations | actor_id, route, request_digest, key, response, transition_status, delivery_status. Unique fund and key. |
| job_runs | job_name, date, state, last_success. Unique per fund, job and business date. |
| delivery_attempts | notification_id, attempt_number, next_attempt_at, outcome. Unique attempt and recipient dedupe key. |

Store borrowing restrictions on a financial member record keyed by fund and membership. Remaining advances derive from allocations and refunds. Keep approval rate immutable. Index ledger by (fund_id, effective_date, id), payments by (fund_id, status, created_at), loans by (fund_id, membership_id, status), exits by (fund_id, status, frozen_on, id). Require positive money amounts with explicit direction. Reject duplicate reversal targets.

## Migration order

1. Identity and Fund create principals, scoped uniqueness and history. Financial creates accounts, rule versions and charges. Notification creates devices.
2. Add payment references, allocations, journal, operation dedupe and runtime grants. Verify rollback on an unbalanced synthetic entry.
3. Add loans, income distribution, exits, approvals and opening data. Test upgrades from the previous schema and a clean install.
4. Rebuild projections from journal in isolation and compare paise before switching reads. Never rewrite a deployed changeset.
