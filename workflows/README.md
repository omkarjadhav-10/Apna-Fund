# End-to-end development workflows

Use these from the repository root. Invoke the corresponding repository skill in Codex or follow its linked instructions manually. They describe local work without triggering hosted automation.

| Stage | Example request | Expected output |
|---|---|---|
| 1 | `$apna-contract Prepare O3 with M3 access fixtures` | [Contract workflow](../.agents/skills/apna-contract/SKILL.md) · request, response, errors, provider and consumer |
| 2 | `$apna-slice Implement P05 from Pay to Submitted for O3 and O5` | [Feature workflow](../.agents/skills/apna-slice/SKILL.md) · working Android path and API |
| 3 | `$apna-ledger Review O4 against T11 and T12` | [Accounting workflow](../.agents/skills/apna-ledger/SKILL.md) · balance proof, duplicate and rollback tests |
| 4 | `$apna-verify Run the week-one contribution demo locally` | [Verification workflow](../.agents/skills/apna-verify/SKILL.md) · integration results and gaps |

## Handoff between Mangesh and Omkar

Mangesh connects the membership fixture to Fund and supplies the typed client. Omkar can implement the submission against the fixture while Mangesh wires the real endpoint. Replace the fixture with the actual client before declaring the integration verified. Review the other developer’s negative example. If the contract changes, update the fixture and rerun both consumers.

Use [this handoff](handoff.md) for each slice. Start with the smallest failing test when a check fails. Repeat just that step and then the entire scenario. Stop before a live transfer or external deployment.
