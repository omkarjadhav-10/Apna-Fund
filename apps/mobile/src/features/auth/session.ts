type Vault = {
  save(value: string): Promise<void>;
  load(): Promise<string | null>;
  clear(): Promise<void>;
};

type Tokens = { accessToken: string; refreshToken: string };
type Exchange = (action: "google" | "refresh" | "logout", token: string) => Promise<Tokens | null>;

export function createSession(vault: Vault, exchange: Exchange) {
  let generation = 0;

  async function accept(action: "google" | "refresh", token: string, request: number) {
    const result = await exchange(action, token);
    if (!result || request !== generation) return null;
    await vault.save(result.refreshToken);
    if (request !== generation) {
      await vault.clear();
      return null;
    }
    return result.accessToken;
  }

  return {
    login(token: string) {
      return accept("google", token, ++generation);
    },
    async restore() {
      const request = ++generation;
      const token = await vault.load();
      if (!token || request !== generation) return null;
      return accept("refresh", token, request);
    },
    async logout() {
      generation++;
      const token = await vault.load();
      await vault.clear();
      if (token) await exchange("logout", token).catch(() => null);
    },
  };
}
