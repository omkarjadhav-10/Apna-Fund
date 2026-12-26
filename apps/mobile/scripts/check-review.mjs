// Exercise local HTTPS with the O1 synthetic fixture. Run only on an isolated demo stack.
import { readFileSync } from "node:fs";
import { randomUUID } from "node:crypto";
import assert from "node:assert/strict";
import { createFundClient, reviewQueue } from "../src/features/funds/client.ts";

const seed = JSON.parse(readFileSync(new URL("../../../contracts/seed.json", import.meta.url)));
const base = "https://127.0.0.1:8080/api/v1";
const logouts = [];

async function request(path, options) {
  const response = await fetch(base + path, options);
  if (!response.ok) throw new Error(String(response.status));
  if (response.status !== 204) return response.json();
}

function auth(action, body) {
  return request("/auth/" + action, {
    method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(body),
  });
}

async function login(account) {
  const { accessToken, refreshToken } = await auth("google", { idToken: "local-" + account });
  logouts.push(() => auth("logout", { refreshToken }));
  const send = (path, options = {}) => request(path, {
    ...options, headers: { ...options.headers, Authorization: "Bearer " + accessToken },
  });
  const { items } = await send("/funds");
  const fund = items.find(item => item.id === seed.fundId);
  assert.equal(fund?.role, account.toUpperCase());
  return { role: fund.role, client: createFundClient(fund.id, send) };
}

try {
  const member = await login("member");
  const admin = await login("admin");
  const payment = {
    method: "UPI", purpose: "DUES", paidOn: seed.paidOn,
    upiRef: seed.reference, amountPaise: "70000",
  };
  const before = await member.client.dashboard();
  assert.equal(before.cashPaise, "0", "Use a fresh local demo volume");
  assert.equal(before.duesPaise, "70000");
  const submitted = await member.client.submit(payment, seed.submitKey);
  assert.equal(submitted.status, "SUBMITTED");
  assert.deepEqual(await member.client.submit(payment, seed.submitKey), submitted);
  await assert.rejects(member.client.submit({ ...payment, amountPaise: "70001" }, seed.submitKey), /^Error: 409$/);
  await assert.rejects(member.client.confirm(submitted.id, randomUUID()), /^Error: 403$/);
  await assert.rejects(reviewQueue(member), /^Error: 403$/);
  const pending = await reviewQueue(admin);
  assert.equal(pending.find(item => item.id === submitted.id)?.upiRef, seed.reference);
  assert.deepEqual(await member.client.dashboard(), before);
  assert.deepEqual((await admin.client.ledger()).items, []);
  console.log("T11 passed. Self-confirmation 403, admin sees pending, cash and journal unchanged.");
} finally {
  await Promise.all(logouts.map(logout => logout()));
}
