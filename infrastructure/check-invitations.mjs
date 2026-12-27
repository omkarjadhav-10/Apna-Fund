import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import { writeFileSync, unlinkSync, readFileSync } from "node:fs";

const base = "https://127.0.0.1:8080/api/v1";
const sample = JSON.parse(readFileSync(new URL("../contracts/setup-v1.json", import.meta.url)));
const sessions = [];
async function call(path, token, body, status, key, method = "POST", retry = true) {
  const response = await fetch(base + path, {
    method,
    headers: {
      "Content-Type": "application/json",
      ...(token && { Authorization: "Bearer " + token }),
      ...(key && { "Idempotency-Key": key }),
    },
    body: body ? JSON.stringify(body) : undefined,
    signal: AbortSignal.timeout(25000),
  });
  if (retry && key && [502, 503, 504].includes(response.status)) {
    await new Promise(resolve => setTimeout(resolve, 2000));
    return call(path, token, body, status, key, method, false);
  }
  assert.equal(response.status, status, "Expected " + status + ", received " + response.status);
  if (response.ok && status !== 204) return response.json();
}
function bruno(values) {
  const root = new URL("../", import.meta.url);
  const folder = new URL(".local/bru/node_modules/@usebruno/cli/", root);
  const { bin } = JSON.parse(readFileSync(new URL("package.json", folder)));
  const cli = fileURLToPath(new URL(typeof bin === "string" ? bin : bin.bru, folder));
  const env = new URL(".local/" + randomUUID() + ".bru", root);
  const vars = Object.entries(values).map(([key, value]) => "  " + key + ": " + value);
  writeFileSync(env, ["vars {", ...vars, "}", ""].join("\n"), { flag: "wx", mode: 0o600 });
  const requests = values.offlineId ? ["OfflineMember.bru"] : ["Invite.bru", "Accept.bru"];
  try {
    execFileSync(process.execPath, [cli, "run", ...requests, "--env-file", fileURLToPath(env)], {
      cwd: new URL("contracts/b1-bruno/", root), stdio: "inherit", timeout: 120000,
    });
  } finally {
    unlinkSync(env);
  }
}

async function login(name) {
  const result = await call("/auth/google", null, {idToken: "local-" + name}, 200);
  sessions.push(result.refreshToken);
  return result.accessToken;
}
try {
  const owner = await login("member");
  const target = await login("admin");
  const outsider = await login("outsider");
  sample.name = "Invite test " + randomUUID().slice(0, 8);
  const fund = await call("/funds", owner, sample, 201, randomUUID());
  const invite = "/funds/" + fund.id + "/invitations";
  const data = {email: " Local-Admin@example.invalid ", code: randomUUID()};
  const key = randomUUID();
  if (process.argv.includes("--offline")) {
    await checkOffline({ fund, owner, outsider, target, invite, data, key });
  } else {
    await call("/funds/00000000-0000-0000-0000-000000000001/invitations", owner, data, 403, key);
    await call(invite, outsider, data, 404, key);
    const receipt = await call(invite, owner, data, 201, key);
    assert.deepEqual(await call(invite, owner, data, 201, key), receipt);
    await call(invite, owner, {...data, email: "changed@example.invalid"}, 409, key);
    const accept = "/invitations/" + data.code + "/accept";
    await call(accept, outsider, null, 404, randomUUID());
    const retry = randomUUID();
    const [one, two] = await Promise.all([1,2].map(() => call(accept, target, null, 200, retry)));
    assert.deepEqual(one, two);
    assert.equal(one.fundId, fund.id);
    assert.equal(one.status, "CATCH_UP_DUE");
    await call(accept, target, null, 409, randomUUID());
    const second = randomUUID();
    await call(invite, owner, {...data, code: second}, 201, randomUUID());
    await call("/invitations/" + second + "/accept", target, null, 409, randomUUID());
    const list = async (token, query = "?includeSetup=true") =>
      (await call("/funds" + query, token, null, 200, null, "GET")).items.filter(f => f.id === fund.id);
    assert.deepEqual(await list(target), [{id: fund.id, name: sample.name, role: "MEMBER", status: "CATCH_UP_DUE"}]);
    assert.deepEqual(await list(target, ""), []);
    assert.deepEqual(await list(outsider), []);
    if (process.argv.includes("--bru")) {
      bruno({ baseUrl: base, issuerToken: owner, recipientToken: target, inviteFund: fund.id,
        inviteCode: data.code, issueKey: key, acceptKey: retry });
    }
    if (process.argv.includes("--limit")) {
      for (let i = 0; i < 11; i++) {
        await call("/invitations/" + randomUUID() + "/accept", owner, null, i < 10 ? 404 : 429, randomUUID());
      }
      console.log("Redemption throttle passed");
    }
    console.log("Invitation role, verified address, race, replay, duplicate and roster checks passed");
  }
} finally {
  for (const refreshToken of sessions) await call("/auth/logout", null, {refreshToken}, 204);
}

async function checkOffline({ fund, owner, outsider, target, invite, data, key }) {
  const path = "/funds/" + fund.id + "/members/offline";
  const addKey = randomUUID();
  const input = {displayName: " Demo person "};
  const members = async () => (await call(path, owner, null, 200, null, "GET")).items;
  await call(path, outsider, input, 404, addKey);
  await call("/funds/00000000-0000-0000-0000-000000000001/members/offline", owner, input, 403, addKey);
  await call(path, owner, {displayName: " "}, 422, addKey);
  const record = await call(path, owner, input, 201, addKey);
  assert.equal(record.displayName, "Demo person");
  assert.equal(record.status, "CATCH_UP_DUE");
  assert.deepEqual(await call(path, owner, input, 201, addKey), record);
  await call(path, owner, {displayName: "Changed"}, 409, addKey);
  assert.deepEqual(await members(), [{...record, linked: false}]);
  const link = { ...data, membershipId: record.id };
  const secondFund = await call("/funds", owner, {...sample, name: sample.name + " B"}, 201, randomUUID());
  await call("/funds/" + secondFund.id + "/invitations", owner, link, 404, randomUUID());
  await call(invite, owner, link, 201, key);
  const code = randomUUID();
  const fresh = {...link, code};
  const issueKey = randomUUID();
  const receipt = await call(invite, owner, fresh, 201, issueKey);
  assert.deepEqual(await call(invite, owner, fresh, 201, issueKey), receipt);
  await call(invite, owner, {code, email: data.email}, 409, issueKey);
  await call("/invitations/" + link.code + "/accept", target, null, 409, randomUUID());
  const url = "/invitations/" + code + "/accept";
  await call(url, outsider, null, 404, randomUUID());
  const acceptKey = randomUUID();
  const join = () => call(url, target, null, 200, acceptKey);
  const results = await Promise.all([join(), join()]);
  for (const result of results) {
    assert.equal(result.membershipId, record.id);
    assert.equal(result.status, record.status);
    assert.equal(result.fundId, fund.id);
  }
  await call(url, target, null, 409, randomUUID());
  assert.deepEqual(await members(), [{...record, linked: true}]);
  await call(invite, owner, {...link, code: randomUUID()}, 409, randomUUID());
  // A second person with the same name must remain separate, even after a duplicate account tries to join.
  const namesake = await call(path, owner, input, 201, randomUUID());
  assert.notEqual(namesake.id, record.id);
  const duplicate = {...fresh, code: randomUUID(), membershipId: namesake.id};
  await call(invite, owner, duplicate, 201, randomUUID());
  await call("/invitations/" + duplicate.code + "/accept", target, null, 409, randomUUID());
  assert.equal((await members()).find(person => person.id === namesake.id).linked, false);
  const pending = (await call("/funds?includeSetup=true", target, null, 200, null, "GET")).items;
  assert.equal(pending.filter(f => f.id === fund.id && f.status === record.status).length, 1);
  if (process.argv.includes("--bru")) {
    bruno({baseUrl: base, inviteFund: fund.id, issuerToken: owner, addKey, offlineId: record.id});
  }
  console.log("Offline add, cross-fund rejection, replacement code, identity and in-place link passed");
}
