---
name: apna-contract
description: Define or revise Apna Fund REST contracts, Bruno requests and parallel provider-consumer fixtures before implementing a shared endpoint.
---

Read docs/API_SPECIFICATION.md and planning/PARALLEL_DEVELOPMENT.md. Identify the data owner, caller and story. Compare contracts/week1.json with the route. Retain the demo subset for unchanged features and put later operations in a versioned contract.

1. Specify method, path, bearer principal, role, effective date, field types and the successful response. Use decimal strings for paise. Include a realistic failure and masked response.
2. For writes specify key lifecycle, replay result and changed-body conflict. Define whether a timeout represents an unknown commit. Preserve backward compatibility until both clients migrate.
3. Supply a Bruno example and synthetic mock for the other owner. For membership include Active, stranger 404 and unavailable 503. Never share token values.
4. Validate the schema, operation IDs and examples. Report changed files, provider and consumer test IDs and the smallest integration check.
