import { decimal, paise, validDay } from "../payments/session";

export type Setup = {
  name: string;
  startDate: string;
  contributionPeriods: { fromMonth: string; monthlyContributionPaise: string }[];
  rules: {
    interestRateBps: number;
    loanLimitPaise: string;
    maxLoanMonths: number;
    deadlineDay: number;
    graceDays: number;
    dailyPenaltyPaise: string;
    monthlyPenaltyCapPaise: string | null;
  };
};

export const initialRules = {
  interest: "", limit: "", months: "12", deadline: "", grace: "0", penalty: "50", cap: "",
};
export type Rules = typeof initialRules;
export type Period = { month: string; amount: string };
export const labels = {
  create: "Create fund", setup: "Setup", rules: "Fund rules", review: "Review setup",
  name: "Fund name", date: "Start date • YYYY-MM-DD", monthly: "Monthly contribution (₹)",
  month: "From month • YYYY-MM", add: "Add contribution change", remove: "Remove last change",
  history: "If the amount changed, add each new rate from its first month.",
  interest: "Monthly interest (%)", limit: "Loan limit per member (₹)", months: "Maximum loan months",
  deadline: "Payment day (1–31)", grace: "Grace days", penalty: "Daily penalty (₹)",
  cap: "Monthly penalty cap (₹, optional)", noCap: "No cap", edit: "Edit details",
  saved: "Fund saved in Setup", notice: "Payments stay off until the opening balances are verified and the fund goes live.",
  save: "Save fund", saving: "Saving…", cancel: "Cancel", done: "My Funds",
  invalid: "Check the fund name and enter a valid start date no later than today.",
  invalidRate: "Enter a positive contribution. Use different months in order, through this month.",
  invalidRules: "Check all rules. Enter whole days and months, and at most two decimal places for amounts and rates.",
  rejected: "Check the dates and rules against the fund’s business date.",
  offline: "You’re offline. Connect to save this fund.",
  retry: "Retry save", unknown: "The save could not be verified. Retry with the same details or check My Funds.",
  conflict: "This request was already used. Check My Funds before creating another fund.",
  denied: "Sign in again to continue.",
};

function nonNegative(value: string) {
  return /^0{1,17}(\.0{1,2})?$/.test(value) ? "0" : paise(value);
}

function integer(text: string, min = 0, max = 2147483647) {
  const value = Number(text);
  return /^\d+$/.test(text) && value >= min && value <= max ? value : undefined;
}

export function prepare(name: string, startDate: string, rates: Period[], fields: Rules, today: string): Setup | string {
  if (!name.trim() || name.trim().length > 100 || !validDay(startDate, today) || startDate.startsWith("0000"))
    return labels.invalid;
  const contributionPeriods: Setup["contributionPeriods"] = [];
  let previous = "";
  for (const rate of rates) {
    const fromMonth = previous ? rate.month : startDate.slice(0, 7);
    const amount = paise(rate.amount);
    if (!amount || amount === "0" || !/^\d{4}-(0[1-9]|1[0-2])$/.test(fromMonth)
        || fromMonth <= previous || fromMonth > today.slice(0, 7)) return labels.invalidRate;
    contributionPeriods.push({ fromMonth, monthlyContributionPaise: amount });
    previous = fromMonth;
  }
  if (!previous) return labels.invalidRate;
  const rules = parseRules(fields);
  if (!rules) return labels.invalidRules;
  return { name: name.trim(), startDate, contributionPeriods, rules };
}

export function parseRules(fields: Rules): Setup["rules"] | undefined {
  const interestRateBps = integer(nonNegative(fields.interest) ?? "");
  const loanLimitPaise = nonNegative(fields.limit);
  const maxLoanMonths = integer(fields.months, 1);
  const deadlineDay = integer(fields.deadline, 1, 31);
  const graceDays = integer(fields.grace);
  const dailyPenaltyPaise = nonNegative(fields.penalty);
  const monthlyPenaltyCapPaise = fields.cap ? nonNegative(fields.cap) : null;
  if (interestRateBps === undefined || !loanLimitPaise || !maxLoanMonths || !deadlineDay
      || graceDays === undefined || !dailyPenaltyPaise || monthlyPenaltyCapPaise === undefined)
    return undefined;
  return { interestRateBps, loanLimitPaise, maxLoanMonths, deadlineDay, graceDays,
    dailyPenaltyPaise, monthlyPenaltyCapPaise };
}

export function displayRules(r: Setup["rules"]): Rules {
  return {
    interest: decimal(String(r.interestRateBps)), limit: decimal(r.loanLimitPaise),
    months: String(r.maxLoanMonths), deadline: String(r.deadlineDay), grace: String(r.graceDays),
    penalty: decimal(r.dailyPenaltyPaise), cap: r.monthlyPenaltyCapPaise === null
      ? labels.noCap : decimal(r.monthlyPenaltyCapPaise),
  };
}
