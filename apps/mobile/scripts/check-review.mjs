import { execFileSync } from "node:child_process";
import { readFileSync, writeFileSync, unlinkSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { randomUUID } from "node:crypto";
import assert from "node:assert/strict";
import { createFundClient, reviewQueue } from "../src/features/funds/client.ts";

const root = new URL("../../../", import.meta.url);
const seed = JSON.parse(readFileSync(new URL("contracts/seed.json", root)));
const base = "https://127.0.0.1:8080/api/v1";
const logouts = [];

async function request(path, options) {
  const response = await fetch(base + path, { ...options, signal: AbortSignal.timeout(25000) });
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
  return { role: fund.role, client: createFundClient(fund.id, send), accessToken, send };
}

async function submit(member, admin) {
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
  return submitted.id;
}

function confirmWithBruno(member, admin, paymentId) {
  const folder = new URL(".local/bru/node_modules/@usebruno/cli/", root);
  const { bin } = JSON.parse(readFileSync(new URL("package.json", folder)));
  const cli = fileURLToPath(new URL(typeof bin === "string" ? bin : bin.bru, folder));
  const env = new URL(".local/" + randomUUID() + ".bru", root);
  const values = { ...seed, paymentId, baseUrl: base, memberToken: member.accessToken,
    adminToken: admin.accessToken };
  const vars = Object.entries(values).map(([key, value]) => "  " + key + ": " + value);
  writeFileSync(env, ["vars {", ...vars, "}", ""].join("\n"), { flag: "wx", mode: 0o600 });
  try {
    execFileSync(process.execPath, [cli, "run", "04-Submit.bru", "05-Review.bru", "06-Confirm.bru", "07-Ledger.bru",
      "--env-file", fileURLToPath(env)], { cwd: new URL("bruno/", root), stdio: "inherit", timeout: 120000 });
  } finally {
    unlinkSync(env);
  }
}

async function verify(member, admin) {
  const [first, second] = await Promise.all([member.client.ledger(), admin.client.ledger()]);
  assert.deepEqual(first, second);
  assert.equal(first.items.length, 1);
  assert.equal(first.items[0].entryType, "CONTRIBUTION");
  assert.equal(first.items[0].amountPaise, "70000");
  for (const session of [member, admin]) {
    assert.deepEqual(await session.client.dashboard(), {
      cashPaise: "70000", totalPaise: "70000", duesPaise: "0",
    });
  }
  assert.deepEqual(await reviewQueue(admin), []);
  console.log("Both accounts: 70000 paise cash and total, zero dues, one contribution", first.items[0].id);
}

const mode = process.argv[2] ?? "--pending";
assert.ok(["--pending", "--demo", "--verify"].includes(mode));
try {
  const member = await login("member");
  const admin = await login("admin");
  if (mode === "--verify") {
    await verify(member, admin);
  } else {
    const id = await submit(member, admin);
    if (mode === "--demo") {
      confirmWithBruno(member, admin, id);
      const replay = await admin.client.confirm(id, seed.confirmKey);
      assert.equal(replay.id, id);
      assert.equal(replay.status, "CONFIRMED");
      const foreign = createFundClient(randomUUID(), admin.send);
      await assert.rejects(foreign.confirm(id, seed.confirmKey), /^Error: 404$/);
      await verify(member, admin);
      console.log("T12 passed. Admin replay returned the original payment. Foreign fund returned 404.");
    }
  }
} finally {
  await Promise.all(logouts.map(logout => logout()));
}
