# Verification plan

Run pure rules with JUnit 5, injected IST Clock and Mockito service doubles. Run Liquibase, locks, role grants and unique constraints on PostgreSQL 17 Testcontainers. Use Bruno against the gateway, then two Android sessions with distinct identities. Capture test IDs, build SHA and sanitized evidence. These are acceptance targets.

| # | Scenario | Expected result |
|---|---|---|
| T1 | 20 members pay ₹700, then ₹10,000 is lent | Cash ₹4,000, on loan ₹10,000, total fund ₹14,000. On the next 1st, the borrower owes ₹800 |
| T2 | Contribution ₹500. ₹10,000 at 1% disbursed 12 March, ₹4,000 repaid 5 April | Interest ₹100 on 1 April and ₹60 on 1 May. May dues ₹560 |
| T3 | Fund starts in January at ₹500, member joins in March | Catch-up ₹1,500 |
| T4 | Deadline 15th, no grace, ₹50 a day, dues of ₹560 paid on the 20th | Penalty ₹250, total ₹810 |
| T5 | ₹10,000 at 1% disbursed 2 January, fully repaid 30 January | One month's interest: ₹100 |
| T6 | Older ₹10,000 loan fully repaid 31 May, confirmed 2 June | The ₹100 charged on 1 June is reversed |
| T7 | ₹100 interest received, 19 active members | ₹5.26 each, 6 paise undistributed |
| T8 | ₹10,000 available, requests of ₹7,000 and ₹8,000 | Approvals of ₹7,000 and ₹3,000 succeed. Any further approval fails |
| T9 | Leaving member paid ₹5,000, income share ₹180, owes ₹100 penalty and ₹500 contribution | Settlement ₹5,080 |
| T10 | Special settlement: share ₹5,000, loan ₹10,000, 19 members remain | ₹5,000 set against the loan, ₹5,000 written off, ₹263.15 each, 15 paise undistributed |

T1 assumes a 1% monthly rate and one borrower. T8 assumes the second reviewer accepts a reduced approval. T10 records a negative residual.

## Additional checks

| Test | Exercise | Expected |
|---|---|---|
| T11 | Submit as member, retry same key, change amount under same key | Same ID then 409. No cash before independent review. |
| T12 | Confirm ₹700 twice, then replay from a different fund | Cash 70000 paise once. Foreign request 404. |
| T13 | Approve at 1%, change to 2% before disbursement | Existing ₹10,000 loan owes ₹100, newly approved one ₹200. |
| T14 | ₹1,001 at 1.25%, ₹1 at 0.5% | 1251 paise and 1 paisa. |
| T15 | Dispute Vice Admin receipt | Cash remains reduced. Continue interest. Vice Admin cannot decide. |
| T16 | Recovery with 7 active members | 5 votes insufficient. 6 reach threshold. Duplicate vote has no effect. |
| T17 | Clear contribution except ₹1, then submit covering payment | Full daily fee until paid date. Rejection restores missed days. |
| T18 | Six months each at ₹500 and ₹700 | December catch-up ₹7,200. Gaps prevent import. |
| T19 | Lose network, switch fund and sign out | Stale badge, no writes, no prior fund leakage. |
| T20 | Force imbalance and race a second posting | Failed transaction leaves no changed allocations. Valid transaction still reconciles. |
| T21 | Kill service after posting before notification | One posting after recovery. Delivery can resume. |
| T22 | Replay monthly and daily jobs after missed dates | One charge per applicable unique key in IST. |
| T23 | Ordinary, payer and assigned reviewer request same reference | Masked, full, full. No contact fields in reports. |
| T24 | Negative ordinary settlement | Block, allow special settlement with neutral second review. |
| T25 | Cash unanswered for 6 then 7 days | Vice Admin fallback only at day 7 and only without dispute. |
| T26 | Hand over during open financial operation | Block until completion or fenced abandonment. Stale approval rejected. |

## Device and pilot gates

Check Google Pay, PhonePe and Paytm intent support with test details. Stop before transferring money. Test cancel, missing handler, QR and copy. No provider response may auto-confirm. Before pilot restore all databases to a coordinated point, replay reconciliation and check open operations. Compare one full month with existing records. No unexplained paise difference is acceptable.
