---
name: apna-verify
description: Verify an Apna Fund local feature across Android, Bruno, Spring services and PostgreSQL and prepare a two-developer handoff.
---

Use docs/LOCAL_SETUP.md and docs/TESTING_STRATEGY.md. Check actual build files, running profiles and test identities before starting. Separate contract-only results from application behavior.

1. Run available module tests and Testcontainers. Verify schema from a clean database and previous version where migrations changed. Keep existing local volumes intact.
2. Run the applicable Bruno requests with private variables. For the contribution demo use planning/WEEK_1_PLAN.md. Compare cash, due, operation ID and journal count before submission, while pending, after confirmation and after replay.
3. Use separate Android sessions to verify role changes, offline controls and refreshed balances. Record mock or missing device coverage. Never complete an actual UPI transfer.
4. Return a pass, fail or blocked result per scenario with evidence, regression risk and next owner. Use workflows/handoff.md. A passing HTTP status alone cannot establish financial correctness.
