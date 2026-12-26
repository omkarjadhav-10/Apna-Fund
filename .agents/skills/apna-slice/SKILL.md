---
name: apna-slice
description: Build one Apna Fund user story end to end through an Expo Android screen, gateway, Spring Boot service and PostgreSQL.
---

Resolve the task in planning and find the corresponding docs/FIGMA_MAPPING.md rows. Read docs/ARCHITECTURE.md and the agreed API example. Define one observable user outcome. If scaffolding is missing, implement only prerequisites for this slice and report remaining dependencies.

1. Write the failing service or device scenario. Establish the expected initial balance and permitted role. Use a fixture only at an unavailable boundary.
2. Add owner-local Liquibase changes, repository constraints, application transaction and HTTP mapping. Apply the accounting workflow for money. Route through the gateway and test outside-fund access.
3. Wire the typed client and localized Android view. Include loading, empty, denied, stale and retry states. Generate one key per intent and reuse it after lost responses. Refresh after mutations.
4. Run the positive and negative cases with the real owner service where available. Complete workflows/handoff.md with frame ID, API, observed state and unverified boundaries.
