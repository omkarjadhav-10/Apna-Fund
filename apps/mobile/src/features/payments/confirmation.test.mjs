import assert from "node:assert/strict";
import test from "node:test";
import { createFundClient } from "../funds/client.ts";
import { createSession } from "./session.ts";

const item = { id: "p1", status: "SUBMITTED", amountPaise: "70000", upiRef: "261210000123" };
const confirmed = { ...item, status: "CONFIRMED" };

test("T12: simultaneous taps share a flight, timeout checks status and reuses the key if still pending", async () => {
  let keys = 0;
  const calls = [];
  const client = createFundClient("f", async (path, options) => {
    calls.push([path, options]);
    if (calls.length === 1) throw Error("timeout");
    if (!options.method) return { items: [item] };
    return confirmed;
  });
  const session = createSession("f", client, () => String(++keys));
  const first = session.confirm(item);
  assert.equal(first, session.confirm(item));
  await assert.rejects(first, /timeout/);
  assert.deepEqual(await session.confirm(item), confirmed);
  assert.equal(keys, 1);
  assert.equal(calls[1][0], "/funds/f/payments");
  assert.deepEqual(calls[0], calls[2]);
  assert.equal(calls[2][1].headers["Idempotency-Key"], "1");
});

test("T12: a committed but lost confirmation resolves by reading without another write", async () => {
  let writes = 0;
  const client = createFundClient("f", async (path, options) => {
    if (options.method) {
      writes++;
      throw Error("lost");
    }
    return { items: [confirmed] };
  });
  const session = createSession("f", client, () => "key");
  await assert.rejects(session.confirm(item), /lost/);
  assert.deepEqual(await session.confirm(item), confirmed);
  assert.equal(writes, 1);
});

test("T19: fund close prevents retry, malformed and duplicate entries never reach the view", async () => {
  const entry = { id: "same", entryType: "CONTRIBUTION", amountPaise: "70000" };
  const client = createFundClient("f", async (path) =>
    path.endsWith("/dashboard")
      ? { cashPaise: "70000", totalPaise: "70000", duesPaise: "0" }
      : { items: [entry, entry] },
  );
  const session = createSession("f", client, () => "key");
  await assert.rejects(session.ledger(), /INVALID_LEDGER/);
  client.close();
  await assert.rejects(session.confirm(item), /inactive fund/);
  await assert.rejects(session.ledger(), /inactive fund/);
});
