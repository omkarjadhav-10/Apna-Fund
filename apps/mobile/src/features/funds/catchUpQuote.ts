export type RatePeriod = {
  fromMonth: string; throughMonth: string; months: number;
  monthlyContributionPaise: string; subtotalPaise: string;
};
export type Quote = {
  fundId: string; membershipId: string; asOf: string; joinedOn: string;
  fromMonth: string; throughMonth: string; totalPaise: string; periods: RatePeriod[];
};

export function indiaDate(now = Date.now()) {
  return new Date(now + 330 * 60000).toISOString().slice(0, 10);
}

function monthIndex(value: string) {
  if (!/^\d{4}-(0[1-9]|1[0-2])$/.test(value)) throw new Error("Invalid month");
  return Number(value.slice(0, 4)) * 12 + Number(value.slice(5));
}

function amount(value: string) {
  if (typeof value !== "string" || !/^(0|[1-9]\d*)$/.test(value)) throw new Error("Invalid amount");
  return BigInt(value);
}

// Validate coverage and exact totals without deriving or substituting Financial rates.
export function checkQuote(q: Quote, fundId: string, asOf: string) {
  if (q.fundId !== fundId || !q.membershipId || q.asOf !== asOf || q.throughMonth !== asOf.slice(0, 7)
      || !q.joinedOn || q.joinedOn > asOf || q.joinedOn.slice(0, 7) < q.fromMonth ||
      !Array.isArray(q.periods) || !q.periods.length) throw new Error("Invalid quote");
  let cursor = monthIndex(q.fromMonth);
  let sum = 0n;
  for (const period of q.periods) {
    const end = monthIndex(period.throughMonth) + 1;
    if (monthIndex(period.fromMonth) !== cursor || end <= cursor || end - cursor !== period.months ||
        amount(period.monthlyContributionPaise) * BigInt(period.months) !== amount(period.subtotalPaise))
      throw new Error("Invalid rate history");
    sum += amount(period.subtotalPaise);
    cursor = end;
  }
  if (cursor !== monthIndex(q.throughMonth) + 1 || sum !== amount(q.totalPaise)) throw new Error("Incomplete quote");
  return q;
}
