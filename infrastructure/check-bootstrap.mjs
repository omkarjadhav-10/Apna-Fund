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
    method: body ? "POST" : "GET",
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
  const requests = ["PrepareOpening.bru"];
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
    console.log("Recovered isolated draft", fund.id, receipt.openingBatchId);
  }
  assert.equal(ids.size, 4);
  await call("/api/v1/funds/00000000-0000-0000-0000-000000000001/prepare-opening", owner, 404, {});
} finally {
  for (const refreshToken of sessions) await call("/api/v1/auth/logout", null, 204, { refreshToken });
}
