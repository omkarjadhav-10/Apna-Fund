import type { FundClient, Payment, Dashboard, Submission } from "../funds/client";
export type { Payment } from "../funds/client";
export type Draft = Readonly<Pick<Submission, "amountPaise" | "upiRef" | "paidOn">>;

export function paise(input: string) {
  if (!/^\d{1,17}(\.\d{1,2})?$/.test(input)) return;
  const [whole, cents = ""] = input.split(".");
  const value = BigInt(whole + cents.padEnd(2, "0"));
  if (value > 0n && value <= 9223372036854775807n) return String(value);
}

export function decimal(value: string) {
  const digits = value.padStart(3, "0");
  return digits.slice(0, -2) + (digits.endsWith("00") ? "" : "." + digits.slice(-2));
}

export function validDay(day: string, today: string) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(day) || day > today) return false;
  const date = new Date(day + "T00:00:00Z");
  return !isNaN(date.getTime()) && date.toISOString().slice(0, 10) === day;
}

export function statusOf(error: unknown) {
  if (error instanceof Error && /^\d{3}$/.test(error.message)) return Number(error.message);
  return (error as { status?: number } | null)?.status;
}

function payment(data: unknown): Payment {
  const p = data as Payment;
  if (
    !p?.id ||
    typeof p.amountPaise !== "string" ||
    !/^\d+$/.test(p.amountPaise) ||
    !["SUBMITTED", "CONFIRMED", "REJECTED", "DISPUTED", "REVERSED"].includes(p.status)
  ) {
    throw new Error("INVALID_PAYMENT");
  }
  return p;
}

let nextInstance = 0;

// The shell owns one instance per authenticated user and fund, across screen remounts.
// The injected client handles authentication, bounded timeouts and non-2xx errors.
export function createSession(fundId: string, client: FundClient, newKey: () => string) {
  const instance = ++nextInstance;
  let intent: { key: string; draft: Draft; body: Submission } | undefined;
  const submitted = new Set<string>();
  let inFlight: Promise<Payment> | undefined;

  async function dashboard(): Promise<Dashboard> {
    const d = await client.dashboard();
    if (
      ![d?.cashPaise, d?.duesPaise, d?.totalPaise].every((v) => typeof v === "string" && /^\d+$/.test(v)) ||
      BigInt(d.totalPaise) < BigInt(d.cashPaise)
    )
      throw new Error("INVALID_DASHBOARD");
    return d;
  }

  async function payments(): Promise<Payment[]> {
    const data = await client.payments();
    return data.items.map(payment);
  }

  async function submit(draft: Draft): Promise<Payment> {
    const body: Submission = {
      amountPaise: draft.amountPaise,
      method: "UPI",
      purpose: "DUES",
      upiRef: draft.upiRef,
      paidOn: draft.paidOn,
    };
    if (intent && JSON.stringify(intent.body) !== JSON.stringify(body)) throw new Error("UNRESOLVED_PAYMENT");
    if (inFlight) return inFlight;
    const retry = !!intent;
    const operation = intent ?? { key: newKey(), draft: Object.freeze({ ...draft }), body };
    intent = operation;
    // A refresh cannot prove ownership by matching a masked reference. Replay for the exact result.
    async function send() {
      if (retry) await payments();
      try {
        const result = payment(await client.submit(operation.body, operation.key));
        if (result.status !== "SUBMITTED" || result.amountPaise !== operation.draft.amountPaise)
          throw new Error("UNEXPECTED_SUBMISSION");
        submitted.add(result.id);
        intent = undefined;
        return result;
      } catch (error) {
        if ([409, 422].includes(statusOf(error) ?? 0)) intent = undefined;
        throw error;
      }
    }
    inFlight = send().finally(() => {
      inFlight = undefined;
    });
    return inFlight;
  }

  // A decision belongs to one payment on this authenticated fund client.
  const decisions = new Map<string, { key: string; flight?: Promise<Payment> }>();

  function confirm(item: Payment): Promise<Payment> {
    if (submitted.has(item.id) || item.status !== "SUBMITTED") return Promise.reject(new Error("403"));
    const previous = decisions.get(item.id);
    if (previous?.flight) return previous.flight;
    const decision = previous ?? { key: newKey() };
    decisions.set(item.id, decision);
    async function send() {
      if (previous) {
        const current = (await payments()).find((p) => p.id === item.id);
        if (!current) throw new Error("404");
        if (current.amountPaise !== item.amountPaise) throw new Error("409");
        // A lost reply may have committed. Never post a second decision for a settled item.
        if (current.status === "CONFIRMED") return current;
        if (current.status !== "SUBMITTED") throw new Error("409");
      }
      const result = payment(await client.confirm(item.id, decision.key));
      if (result.id !== item.id || result.status !== "CONFIRMED" || result.amountPaise !== item.amountPaise)
        throw new Error("UNEXPECTED_CONFIRMATION");
      return result;
    }
    decision.flight = send()
      .then((result) => {
        decisions.delete(item.id);
        return result;
      })
      .finally(() => {
        decision.flight = undefined;
      });
    return decision.flight;
  }

  async function ledger() {
    const [balances, result] = await Promise.all([dashboard(), client.ledger()]);
    const ids = new Set<string>();
    const entries = result.items.map((row) => {
      const entry = row as typeof row & { effectiveDate?: string };
      if (
        !entry.id ||
        ids.has(entry.id) ||
        typeof entry.amountPaise !== "string" ||
        !/^\d+$/.test(entry.amountPaise) ||
        !entry.entryType ||
        (entry.effectiveDate !== undefined && !validDay(entry.effectiveDate, "9999-12-31"))
      )
        throw new Error("INVALID_LEDGER");
      ids.add(entry.id);
      return entry;
    });
    return { cashPaise: balances.cashPaise, entries: entries.reverse() };
  }

  async function myPending() {
    return (await payments()).filter((p) => submitted.has(p.id) && p.status === "SUBMITTED");
  }

  return {
    instance,
    fundId,
    dashboard,
    payments,
    myPending,
    confirm,
    ledger,
    isOwn: (id: string) => submitted.has(id),
    hasDecision: (id: string) => decisions.has(id),
    submit,
    hasReceipts: () => submitted.size > 0,
    pending: () => intent?.draft,
  };
}

export type Session = ReturnType<typeof createSession>;
export type ScreenProps = { fundId: string; session: Session; online: boolean; today: string };
