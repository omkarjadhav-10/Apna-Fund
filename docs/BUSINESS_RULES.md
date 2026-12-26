# Financial policy and state transitions

Amounts below are INR. Persist whole paise, multiply using precise decimal arithmetic and round interest once to the nearest paise using HALF_UP. ₹1,001 × 1.25% gives ₹12.51. A half-paisa rounds upward. Share allocation uses integer division instead.

### 4.1 Fund rules
- **R1.** The Admin sets: monthly contribution, monthly interest rate, combined loan limit per member, maximum loan duration (default 12 months), payment deadline day, grace days, daily penalty (default ₹50), and an optional monthly penalty cap.
- **R2.** A change creates a new version that applies from the next monthly cycle. Charges already created never change. Lock interest_rate_bps at approval, including partial approval. Disbursement after a rule change retains that rate. Imported loans retain their recorded rate.

### 4.2 Joining
- **R3.** People join by Admin invitation only.
- **R4.** A new member first pays a catch-up: the sum of the actual monthly contribution for every month from the fund's start up to and including the joining month.
- **R5.** Catch-up is paid in full before the member becomes Active. If payment runs into a later month, that month is added.
- **R6.** New members share only the income received after they become Active.

### 4.3 Monthly dues
- **R7.** On the 1st of each month, the system creates each Active member's contribution and the interest on their loans.
- **R8.** Partial payments are allowed. A dues payment clears penalties first, then interest, then contributions, oldest first within each.
- **R9.** Anything paid above the dues becomes an advance, used automatically against the next dues.
- **R10.** Loan principal is paid separately, through "Repay loan".

### 4.4 Late penalty
- **R11.** The penalty starts the day after the deadline plus grace days. It is charged once per member per day while any contribution or interest is overdue, up to and including the payment date.
- **R12.** Several unpaid months still mean one penalty per day. Unpaid penalties do not create more penalties.
- **R13.** The **payment date** counts, not the confirmation date. While a payment that covers the overdue dues waits for confirmation, no penalty is added. If it is rejected, the missed days are added.
- **R14.** Penalties can be waived with a reason that everyone can see.

### 4.5 Loans
- **R15.** Any Active member can request a loan if they have no unpaid dues, no overdue loan and no active borrowing restriction.
- **R16.** A member can hold several loans. Outstanding principal plus approved but undisbursed amounts must stay within the loan limit.
- **R17.** Approval can be full or partial, and never more than the cash available to lend.
- **R18.** Approval reserves the money for 7 days. If no disbursement is recorded by then, the reservation expires.
- **R19.** Cash and the loan limit are checked again at disbursement. The borrower then confirms or disputes receipt. For the Admin's own loan, the Vice Admin confirms. Record cash out and principal on disbursement. A dispute leaves both posted and interest running until resolution.
- **R20.** Principal can be repaid at any time, in any amount.
- **R21.** Interest is charged on the 1st for the full month, on the principal outstanding at the start of that day. It is never calculated by the day.
- **R22.** Every loan carries at least one month's interest. The first charge is on the full disbursed amount and is created on the next 1st, or when the loan is fully repaid, whichever comes first.
- **R23.** If a repayment is confirmed late, interest is corrected using the actual repayment date. Both dates are stored.
- **R24.** A loan not repaid within the maximum duration becomes Overdue. Interest continues. The member cannot borrow again until it is repaid **and** the restriction is lifted.

### 4.6 Income, expenses and shares
- **R25.** Interest, penalties and other income count only when received. They are split equally among members who are Active on the payment date.
- **R26.** Expenses and loan write-offs reduce shares in the same way.
- **R27.** Paise that cannot be split evenly stay in the fund as an undistributed amount.

### 4.7 Leaving
- **R28.** For ordinary exits all loans must be repaid first. The Admin must hand over the role, and a Vice Admin must be replaced.
- **R29.** **Settlement = contributions paid + share of income − unpaid interest and penalties.** Any unused advance is applied to dues first, and the rest is refunded. Unpaid contributions are cancelled, not deducted, because that money never entered the fund. Block negative settlement until cleared or handled by an independently confirmed special settlement.
- **R30.** The amount is frozen when the exit is accepted, and monthly dues stop.
- **R31.** If cash is short, the member waits. Waiting exits are paid in order, before any new loan.
- **R32.** For emergencies, the Admin records a special settlement with a reason and the Vice Admin confirms it. It can set a loan against the member's share, pay out the remainder, and write off what cannot be recovered.

### 4.8 Records
- **R33.** Financial entries are never edited or deleted. Mistakes are corrected with a reversal entry and a reason.
- **R34.** A UPI reference number can be used only once per fund, unless the earlier payment was rejected.

## Decisions and exceptions

- A3. Charge the full daily amount even for one remaining paisa of overdue principal dues (contribution or interest, excluding loan principal). A penalty-only balance attracts no new penalty.
- A4. After seven days of silence the Vice Admin may acknowledge an unanswered member cash record. A dispute is an explicit response. Disallow self-review.
- A5. Bind each invitation to one verified Google email. Consume its code exactly once. An already linked membership cannot be duplicated.
- A6. Use active members at the effective date. Split absolute paise, then restore the sign. Track negative residuals separately as undistributed loss.
- Import contribution periods as inclusive start and exclusive end months. Reject gaps and overlaps. Six months at ₹500 plus six at ₹700 gives ₹7,200 December catch-up. Do not import individual monthly transactions.
- A disputed loan receipt goes to the Vice Admin. If that officer is the disputing borrower, require member majority. Upholding receipt clears the flag. If transfer failed, post linked corrections including affected interest after review.
- Recovery requires at least 75% of active members to approve Vice Admin takeover. For 7 active members require 6 votes. Preserve tally and history. Quorum alone cannot certify a cash transfer.

## State model

| Item | States |
|---|---|
| Fund | Setup → Live |
| Membership | Invited → Catch-up due → Active → Exiting → Exited |
| Payment | Submitted → Confirmed, Rejected or Disputed. Confirmed → Reversed |
| Loan | Requested → Approved or Rejected. Approved → Disbursed or Expired. Disbursed → Closed, Overdue or Written off. Overdue → Closed or Written off |
| Adjustment | Recorded → Confirmed or Rejected |
| Exit | Requested → Waiting for cash → Settled, or Cancelled |

### Who confirms a payment

| Payment | Recorded by | Confirmed by |
|---|---|---|
| UPI from a member | Member | Admin |
| Cash from a member | Admin | That member (the seven-day fallback applies if they do not respond) |
| Cash from an offline member | Admin or Vice Admin | Whichever of the two did not record it |
| Admin's own contribution or repayment | Admin | Vice Admin |

### UPI payment
1. The member taps Pay and sees the breakdown.
2. The app opens their UPI app with the Admin's UPI ID and the amount filled in. A QR code and a copyable UPI ID are the backup.
3. The member returns and enters the UPI reference number and payment date.
4. The payment shows as **Submitted**. The app never treats the UPI app's own response as proof.
5. The Admin checks their bank account and confirms or rejects.

### Admin handover
1. The Admin selects a member and enters the cash being transferred.
2. The new Admin confirms the amount received and adds their own UPI ID.
3. Roles switch. Pending approvals move to the new Admin, and history keeps every previous Admin's name and actions.

If the Vice Admin becomes Admin, a new Vice Admin must be chosen.

### Moving an existing fund into the app
1. The Admin creates the fund in Setup, with its real start date and rules.
2. The Admin enters opening cash, past income and expense totals, and for each member: joining date, contributions paid, income share, advance and unpaid dues. Open loans are entered with their outstanding amount, rate and due date.
3. The app checks that the figures balance (Section 6) and shows any difference.
4. Each member confirms their own figures. The payment confirmation rules cover offline members and members who do not respond.
5. The fund goes Live. Opening entries stay clearly labelled.

Track receipt independently as PENDING, CONFIRMED or DISPUTED. A dispute does not erase a disbursement. Record exit acceptance explicitly even when cash is available immediately. Do not pay out at acceptance.

## Reconciliation

| Figure | Meaning |
|---|---|
| Cash balance | All confirmed money in, minus all confirmed money out |
| Available to lend | Cash balance − reserved loans − exits waiting for cash |
| Money on loan | Total outstanding principal |
| Total fund | Cash balance + money on loan |

This must hold after every transaction:

> **Cash + money on loan = opening balance + contributions + income received + unused advances − expenses − loan write-offs − settlements**

*Settlements* here means the member's full share before unpaid interest and penalties are deducted. Those deducted amounts are counted as income received.

Run this check inside the database transaction. If it fails, roll back.

Use opening net assets once. When opening cash is ₹4,000 and principal ₹6,000 the baseline is ₹10,000. Imported component amounts explain that number and are excluded from post-opening flows. Count advances by change since opening. An advance converted to contribution decreases unused advances by the same amount. When ₹100 is withheld on a ₹5,180 gross exit, record ₹100 income and ₹5,180 gross settlement with one ₹5,080 cash outflow. Recognize settlement on payout, keep waiting amounts reserved. Avoid counting write-offs twice.

## Decisions still needed before affected releases

| Area | Resolve with the fund owner | Safe interim behavior |
|---|---|---|
| Voting | Eligible voters, offline ballots, conflicts, expiration, ties and custody after takeover | Keep proposal pending when eligibility or result is uncertain |
| Independent review | Who handles special settlements involving the Admin or Vice Admin, and payment disputes without a neutral officer | Block conflicted confirmation |
| Backdating | Treatment of corrections affecting already settled members and reversals of spent advances | Flag for review without partial posting |
| Calendar | Short-month deadlines, cap period crossing months and exact day-seven cutoff | Do not silently change dates |
| Membership | Initial Admin activation, first Vice Admin selection, and historic offline consent | Use a prepared Live fixture for the first demo |
