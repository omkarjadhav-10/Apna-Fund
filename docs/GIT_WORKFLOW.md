# Git workflow

The documentation branch is docs/apna-fund-mvp. Review it before adoption. Start feature branches from the latest agreed integration commit. Use feat/M3-fund-access or feat/O3-payment-submit. Keep each change reviewable by the other developer.

1. Claim one row in the shared plan. Coordinate edits using [ownership](../planning/PARALLEL_DEVELOPMENT.md).
2. Propose the OpenAPI example and failure fixture first. Agree compatibility before changing shared shapes.
3. Commit migration, service behavior, UI and tests in traceable steps. Use a new Liquibase changeset per change.
4. Review with the other developer. Include story, frame link, contract diff, migration recovery, test results and remaining mocks. Redact all screenshots.
5. Merge additive provider changes before consumers. Remove old fields only after both callers migrate. Rerun the demonstration after integration. Keep deployment out of this milestone.
