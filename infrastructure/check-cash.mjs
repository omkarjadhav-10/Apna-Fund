import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import { writeFileSync, unlinkSync, readFileSync } from "node:fs";
import { randomUUID } from "node:crypto";

const base = "https://127.0.0.1:18080";
const seed = JSON.parse(readFileSync(new URL("../contracts/seed.json", import.meta.url)));
const sessions = [];
async function call(path, token, expected, body, key, retry = true) {
  const response = await fetch(base + path, {
    method: body || key ? "POST" : "GET",
    headers: {
      "Content-Type": "application/json",
      ...(token && { Authorization: "Bearer " + token }),
      ...(key && { "Idempotency-Key": key }),
    },
    body: body && JSON.stringify(body),
    signal: AbortSignal.timeout(25000),
  });
  if (retry && [502, 503, 504].includes(response.status) && (key || !body)) {
    await new Promise(resolve => setTimeout(resolve, 2000));
    return call(path, token, expected, body, key, false);
  }
  assert.equal(response.status, expected, path + " returned " + response.status);
  if (response.ok && expected !== 204) return response.json();
}
function bruno(values) {
  const root = new URL("../", import.meta.url);
  const folder = new URL(".local/bru/node_modules/@usebruno/cli/", root);
  const { bin } = JSON.parse(readFileSync(new URL("package.json", folder)));
  const cli = fileURLToPath(new URL(typeof bin === "string" ? bin : bin.bru, folder));
  const env = new URL(".local/" + randomUUID() + ".bru", root);
  const vars = Object.entries(values).map(([key, value]) => "  " + key + ": " + value);
  writeFileSync(env, ["vars {", ...vars, "}", ""].join("\n"), { flag: "wx", mode: 0o600 });
  const requests = ["Cash.bru"];
  try {
    execFileSync(process.execPath, [cli, "run", ...requests, "--env-file", fileURLToPath(env)], {
      cwd: new URL("contracts/cash-bruno/", root), stdio: "inherit", timeout: 120000,
    });
  } finally {
    unlinkSync(env);
  }
}

async function login(name) {
  const session = await call("/api/v1/auth/google", null, 200, { idToken: "local-" + name });
  sessions.push(session.refreshToken);
  return session.accessToken;
}

try {
  const admin = await login("admin");
  const member = await login("member");
  const other = await login("outsider");
  const root = "/api/v1/funds/" + seed.fundId;
  const payments = root + "/payments";
  const members = root + "/cash-members";
  const balance = () => call(root + "/dashboard", member, 200);
  const start = await balance();
  assert.equal(start.cashPaise, "0", "Requires an isolated empty cash fixture");
  assert.equal(start.duesPaise, "70000");
  const mine = await call(members, member, 200);
  const list = await call(members, admin, 200);
  assert.equal(mine.items.length, 1);
  assert.equal(mine.items[0].id, mine.self);
  assert.equal(list.items.length, 2);
  await call(members, other, 404);
  await call("/internal/v1/funds/" + seed.fundId + "/cash-payer", admin, 404);
  const body = { method: "CASH", purpose: "DUES", amountPaise: "75000",
    payerMembershipId: mine.self, paidOn: seed.paidOn };
  const post = (token, data, status, key = randomUUID()) => call(payments, token, status, data, key);
  await post(member, body, 403);
  await post(admin, { ...body, payerMembershipId: randomUUID() }, 404);
  await post(admin, { ...body, paidOn: "2026-11-30" }, 404);
  const wrong = await post(admin, { ...body, amountPaise: "100" }, 201);
  const dispute = payments + "/" + wrong.id + "/dispute";
  const reason = { reason: "Incorrect amount" };
  await call(dispute, admin, 403, reason, randomUUID());
  const disputed = await call(dispute, member, 200, reason, randomUUID());
  assert.equal(disputed.status, "DISPUTED");
  await call(payments + "/" + wrong.id + "/confirm", member, 409, null, randomUUID());
  assert.deepEqual(await balance(), start);
  const key = randomUUID();
  const receipt = await post(admin, body, 201, key);
  assert.deepEqual(await post(admin, body, 201, key), receipt);
  await post(admin, { ...body, amountPaise: "75001" }, 409, key);
  assert.equal(receipt.status, "SUBMITTED");
  const confirm = payments + "/" + receipt.id + "/confirm";
  await call(confirm, admin, 403, null, randomUUID());
  assert.deepEqual(await balance(), start);
  if (process.argv.includes("--bru")) bruno({ baseUrl: base + "/api/v1", fundId: seed.fundId,
    memberToken: member, cashId: receipt.id, payer: mine.self });
  const decision = randomUUID();
  const approved = await call(confirm, member, 200, null, decision);
  assert.equal(approved.status, "CONFIRMED");
  const original = await call(root + "/ledger", member, 200);
  assert.deepEqual(await call(confirm, member, 200, null, decision), approved);
  const end = await balance();
  assert.equal(end.cashPaise, "75000");
  assert.equal(end.duesPaise, "0");
  const ledger = await call(root + "/ledger", member, 200);
  assert.deepEqual(ledger, original);
  assert.equal(ledger.items.length, 2);
  assert.deepEqual(Object.fromEntries(ledger.items.map(p => [p.entryType, p.amountPaise])),
    { CONTRIBUTION: "70000", ADVANCE_IN: "5000" });
  assert.ok(ledger.items.every(p => p.effectiveDate === body.paidOn));
  console.log("Independent confirmation, dispute, no self-review and replay passed", end);
} finally {
  for (const refreshToken of sessions) await call("/api/v1/auth/logout", null, 204, { refreshToken });
}
