import type { Setup } from "./features/funds/setup";
import * as SecureStore from "expo-secure-store";
import { createSession } from "./features/auth/session";

export const base = "https://10.0.2.2:8080/api/v1";
const key = "apna.refresh";

export async function request(path: string, options: RequestInit): Promise<Response> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 20000);
  try {
    const response = await fetch(base + path, { ...options, signal: controller.signal });
    if (!response.ok) throw new Error(String(response.status));
    return response;
  } finally {
    clearTimeout(timer);
  }
}

export const session = createAppSession({
  load: () => SecureStore.getItemAsync(key),
  save: value => SecureStore.setItemAsync(key, value),
  clear: () => SecureStore.deleteItemAsync(key),
});

export function createAppSession(vault: Parameters<typeof createSession>[0]) {
  return createSession(vault, exchange);
}

async function exchange(action: "google" | "refresh" | "logout", token: string) {
  const result = await request("/auth/" + action, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(action === "google" ? { idToken: token } : { refreshToken: token }),
  });
  return result.status === 204 ? null : result.json();
}

export type Fund = { id: string; name: string; setup?: Setup; role: "MEMBER" | "ADMIN" | "VICE_ADMIN" };
export async function getFunds(token: string): Promise<{ items: Fund[] }> {
  const result = await request("/funds?includeSetup=true", { headers: { Authorization: "Bearer " + token } });
  return result.json();
}

export type Profile = { id: string; name: string; email: string };

export async function getProfile(token: string): Promise<Profile> {
  const result = await request("/me", { headers: { Authorization: "Bearer " + token } });
  return result.json();
}

export async function createFund(token: string, setup: Setup, key: string): Promise<Fund> {
  const result = await request("/funds", {
    method: "POST",
    headers: { Authorization: "Bearer " + token, "Content-Type": "application/json", "Idempotency-Key": key },
    body: JSON.stringify(setup),
  });
  return result.json();
}
