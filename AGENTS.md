# Apna Fund development guide

Read [PRD](docs/PRD.md), the assigned row in [week one](planning/WEEK_1_PLAN.md) or [backlog](planning/FUTURE_BACKLOG.md), and [parallel ownership](planning/PARALLEL_DEVELOPMENT.md). Use the linked workflow for the current change. Work from repository root. Respect concurrent edits.

- Contract and fixture first, provider and mobile consumer second, integrated evidence last. Use [workflows](workflows/README.md) to choose a skill. Cite the P story, frame, task and T tests in the handoff.
- Keep four Spring services independent. Call via REST. No broker, Redis or cross-service SQL. Lock and reconcile money in Financial only.
- Preserve approval-time rate, actual payment date, effective roster, paise accuracy and independent decisions. Stop the affected transition if the [open policies](docs/BUSINESS_RULES.md) prevent a deterministic outcome.
- Work locally with synthetic data. Keep real transfers, production configuration, external publication and deployment outside feature implementation unless separately requested.
- Report mock boundaries and skipped tests honestly. This branch starts with documentation and test assets. Check which modules exist before running build commands.
