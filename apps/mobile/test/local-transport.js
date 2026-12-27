import { request } from "node:https";
import { base, createAppSession } from "../src/api";

// Only the emulator address and native boundaries change. Keep TLS verification on.
export function localFetch(url, { method, headers, body, signal }) {
  if (!url.startsWith(base + "/")) throw new Error("Unexpected destination");
  return new Promise((resolve, reject) => {
    const req = request(url.replace("10.0.2.2", "127.0.0.1"), { method, headers, agent: false }, res => {
      let data = "";
      res.setEncoding("utf8");
      res.on("data", chunk => { data += chunk; });
      res.on("error", reject);
      res.on("end", () => resolve({
        status: res.statusCode, ok: res.statusCode >= 200 && res.statusCode < 300, json: () => JSON.parse(data),
      }));
    });
    req.on("error", reject);
    signal.addEventListener("abort", () => req.destroy(new Error("Timed out")));
    req.end(body);
  });
}

export function device() {
  let token = null;
  const auth = createAppSession({
    save: async value => { token = value; },
    load: async () => token,
    clear: async () => { token = null; },
  });
  return { auth, cleared: () => token === null };
}
