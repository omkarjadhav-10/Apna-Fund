import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { execFileSync } from "node:child_process";
import { readFileSync, writeFileSync, unlinkSync } from "node:fs";
import { fileURLToPath } from "node:url";

const base = "https://127.0.0.1:8080/api/v1";

async function call(path, token, body, status = 200) {
  const response = await fetch(base + path, {
    method: body ? "POST" : "GET",
    headers: {
      "Content-Type": "application/json",
      ...(token ? { Authorization: "Bearer " + token } : {}),
    },
    body: body ? JSON.stringify(body) : undefined,
    signal: AbortSignal.timeout(25000),
  });
  assert.equal(response.status, status, path + " returned " + response.status);
  if (response.ok && status !== 204) return response.json();
}

function bruno(member) {
  const root = new URL("../", import.meta.url);
  const folder = new URL(".local/bru/node_modules/@usebruno/cli/", root);
  const { bin } = JSON.parse(readFileSync(new URL("package.json", folder)));
  const cli = fileURLToPath(new URL(typeof bin === "string" ? bin : bin.bru, folder));
  const env = new URL(".local/" + randomUUID() + ".bru", root);
  const vars = ["vars {", "  baseUrl: " + base, "  memberToken: " + member, "}", ""];
  writeFileSync(env, vars.join("\n"), { flag: "wx", mode: 0o600 });
  try {
    execFileSync(process.execPath, [cli, "run", process.argv.includes("--setup") ? "CreateFund.bru" : "Profile.bru", "--env-file", fileURLToPath(env)], {
      cwd: new URL("contracts/b1-bruno/", root), stdio: "inherit", timeout: 120000,
    });
  } finally {
    unlinkSync(env);
  }
}

const sessions = [];
async function login(name) {
  const result = await call("/auth/google", null, { idToken: "local-" + name });
  sessions.push(result.refreshToken);
  return result.accessToken;
}

try {
  await call("/me", null, null, 401);
  await call("/auth/google", null, { idToken: "invalid" }, 401);
  const member = await login("member");
  const admin = await login("admin");
  const me = await call("/me", member);
  const other = await call("/me", admin);
  assert.equal(me.email, "local-member@example.invalid");
  assert.equal(me.name, "member");
  assert.equal(other.email, "local-admin@example.invalid");
  assert.notEqual(other.id, me.id);
  assert.deepEqual(await call("/me?id=" + other.id, member), me);
  assert.deepEqual(await call("/me", await login("member")), me);
  console.log("M1 profile isolation, repeat sign-in and rejection checks passed");
  if (process.argv.includes("--bru")) bruno(member);
} finally {
  for (const refreshToken of sessions) await call("/auth/logout", null, { refreshToken }, 204);
}
