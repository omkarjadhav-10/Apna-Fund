# B1 HTTP v1 · Identity

The existing POST /api/v1/auth/google exchange accepts a Google ID token. A verified sign-in updates the account's name and email by Google subject. The local Identity profile accepts only synthetic fixture tokens. Invalid credentials return 401.

GET /api/v1/me requires an Identity access bearer. The user ID comes from the authenticated subject. The response excludes memberships, which My Funds loads from GET /api/v1/funds in parallel. Missing or invalid credentials return 401. The endpoint is read-only.

Example 200 response for the local Member

```json
{"id":"00000000-0000-0000-0000-000000000002","name":"member","email":"local-member@example.invalid"}
```

The name may be empty when Google supplies none. Show these fields only to their owner. Run the checks in infrastructure/b1.mjs with --bru to include the private Bruno example.
