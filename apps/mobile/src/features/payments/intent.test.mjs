import test from "node:test";
import assert from "node:assert/strict";
import { createSession, paise, validDay } from "./session.ts";

import { createFundClient, rupees as money } from "../funds/client.ts";

const fund = "00000000-0000-0000-0000-000000000001";
const draft = { amountPaise: "70000", upiRef: "261210000123", paidOn: "2026-12-10" };
const result = { id: "p1", amountPaise: "70000", status: "SUBMITTED" };

test("T11 double tap, lost reply, remount and retry keep one key and body", async () => {
  const calls = [];
  let keys = 0;
  const session = createSession(
    fund,
    createFundClient(fund, async (path, init) => {
      calls.push([path, init]);
      if (!init.method) return { items: [result] };
      if (calls.length === 1) throw new Error("lost");
      return result;
    }),
    () => String(++keys),
  );
  const a = session.submit(draft);
  const b = session.submit(draft);
  await Promise.allSettled([a, b]);
  assert.equal(calls.length, 1);
  assert.deepEqual(session.pending(), draft);
  await assert.rejects(session.submit({ ...draft, amountPaise: "70001" }));
  assert.deepEqual(await session.submit(draft), result);
  assert.equal(keys, 1);
  assert.equal(calls[1][0], "/funds/" + fund + "/payments");
  assert.deepEqual(calls[1][1], {});
  assert.deepEqual(calls[0], calls[2]);
  assert.equal(calls[0][1].headers["Idempotency-Key"], "1");
  assert.deepEqual(JSON.parse(calls[0][1].body), { ...draft, method: "UPI", purpose: "DUES" });
  assert.equal(session.pending(), undefined);
});

test("422 allows correction, unknown outcome survives a failed refresh", async () => {
  let attempt = 0;
  const session = createSession(
    fund,
    createFundClient(fund, async () => {
      if (++attempt === 1) throw { status: 422 };
      throw new Error("offline");
    }),
    () => "key",
  );
  await assert.rejects(session.submit(draft));
  assert.equal(session.pending(), undefined);
  await assert.rejects(session.submit(draft));
  await assert.rejects(session.submit(draft));
  assert.deepEqual(session.pending(), draft);
  assert.equal(attempt, 3);
});

test("decimal paise, precision, IST business date and invalid input", () => {
  assert.equal(paise("700.05"), "70005");
  assert.equal(paise("0.01"), "1");
  for (const v of ["0", "-1", "1.123", "1e5", "92233720368547758.08"]) assert.equal(paise(v), undefined);
  assert.equal(money("9007199254740993"), "₹9,00,71,99,25,47,409.93");
  assert.equal(validDay("2026-02-29", "2026-12-10"), false);
  assert.equal(validDay("2026-12-11", "2026-12-10"), false);
  assert.equal(validDay("2026-12-10", "2026-12-10"), true);
});
