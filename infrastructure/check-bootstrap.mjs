import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import { writeFileSync, unlinkSync, readFileSync } from "node:fs";
import { randomUUID } from "node:crypto";

const base = "https://127.0.0.1:8080";
const setup = JSON.parse(readFileSync(new URL("../contracts/setup-v1.json", import.meta.url)));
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
  assert.equal(response.status, expected, path.replace(/invitations\/.+\/accept/, "invitations/[code]/accept") + " returned " + response.status);
  if (path.includes("/catch-up?") && expected === 200)
    assert.match(response.headers.get("cache-control") ?? "", /no-store/);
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
  const requests = [values.pendingToken ? "CatchUp.bru" : values.activationKey ? "GoLive.bru" : "PrepareOpening.bru"];
  try {
    execFileSync(process.execPath, [cli, "run", ...requests, "--env-file", fileURLToPath(env)], {
      cwd: new URL("contracts/b1-bruno/", root), stdio: "inherit", timeout: 120000,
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
  const owner = await login("member");
  const other = await login("outsider");
  const ids = new Set();
  for (const suffix of ["A", "B"]) {
    const fund = await call("/api/v1/funds", owner, 201,
      { ...setup, name: "Opening test " + suffix + " " + randomUUID().slice(0, 6) }, randomUUID());
    const root = "/api/v1/funds/" + fund.id;
    const prepare = root + "/prepare-opening";
    const status = root + "/opening-balances";
    await call(prepare, other, 404, {});
    await call("/internal/v1/funds/" + fund.id + "/bootstrap", owner, 404, {});
    await call(status, owner, 404);
    await call(prepare, null, 401, {});
    await call(prepare, owner, 422, { cashPaise: "1" });
    const run = () => call(prepare, owner, 201, {}, randomUUID());
    const receipt = await call(prepare, owner, 201, {});
    if (suffix === "A" && process.argv.includes("--bru")) {
      bruno({ baseUrl: base + "/api/v1", issuerToken: owner, fundId: fund.id,
        accountId: receipt.accountId, openingBatchId: receipt.openingBatchId });
    }
    assert.equal(receipt.fundId, fund.id);
    assert.equal(receipt.cashPaise, "0");
    assert.equal(receipt.outstandingPrincipalPaise, "0");
    assert.ok(receipt.accountId && receipt.openingBatchId);
    assert.deepEqual(await run(), receipt);
    ids.add(receipt.accountId);
    ids.add(receipt.openingBatchId);
    const draft = await call(status, owner, 200);
    assert.equal(draft.fundId, fund.id);
    assert.equal(draft.openingBatchId, receipt.openingBatchId);
    assert.equal(draft.status, "DRAFT");
    assert.equal(draft.confirmedCount, 0);
    assert.equal(draft.differencePaise, "0");
    await call(status, other, 404);
    await call(root + "/dashboard", owner, 404);
    if (suffix === "A" && process.argv.includes("--live")) {
      const check = process.argv.includes("--catch-up") && await catchUp(root, owner, other, fund.id);
      await activate(root, owner, other, draft);
      if (check) await check();
    }
    console.log("Recovered isolated draft", fund.id, receipt.openingBatchId);
  }
  assert.equal(ids.size, 4);
  await call("/api/v1/funds/00000000-0000-0000-0000-000000000001/prepare-opening", owner, 404, {});
} finally {
  for (const refreshToken of sessions) await call("/api/v1/auth/logout", null, 204, { refreshToken });
}

async function activate(root, owner, other, draft) {
  const path = root + "/opening-balances";
  const batch = path + "/" + draft.openingBatchId;
  const live = root + "/go-live";
  await call(root + "/opening-member", other, 404);
  const { membershipId, rosterVersion } = await call(root + "/opening-member", owner, 200);
  const versions = batchVersion => ({ batchVersion, rosterVersion });
  const entry = { ...versions(1), openingBatchId: draft.openingBatchId, cutoff: setup.startDate,
    cashPaise: "399999", incomePaise: "0", expensesPaise: "0", residualPaise: "0",
    members: [{ membershipId, joinedOn: setup.startDate, contributionsPaise: "1000000",
      advancePaise: "0", incomeSharePaise: "0", unpaidDuesPaise: "0",
      loans: [{ loanId: randomUUID(), dueDate: "2027-01-15", outstandingPaise: "600000", interestRateBps: 100 }] }] };
  const write = (url, body, status = 200, key = randomUUID()) => call(url, owner, status, body, key);
  assert.equal((await write(path, entry)).differencePaise, "-1");
  await write(batch + "/seal", versions(2), 409);
  const fixed = { ...entry, ...versions(2), cashPaise: "400000" };
  const key = randomUUID();
  assert.deepEqual(await write(path, fixed, 200, key), await write(path, fixed, 200, key));
  await call(batch, other, 404);
  assert.deepEqual((await call(batch, owner, 200)).member, entry.members[0]);
  await write(batch + "/seal", versions(3), 409);
  await write(batch + "/confirm", versions(2), 409);
  await write(batch + "/confirm", versions(3));
  await write(batch + "/seal", versions(3));
  const sealed = await call(path, owner, 200);
  assert.equal(sealed.status, "SEALED");
  assert.equal((await call(batch, owner, 200)).confirmed, true);
  const intent = { ...versions(3), openingBatchId: draft.openingBatchId, sealId: sealed.sealId };
  await call("/internal/v1/funds/" + draft.fundId + "/opening-seals/" + sealed.sealId, owner, 404);
  await call(live, other, 404, intent, randomUUID());
  await write(live, { ...intent, sealId: randomUUID() }, 409);
  await write(live, { ...intent, batchVersion: 2 }, 409);
  await write(live, { ...intent, rosterVersion: 2 }, 409);
  await call(root + "/dashboard", owner, 404);
  const operation = randomUUID();
  const result = await write(live, intent, 200, operation);
  assert.deepEqual(result, { fundId: draft.fundId, status: "LIVE" });
  assert.deepEqual(await write(live, intent, 200, operation), result);
  if (process.argv.includes("--bru")) bruno({ baseUrl: base + "/api/v1", issuerToken: owner,
    fundId: draft.fundId, activationKey: operation, ...intent });
  assert.ok((await call("/api/v1/funds?includeSetup=true", owner, 200)).items.some(
    f => f.id === draft.fundId && !f.setup && f.role === "ADMIN"));
  await write(live, { ...intent, batchVersion: 2 }, 409, operation);
  const dashboard = await call(root + "/dashboard", owner, 200);
  assert.equal(dashboard.cashPaise, "400000");
  assert.equal(dashboard.totalPaise, "1000000");
  await call(root + "/dashboard", other, 404);
  console.log("Verified one opening baseline and replay", result);
}

async function catchUp(root, owner, other, fundId) {
  const pending = await login("admin");
  const code = randomUUID();
  await call(root + "/invitations", owner, 201, { email: "local-admin@example.invalid", code }, randomUUID());
  const member = await call("/api/v1/invitations/" + code + "/accept", pending, 200, null, randomUUID());
  assert.equal(member.status, "CATCH_UP_DUE");
  const today = new Date(Date.now() + 330 * 60000).toISOString().slice(0, 10);
  const quote = root + "/catch-up?asOf=" + today;
  await call(quote, pending, 404);
  return async () => {
    const result = await call(quote, pending, 200);
    assert.equal(result.fundId, fundId);
    assert.equal(result.membershipId, member.membershipId);
    // Fund's local profile records the fixed demo join date. Financial uses the requested IST day.
    assert.equal(result.joinedOn, "2026-12-10");
    assert.equal(result.asOf, today);
    const months = (Number(today.slice(0, 4)) - 2026) * 12 + Number(today.slice(5, 7));
    assert.equal(result.totalPaise, String(6 * 50000 + (months - 6) * 70000));
    assert.deepEqual(await call(quote, pending, 200), result);
    const initial = await call(root + "/catch-up?asOf=" + result.joinedOn, pending, 200);
    assert.equal(initial.totalPaise, "720000");
    assert.deepEqual(initial.periods.map(p => p.subtotalPaise), ["300000", "420000"]);
    if (process.argv.includes("--bru")) bruno({ baseUrl: base + "/api/v1", pendingToken: pending,
      fundId, membershipId: member.membershipId, asOf: result.joinedOn });
    await call(quote, owner, 404);
    await call(quote, other, 404);
    await call(quote, null, 401);
    await call(quote + "&asOf=" + today, pending, 422);
    await call(root + "/catch-up?asOf=2026-11-30", pending, 422);
    await call("/api/v1/funds/" + randomUUID() + "/catch-up?asOf=" + today, pending, 404);
    await call(root + "/dashboard", pending, 404);
    await call("/internal/v1/funds/" + fundId + "/catch-up-access", pending, 404);
    console.log("Pending-only catch-up", today, result.totalPaise, "paise");
  };
}
