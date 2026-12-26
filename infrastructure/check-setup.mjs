import assert from "node:assert/strict";
import { readFileSync } from "node:fs";

const sample = JSON.parse(readFileSync(new URL("../contracts/setup-v1.json", import.meta.url)));
const base = "https://127.0.0.1:8080/api/v1";
const sessions = [];
async function request(path, token, body, status = 200, key) {
  const res = await fetch(base + path, {
    method: body ? "POST" : "GET",
    headers: {
      "Content-Type": "application/json",
      ...(token && {Authorization: "Bearer " + token}),
      ...(key && {"Idempotency-Key": key}),
    },
    body: body ? JSON.stringify(body) : undefined,
    signal: AbortSignal.timeout(25000),
  });
  assert.equal(res.status, status, path + " returned " + res.status);
  if (res.ok && status !== 204) return res.json();
}

async function login(account) {
  const result = await request("/auth/google", null, {idToken: "local-" + account});
  sessions.push(result.refreshToken);
  return result.accessToken;
}

try {
  const member = await login("member");
  const outsider = await login("outsider");
  const key = "00000000-0000-0000-0000-000000000602";
  const create = (data, status = 201) => request("/funds", member, data, status, key);
  await request("/funds", null, sample, 401, key);
  await create({...sample, contributionPeriods: [...sample.contributionPeriods].reverse()}, 422);
  const [first, again] = await Promise.all([create(sample), create(sample)]);
  assert.deepEqual(first, again);
  assert.deepEqual(first.setup, sample);
  assert.equal(first.role, "ADMIN");
  await create({...sample, name: "Other"}, 409);
  const list = async (actor, query = "?includeSetup=true") =>
    (await request("/funds" + query, actor)).items.filter(f => f.id === first.id);
  assert.deepEqual(await list(member), [first]);
  assert.deepEqual(await list(member, ""), []);
  assert.deepEqual(await list(outsider), []);
  console.log("Setup validated, concurrent replay, conflict and isolation passed", first.id);
} finally {
  for (const refreshToken of sessions) await request("/auth/logout", null, {refreshToken}, 204);
}
