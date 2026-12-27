import React, { useEffect, useRef, useState } from "react";
import { ActivityIndicator, Pressable, ScrollView, StatusBar, StyleSheet, Text, View } from "react-native";
import { BackHandler } from "react-native";
import { InvitationScreen } from "./src/features/funds/InvitationScreen";
import { CatchUp } from "./src/features/funds/CatchUp";
import { catchUp } from "./src/features/funds/catchUpText";
import { OfflineMembers } from "./src/features/funds/OfflineMembers";
import { invitations, offline } from "./src/features/funds/invitationText";
import { LiveRules } from "./src/features/funds/LiveRules";
import { SetupScreen } from "./src/features/funds/SetupScreen";
import { labels } from "./src/features/funds/setup";
import { FundHome } from "./src/features/home/FundHome";
import { createFundClient } from "./src/features/funds/client";
import { googleClientId, googleToken } from "./src/features/auth/google";
import { Fund, getProfile, Profile, getFunds, request, session } from "./src/api";
import { en } from "./src/en";

export default function App() {
  return <AppShell auth={session} />;
}

export function AppShell({ auth }: { auth: typeof session }) {
  const [token, setToken] = useState<string | null>(null);
  const [profile, setProfile] = useState<Profile | null>(null);
  const [showProfile, setShowProfile] = useState(false);
  const [pending, setPending] = useState<Fund | null>(null);
  const [people, setPeople] = useState<Fund | null>(null);
  const [invite, setInvite] = useState<Fund | "accept" | null>(null);
  const [draft, setDraft] = useState<"new" | Fund | null>(null);
  const [funds, setFunds] = useState<Fund[]>([]);
  const [selection, setSelection] = useState<{
    fund: Fund; client: ReturnType<typeof createFundClient>;
  } | null>(null);
  const retry = useRef(auth.restore);
  const [busy, setBusy] = useState(true);
  const [error, setError] = useState("");

  async function open(load: () => Promise<string | null>) {
    setProfile(null);
    setShowProfile(false);
    retry.current = load;
    setBusy(true);
    setError("");
    try {
      const access = await load();
      setToken(access);
      if (access) retry.current = async () => access;
      if (access) {
        const [me, list] = await Promise.all([getProfile(access), getFunds(access)]);
        setProfile(me);
        setFunds(list.items);
      }
    } catch (problem) {
      if (problem instanceof Error && problem.message === "401") {
        retry.current = auth.restore;
        setToken(null);
        setFunds([]);
        await auth.logout();
        setError(en.denied);
      } else {
        setError(en.failed);
      }
    } finally {
      setBusy(false);
    }
  }

  useEffect(() => { void open(auth.restore); }, []);

  function select(fund: Fund) {
    if (!token || fund.status === "CATCH_UP_DUE") return;
    if (fund.setup) {
      setDraft(fund);
      return;
    }
    const client = createFundClient(fund.id, async (path, options) => {
      const response = await request(path, {
        ...options, headers: { ...options.headers, Authorization: "Bearer " + token },
      });
      return response.json();
    });
    setSelection({ fund, client });
  }

  function switchFund() {
    selection?.client.close();
    setSelection(null);
    setFunds([]);
    if (token) void open(async () => token);
  }

  useEffect(() => {
    if (!selection) return;
    const listener = BackHandler.addEventListener("hardwareBackPress", () => {
      switchFund();
      return true;
    });
    return () => listener.remove();
  }, [selection]);

  async function signOut() {
    setPending(null);
    setPeople(null);
    setInvite(null);
    setShowProfile(false);
    setProfile(null);
    selection?.client.close();
    setSelection(null);
    retry.current = auth.restore;
    setToken(null);
    setFunds([]);
    setError("");
    setBusy(true);
    try {
      await auth.logout();
    } catch {
      setError(en.failed);
    } finally {
      setBusy(false);
    }
  }

  if (selection) {
    const { fund, client } = selection;
    return (
      <ScrollView key={fund.id} style={s.page} contentContainerStyle={s.content}>
        <StatusBar barStyle="dark-content" />
        <Text style={s.brand}>{en.home}</Text>
        <Text accessibilityRole="header" style={s.heading}>{fund.name}</Text>
        <FundHome fundId={fund.id} client={client} role={fund.role} />
        <LiveRules fundId={fund.id} client={client} role={fund.role} />
        <Button label={en.switchFund} onPress={switchFund} />
        <Button label={en.signOut} onPress={signOut} secondary />
      </ScrollView>
    );
  }

  return (
    <ScrollView style={s.page} contentContainerStyle={s.content}>
      <StatusBar barStyle="dark-content" />
      <Text style={s.brand}>{en.brand}</Text>
      <Text accessibilityRole="header" style={s.heading}>{token ? en.funds : en.signIn}</Text>
      {busy ? <ActivityIndicator size="large" color="#086B56" /> : <>
        {error ? <View style={s.stack}>
          <Text accessibilityRole="alert" style={s.problem}>{error}</Text>
          <Button label={en.retry} onPress={() => open(retry.current)} />
        </View> : null}
        {token ? <>
          {profile && <>
            <Button label={showProfile ? en.hideProfile : en.profile}
              secondary onPress={() => setShowProfile(!showProfile)} />
            {showProfile && <View style={s.stack}>
              {!!profile.name && <Text style={s.name}>{profile.name}</Text>}
              <Text style={s.text}>{profile.email}</Text>
            </View>}
          </>}
          {!error && <Button label={labels.create} onPress={() => setDraft("new")} />}
          {!error && <Button secondary label={invitations.accept} onPress={() => setInvite("accept")} />}
          {pending && <CatchUp key={pending.id} token={token} fund={pending} close={() => setPending(null)} />}
          {people && <OfflineMembers token={token} fund={people} close={() => setPeople(null)} />}
          {invite && <InvitationScreen token={token} fund={invite === "accept" ? undefined : invite}
            close={refresh => {
              setInvite(null);
              if (refresh) void open(async () => token);
            }} />}
          {draft && <SetupScreen token={token} existing={draft === "new" ? undefined : draft.setup}
            fundId={draft === "new" ? undefined : draft.id}
            close={refresh => {
              setDraft(null);
              if (refresh) void open(async () => token);
            }} />}
          {!error && funds.length === 0 && <Text style={s.text}>{en.empty}</Text>}
          {!error && funds.map(fund => (
            <View key={fund.id} style={s.row}>
              {fund.status === "CATCH_UP_DUE" ? <>
                <Text style={s.name}>{fund.name}</Text>
                <Text style={s.brand}>{invitations.pending}</Text>
                <Text style={s.text}>{invitations.pendingHint}</Text>
                <Button secondary label={catchUp.view} context={fund.name} onPress={() => setPending(fund)} />
              </> : <>
                <Pressable accessibilityRole="button" style={s.stack} onPress={() => select(fund)}>
                  <Text style={s.name}>{fund.name}</Text>
                  <Text style={s.text}>{en.roles[fund.role]}{fund.setup ? " · " + labels.setup : ""}</Text>
                </Pressable>
                {fund.role === "ADMIN" && <>
                  <Button secondary label={invitations.invite} context={fund.name} onPress={() => setInvite(fund)} />
                  <Button secondary label={offline.title} context={fund.name} onPress={() => setPeople(fund)} />
                </>}
              </>}
            </View>
          ))}
          <Button label={en.signOut} onPress={signOut} secondary />
        </> : googleClientId ? (
          <Button label={en.google} onPress={() => open(async () => {
            const idToken = await googleToken();
            return idToken ? auth.login(idToken) : null;
          })} />
        ) : __DEV__ ? <>
          <Text style={s.text}>{en.test}</Text>
          {Object.entries(en.accounts).map(([key, label]) => (
            <Button key={key} label={label} secondary={key !== "member"}
              onPress={() => open(() => auth.login("local-" + key))} />
          ))}
        </> : <Text style={s.text}>{en.unavailable}</Text>}
      </>}
    </ScrollView>
  );
}

function Button({ label, context, onPress, secondary = false }: {
  label: string; context?: string; onPress: () => void; secondary?: boolean;
}) {
  return <Pressable accessibilityRole="button" accessibilityLabel={context ? label + ", " + context : label} onPress={onPress}
    style={({ pressed }) => [s.button, secondary && s.light, pressed && s.pressed]}>
    <Text style={[s.buttonText, secondary && s.brand]}>{label}</Text>
  </Pressable>;
}

const s = StyleSheet.create({
  page: { flex: 1, backgroundColor: "#FAFBF8" },
  content: { padding: 24, paddingTop: 76, paddingBottom: 56, gap: 16 },
  stack: { gap: 12 },
  brand: { fontWeight: "700", color: "#086B56", fontSize: 17 },
  heading: { fontSize: 34, fontWeight: "700", color: "#142E2B", marginBottom: 20 },
  row: { borderBottomWidth: 1, borderColor: "#DFE6E1", paddingVertical: 20, gap: 6 },
  name: { fontSize: 21, fontWeight: "600", color: "#142E2B" },
  text: { fontSize: 17, color: "#48645D" },
  problem: { fontSize: 16, color: "#963613" },
  button: { backgroundColor: "#103E38", borderRadius: 15, padding: 16, alignItems: "center" },
  buttonText: { fontSize: 17, fontWeight: "700", color: "white" },
  light: { backgroundColor: "#E6F2EB" },
  pressed: { opacity: 0.7 },
});
