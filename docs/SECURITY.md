# Trust boundaries and review checklist

- Identity validates Google token issuer, audience, expiration and verified email. Bind by Google subject. Store refresh credentials only in Android secure storage, rotate on use and revoke on logout. Keep access tokens short-lived. Avoid tokens in deep links and logs.
- Use HTTPS and authenticated internal calls. Treat forwarded actor headers as untrusted. Derive the current fund role from membership for every protected request. Check nested resource fund IDs. Return 404 outside the fund.
- Expose UPI references only to the payer and assigned reviewer. Return only a masked suffix to others. Omit phone, email and unrestricted reference values from exports, notifications, traces and cached lists. Store invitation code hashes and expiry. Rate-limit login and redemption.
- A fund role grants no database access. Each service has distinct credentials. Migration role owns DDL. Runtime ledger role can select and insert only. Capture actor, reason, effective date, recording time, review and operation ID in local audit history. Redact sensitive fields before audit serialization.
- Scope protected read caches to user and fund. Clear on logout, revocation or identity change. Display last synchronization time and disable writes offline. Refresh permissions before exposing a new fund.
- Keep Google client configuration, FCM service credentials, local .env files and Bruno secrets out of Git. Use fabricated fixtures only. Back up daily before pilot use and verify restoration in isolation. Defer production access policies, retention and public distribution review until planning deployment.

Review against T11, T12, T15, T16, T19, T23 and T26 in [testing](TESTING_STRATEGY.md).
