import type { CashMember, CashMembers, Payment } from "./client";

export function canRecord(officer: CashMember, payer: CashMember) {
  return officer.role === "ADMIN" || (officer.role === "VICE_ADMIN" && payer.offline);
}

// Financial verifies current roles, links and the elapsed interval at decision time.
export function decision(list: CashMembers, payment: Payment, now = Date.now()) {
  const actor = list.items.find(m => m.id === list.self);
  const payer = list.items.find(m => m.id === payment.payerMembershipId);
  if (!actor || !payer || payment.method !== "CASH" || payment.status !== "SUBMITTED" ||
      !payment.recordedByMembershipId || payment.recordedByMembershipId === actor.id) return;
  const vice = actor.role === "VICE_ADMIN";
  if (payer.offline) {
    const role = list.items.find(m => m.id === payment.recordedByMembershipId)?.role;
    if ((role === "ADMIN" && vice) || (role === "VICE_ADMIN" && actor.role === "ADMIN")) return "review";
    return;
  }
  if (payment.recordedByMembershipId === payer.id) return vice ? "review" : undefined;
  if (payer.id === list.self) return "review";
  if (vice && payment.recordedAt && now - Date.parse(payment.recordedAt) >= 7 * 86400000) return "fallback";
}
