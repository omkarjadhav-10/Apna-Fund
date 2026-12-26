# Apna Fund · Product requirements

Baseline 1.1 • Local development • Derived from the 25 December 2026 MVP specification, product decisions and Android design. The decisions here supersede the earlier single-application design and adjustable rates on outstanding loans. Sample amounts and the old Sahaj label in Figma are illustrative.

## Problem and outcome

A group of people who know each other pay a fixed amount into a common fund every month. Members can borrow from it and pay monthly interest, which goes back into the fund. The app keeps the records, calculates what everyone owes, and shows every member the same figures.

The app is a **shared ledger**. It does not hold or move money. Money moves by UPI or cash, and the app records it once the right person confirms it.

The app supports many separate funds. Each has its own people, rules and records.

At a meeting, two members must be able to reconcile the same statement to actual cash and outstanding principal, explain a difference down to a dated entry and correct it without losing history. The group retains custody of its money. No UPI callback, screenshot or notification can post funds.

## Milestones and acceptance

1. **Local demonstration.** With two distinct accounts and a prepared Live fund, submit a ₹700 contribution, review it independently, then see ₹700 cash and one ledger entry on both refreshed devices. A repeated confirmation changes nothing. See [weekly scope](../planning/WEEK_1_PLAN.md).
2. **Feature complete.** All stories below have positive, refused and retry tests. All [T1–T10 scenarios](TESTING_STRATEGY.md) reconcile in paise. No out-of-fund record is returned.
3. **Pilot readiness.** Validate UPI links on real Android devices, restore a backup in isolation and reconcile one complete monthly cycle alongside existing records with zero unexplained difference. Review legal and distribution requirements separately before a public release.

## Stories and release checks

| ID | User need | Observable acceptance |
|---|---|---|
| P01 | I can sign in and switch groups | Google identity is stable across sign-ins. Switching clears the previous view. A stranger sees 404. |
| P02 | As Admin I can start or import a fund | Setup preserves start date, rule periods and opening loans. A nonzero difference or missing confirmation prevents activation. |
| P03 | I can invite a member or link an offline record | Only the invited Google email can redeem an unused invitation. Linking preserves balances. Catch-up spans all historical rates through payment month. |
| P04 | I can explain my monthly bill | Show outstanding penalties, interest, contribution, advance and due date separately. Repeating the monthly job produces no duplicate. |
| P05 | I can pay externally and track verification | Show recipient and amount, QR and copy fallback. Pending cash is excluded. Reject with reason or confirm once under the correct role. |
| P06 | As reviewer I can check cash and correct mistakes | Show recorder, payer and date. Enforce independent review, seven-day exception and linked reversal. |
| P07 | I can request and receive a loan | Show available cash, limit, partial approval and expiry. Lock rate at approval. Dispute keeps outstanding principal and interest visible. |
| P08 | I can repay separate loans | Select one loan, apply the actual date, correct late interest and show remaining principal. Block overpayment of principal. |
| P09 | I can understand my share | Show dated income, expense and write-off shares and the undistributed residual. Totals reconcile after reversal. |
| P10 | I can leave fairly | Preview deductions and advance refund, freeze on acceptance, stop dues and respect payout order. Block a negative normal settlement. |
| P11 | We can change administrators | Preserve former decisions, require receipt and new UPI ID, transfer pending work and enforce takeover votes. |
| P12 | I can verify the meeting statement | Filter by period, inspect original and reversal, download a PDF matching the same ledger cutoff. |
| P13 | I can see reminders and use a stale view safely | Notifications open an authorized resource. Offline shows last sync and disables every mutation. |
| P14 | As Admin I can revise policy | Show current and scheduled versions. Existing charges and approved rates remain unchanged. |

## Authority

Each fund has one Admin, one Vice Admin and any number of members. A role belongs to a person's membership of a fund, so someone can be Admin in one fund and a member in another. The Admin and Vice Admin are also regular members who contribute and can borrow.

**Offline member:** a member without a smartphone. The Admin adds them by name, with no login. They can be linked to a Google account later.

**Second-person rule:** nobody confirms an entry they recorded, and nobody approves their own financial request. A payer can acknowledge cash entered by another person and a borrower can acknowledge receipt.

| Action | Member | Vice Admin | Admin |
|---|---|---|---|
| View all fund data | Yes | Yes | Yes |
| Pay, request a loan, request exit | Yes | Yes | Yes |
| Confirm UPI payments | No | Admin's own | Everyone else's |
| Record cash payments | No | Offline members only | Yes |
| Approve or reject loans | No | Admin's own | Everyone else's |
| Waive charges | No | Admin's own | Everyone else's |
| Record expenses, income, special settlements | No | Confirms | Records |
| Reverse an entry | No | Confirms if it affects the Admin | Yes |
| Change rules, invite, choose Vice Admin, hand over | No | No | Yes |

If there is no Vice Admin, any action that needs one is blocked until the Admin chooses one.

A Vice Admin who is the disputing borrower cannot decide the case. See [governance and approvals](BUSINESS_RULES.md). An offline member has no credentials until linked.

## Android experience

| Screen | Who | Shows |
|---|---|---|
| Sign in | All | Google sign-in |
| My Funds | All | Create, accept an invitation, switch funds |
| Home | All | Cash, money on loan, total fund, my dues, Pay button |
| Pay | All | Breakdown, UPI or QR, reference number entry |
| Members | All | Everyone's status this month, and a detail page for each |
| Loans | All | Requests, active loans, request form, repayments |
| Ledger | All | All transactions, with filters |
| Reports | All | Statement by period, PDF download |
| Notifications, Profile | All | Alerts, account, leave fund |
| Review inbox | Vice Admin | Items waiting for a second approval |
| Approvals inbox | Admin | Payments, loan requests, exits |
| Record transaction | Admin; Vice Admin for offline cash | Cash, expense, income, special settlement |
| Manage fund | Admin | Members, rules, migration, handover |

**Bottom tabs:** Home, Members, Loans, Ledger, More.

The first release is in English. Keep all text in translation files so Marathi and Hindi can be added without code changes. Do not show members' phone numbers or email addresses to each other.

**Meeting statement contents:** opening and closing cash, contributions, interest, penalties, other income, expenses, loans given and repaid, outstanding loans by member, unpaid dues and pending confirmations.

Each list has loading, empty, error and last-sync states. Label status in text, preserve drafts after recoverable validation errors and disable duplicate taps. Refresh authoritative state after a timeout before creating another operation. Use accessible labels for currency, dates, icons and QR alternatives. [Design traceability](FIGMA_MAPPING.md).

## Release boundaries

- Gateway-verified payments and automatic loan payouts
- Month-by-month history import
- Excel export, Marathi and Hindi text
- Closing a fund, pausing a membership, rejoining rules
- Multiple Admins, iOS and web versions

Also defer live hosting and production sizing. A decision on deployment must preserve the four service boundaries. Unresolved financial policies are listed in [business rules](BUSINESS_RULES.md).
