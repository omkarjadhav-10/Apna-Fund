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
  assert.equal(response.status, expected, path.replace(/invitations\/.+\/accept/, "invitations/[code]/accept") + " returned " + response.status);
  if (path.includes("/charges?") && expected === 200)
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
  const requests = ["Charges.bru"];
  try {
    execFileSync(process.execPath, [cli, "run", ...requests, "--env-file", fileURLToPath(env)], {
      cwd: new URL("contracts/waiver-bruno/", root), stdio: "inherit", timeout: 120000,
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
  const member = await login("member"), admin = await login("admin"), vice = await login("outsider");
  const root = "/api/v1/funds/" + seed.fundId;
  const history = root + "/charges?month=2026-12";
  const list = async () => (await call(history, member, 200)).items;
  const first = await list();
  const penalty = suffix => first.find(c => c.type === "PENALTY" && c.membershipId.endsWith(suffix)).id;
  const target = penalty("0012"), own = penalty("0013");
  const approve = (id, actor, status, body, key = randomUUID()) =>
    call(root + "/charges/" + id + "/waive", actor, status, body, key);
  const full = { reason: "Office closed" };
  const partial = { reason: "Delayed notice", amountPaise: "2000" };
  const key = n => "00000000-0000-0000-0000-00000000040" + n;
  const ledger = await call(root + "/ledger", member, 200);
  await approve(target, member, 403, full);
  await approve(own, admin, 403, full);
  await approve(target, vice, 403, full);
  await approve(target, admin, 422, { reason: " " });
  await approve(first.find(c => c.type === "CONTRIBUTION").id, admin, 409, full);
  await approve(target, admin, 409, { ...full, amountPaise: "5001" });
  const receipt = await approve(target, admin, 200, partial, key(1));
  assert.equal(receipt.remainingPaise, "3000");
  assert.deepEqual(await approve(target, admin, 200, partial, key(1)), receipt);
  await approve(target, admin, 409, full, key(1));
  assert.equal((await approve(target, admin, 200, full, key(2))).amountPaise, "3000");
  assert.equal((await approve(own, vice, 200, full, key(3))).status, "SETTLED");
  const result = (await list()).find(c => c.id === target);
  assert.equal(result.waivedPaise, "5000");
  assert.deepEqual(result.waivers.map(w => w.reason).sort(), [partial.reason, full.reason]);
  for (const waiver of result.waivers)
    assert.deepEqual(Object.keys(waiver).sort(), ["amountPaise", "id", "reason", "waivedOn"]);
  assert.deepEqual(await call(root + "/ledger", member, 200), ledger);
  const end = await call(root + "/dashboard", member, 200);
  assert.equal(end.cashPaise, "0");
  assert.equal(end.duesPaise, "70000");
  if (process.argv.includes("--bru"))
    bruno({ baseUrl: base + "/api/v1", fundId: seed.fundId, memberToken: member, chargeId: target });
  console.log("Waivers, role restrictions, replay, history and balances passed");
} finally {
  for (const refreshToken of sessions) await call("/api/v1/auth/logout", null, 204, { refreshToken });
}
