import assert from "node:assert/strict";
import test from "node:test";
import { createFundClient, rupees } from "../src/features/funds/client.ts";

test("T19: discarded requests cannot show a previous fund", async () => {
  let resolve;
  const old = createFundClient("first", () => new Promise(done => { resolve = done; }));
  const pending = old.dashboard();
  old.close();
  const next = createFundClient("second", async path => ({ path }));
  assert.equal((await next.dashboard()).path, "/funds/second/dashboard");
  resolve({ totalPaise: "70000" });
  await assert.rejects(pending, /inactive/);
  await assert.rejects(old.payments(), /inactive/);
});

test("retries preserve keys, path and payment payload", async () => {
  const requests = [];
  const client = createFundClient("demo", async (path, options) => requests.push([path, options]));
  const body = { amountPaise: "70000", method: "UPI", purpose: "DUES", paidOn: "2026-12-10", upiRef: "123" };
  await client.submit(body, "intent");
  await client.submit(body, "intent");
  await client.confirm("payment", "decision");
  assert.deepEqual(requests[0], requests[1]);
  assert.equal(requests[0][1].headers["Idempotency-Key"], "intent");
  assert.equal(requests[2][0], "/funds/demo/payments/payment/confirm");
  assert.equal(requests[2][1].headers["Idempotency-Key"], "decision");
});

test("format paise without floating point", () => {
  assert.equal(rupees("0"), "₹0");
  assert.equal(rupees("70000"), "₹700");
  assert.equal(rupees("10000001"), "₹1,00,000.01");
});
