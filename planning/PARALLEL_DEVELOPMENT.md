# Working in parallel

Start each day with a ten-minute contract check. Share the task ID, expected response and one negative fixture. End the day by running yesterday’s flow plus the new step against the same contract.

| Shared surface | Editor | Consumer handshake |
|---|---|---|
| Maven wrapper, root Compose and gateway routes | Mangesh | Omkar supplies port, health endpoint and database name |
| Mobile navigation and token-aware client | Mangesh | Omkar exports Home, Pay, Review and Ledger screens accepting fundId |
| Financial HTTP and Bruno | Omkar | Mangesh reviews auth, currency serialization and error shapes |
| Internal membership access | Mangesh | Omkar tests Active, outsider and unavailable using the same fixtures |
| Rule forms and opening data UI | Mangesh | Omkar implements Financial validation and seal |
| Financial changesets and reports | Omkar | Mangesh reviews cross-fund scope and sums |

For the local fixture use UUIDs ending in 0001 for fund, 0002 for member and 0003 for Admin, with all preceding digits zero. Create a separate outsider. Fix the IST business date through an injected clock. Agree fixture changes in the contract first. Use separate local database volumes per checkout. Avoid simultaneously regenerating client code or editing root build files. On conflict, merge the provider contract first, regenerate consumers, run both suites and rerun the demo.
