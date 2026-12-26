---
name: apna-ledger
description: Implement or audit Apna Fund payment, loan, settlement or reversal postings and prove their financial invariants in PostgreSQL.
---

Read docs/BUSINESS_RULES.md, docs/DATABASE_DESIGN.md and the relevant acceptance rows. For each operation write a before/after table of cash, outstanding principal, obligations, reserves, advance, gross settlement and residual. Explain differences between payment date and confirmation date.

1. Establish role and effective roster before locking. Require independent authorization. Recheck key, amount, pending state and available balance under the financial fund lock.
2. Append journal and allocations in one transaction. Apply HALF_UP only to interest. Split shares in integer paise with signed residual. Freeze the approval rate. Assert both sides of the reconciliation equation before commit.
3. Test repeated key, changed payload, concurrent distinct keys, rollback, late confirmation and linked reversal against PostgreSQL 17. Check expected row counts as well as totals.
4. If any balance differs, report the smallest counterexample. Never add an unexplained adjustment or update historical journal rows to make a test pass.
