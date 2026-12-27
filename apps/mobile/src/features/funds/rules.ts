import { decimal, paise } from "../payments/session";
import { displayRules, parseRules, type Rules, type Setup } from "./setup";

type Policy = { monthlyContributionPaise: string; rules: Setup["rules"] };
export type RuleVersion = Policy & { version: number; effectiveFrom: string };
export type RuleSnapshot = {
  fundId: string; nextEffectiveFrom: string; current: RuleVersion; scheduled: RuleVersion | null;
};
export type RuleChange = Policy & { expectedVersion: number; effectiveFrom: string };
export type Draft = Rules & { monthly: string };

export function edit(version: Policy): Draft {
  return {
    ...displayRules(version.rules), monthly: decimal(version.monthlyContributionPaise),
    cap: version.rules.monthlyPenaltyCapPaise === null ? "" : decimal(version.rules.monthlyPenaltyCapPaise),
  };
}

export function samePolicy(a: Policy, b: Policy) {
  return a.monthlyContributionPaise === b.monthlyContributionPaise &&
    (Object.keys(a.rules) as (keyof Setup["rules"])[]).every(k => a.rules[k] === b.rules[k]);
}

export function prepareChange(snapshot: RuleSnapshot, draft: Draft): RuleChange | undefined {
  const rules = parseRules(draft);
  const monthlyContributionPaise = paise(draft.monthly);
  if (!rules || !monthlyContributionPaise || snapshot.scheduled) return;
  return { rules, monthlyContributionPaise, expectedVersion: snapshot.current.version,
    effectiveFrom: snapshot.nextEffectiveFrom };
}

export function checkSnapshot(fundId: string, data: RuleSnapshot) {
  const first = /^\d{4}-(0[1-9]|1[0-2])-01$/;
  if (data.fundId !== fundId || !first.test(data.nextEffectiveFrom) || data.current.effectiveFrom >= data.nextEffectiveFrom ||
      (data.scheduled !== null && (data.scheduled.effectiveFrom !== data.nextEffectiveFrom ||
        data.scheduled.version <= data.current.version))) throw new Error("Invalid rules scope");
  for (const v of [data.current, data.scheduled]) {
    if (!v) continue;
    const fields = edit(v);
    const rules = parseRules(fields);
    if (!first.test(v.effectiveFrom) || !Number.isSafeInteger(v.version) || v.version < 1 ||
        !rules || paise(fields.monthly) !== v.monthlyContributionPaise || !samePolicy({ ...v, rules }, v))
      throw new Error("Invalid rule version");
  }
  return data;
}
