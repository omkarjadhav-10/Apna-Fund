import type { CashMember } from "./client";
import { paise } from "../payments/session";

type Waiver = { id: string; amountPaise: string; reason: string; waivedOn: string };
export type WaiverRequest = { reason: string; amountPaise?: string };
export type WaiverReceipt = Waiver & { chargeId: string; waivedPaise: string; remainingPaise: string; status: string };
export type Charge = {
  id: string; membershipId: string; type: "PENALTY" | "CONTRIBUTION" | "CATCH_UP" | "INTEREST";
  chargeDate: string; amountPaise: string; paidPaise: string; waivedPaise: string;
  remainingPaise: string; status: string; waivers: Waiver[];
};

export function canWaive(me: CashMember, target: CashMember | undefined, charge: Charge) {
  return charge.type === "PENALTY" && charge.status !== "SETTLED" && BigInt(charge.remainingPaise) > 0n &&
    target?.id === charge.membershipId && me.id !== target.id &&
    (me.role === "ADMIN" || (me.role === "VICE_ADMIN" && target.role === "ADMIN"));
}

export function waiverRequest(reason: string, amount: string, remaining: string): WaiverRequest | undefined {
  if (!reason.trim() || reason.length > 255 || /[\x00-\x1f\x7f-\x9f]/.test(reason)) return;
  if (!amount) return { reason: reason.trim() };
  const amountPaise = paise(amount);
  if (amountPaise && BigInt(amountPaise) <= BigInt(remaining)) return { reason: reason.trim(), amountPaise };
}

export function shiftMonth(month: string, delta: number) {
  const day = new Date(month + "-01T00:00:00Z");
  day.setUTCMonth(day.getUTCMonth() + delta);
  return day.toISOString().slice(0, 7);
}
