import test from "node:test";
import assert from "node:assert/strict";
import { createSession } from "../src/features/auth/session.ts";

test("sign out clears the refresh token even when logout is offline", async () => {
  let saved = "";
  const session = createSession({
    save: async value => { saved = value; },
    clear: async () => { saved = ""; },
    load: async () => saved,
  }, async (path, token) => {
    if (path === "logout") throw new Error("offline");
    return { accessToken: "signed", refreshToken: token + "-refresh" };
  });
  assert.equal(await session.login("local-member"), "signed");
  assert.equal(saved, "local-member-refresh");
  await session.logout();
  assert.equal(saved, "");
  assert.equal(await session.restore(), null);
});

test("a late sign-in cannot restore a signed-out session", async () => {
  let saved = "";
  let finish;
  const session = createSession({
    save: async value => { saved = value; },
    clear: async () => { saved = ""; },
    load: async () => saved,
  }, () => new Promise(resolve => { finish = resolve; }));
  const login = session.login("local-member");
  await session.logout();
  finish({ accessToken: "old", refreshToken: "old" });
  assert.equal(await login, null);
  assert.equal(saved, "");
});
