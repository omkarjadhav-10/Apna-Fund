import React, { useRef, useState } from "react";
import { Modal, ScrollView, Share, Text, TextInput, View } from "react-native";
import { randomUUID } from "expo-crypto";
import { useNetworkState } from "expo-network";
import { acceptInvitation, issueInvitation, type Fund } from "../../api";
import { Button, s } from "../payments/ui";
import type { OfflineMember } from "../../api";
import { invitations as t, offline } from "./invitationText";

type Attempt = { key: string; code: string; email: string };

export function InvitationScreen({ token, fund, member, close }: {
  token: string; fund?: Fund; member?: OfflineMember; close: (refresh: boolean) => void;
}) {
  const [input, setInput] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [expiry, setExpiry] = useState("");
  const [joined, setJoined] = useState<"CATCH_UP_DUE" | "ACTIVE">();
  const attempt = useRef<Attempt | null>(null);
  const lock = useRef(false);
  const network = useNetworkState();
  const online = network.isConnected === true && network.isInternetReachable !== false;
  const completed = joined || !!expiry;

  function leave() {
    if (!lock.current) close(!fund && (!!joined || !!attempt.current));
  }

  async function send() {
    if (lock.current || completed || !online) return;
    const value = input.trim();
    if (fund ? !/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(value)
        : !/^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(value)) {
      setError(fund ? t.invalidEmail : t.invalidCode);
      return;
    }
    lock.current = true;
    setBusy(true);
    setError("");
    try {
      attempt.current ??= { key: randomUUID(), code: fund ? randomUUID() : value, email: fund ? value : "" };
      const { key, email, code } = attempt.current;
      if (fund) {
        const receipt = await issueInvitation(token, fund.id, key, { email, code, membershipId: member?.id });
        setExpiry(new Date(receipt.expiresAt).toLocaleString());
      } else {
        const result = await acceptInvitation(token, key, code);
        if (result.status !== "CATCH_UP_DUE" && result.status !== "ACTIVE") throw new Error("unknown");
        setJoined(result.status);
      }
    } catch (reason) {
      const status = reason instanceof Error ? reason.message : "";
      const message = t.failures[status as keyof typeof t.failures];
      if (message && status !== "429") attempt.current = null;
      setError(message ?? t.retry);
    } finally {
      lock.current = false;
      setBusy(false);
    }
  }

  const label = fund ? t.email : t.code;
  return <Modal visible animationType="slide" onRequestClose={leave}>
    <ScrollView style={s.page} keyboardShouldPersistTaps="handled"
      contentContainerStyle={[s.content, { paddingTop: 56, paddingBottom: 48, gap: 18 }]}>
      <Text style={s.link}>{fund?.name ?? t.brand}</Text>
      <Text accessibilityRole="header" style={[s.title, { flex: 0 }]}>
        {joined ? t.joined : expiry ? t.ready : member ? offline.link : fund ? t.invite : t.accept}
      </Text>
      {joined ? <Text style={s.body}>{joined === "ACTIVE" ? offline.activeHint : t.pendingHint}</Text> : expiry ? <>
        <View style={s.note}>
          <Text style={s.strong}>{t.code}</Text>
          <Text selectable style={s.body}>{attempt.current?.code}</Text>
        </View>
        <Text style={s.body}>{t.expires} {expiry}</Text>
        <Text style={s.body}>{t.private}</Text>
        <Button title={t.share} onPress={() => {
          const code = attempt.current?.code;
          if (code) void Share.share({ message: code }).catch(() => setError(t.shareFailed));
        }} />
      </> : <>
        {member && <Text style={s.strong}>{member.displayName} · {member.id.slice(0, 8)}</Text>}
        <Text style={s.body}>{member ? offline.linkHint : fund ? t.issueHint : t.joinHint}</Text>
        <Text style={s.strong}>{label}</Text>
        <TextInput accessibilityLabel={label} style={s.field} value={input} autoCapitalize="none"
          autoCorrect={false} keyboardType={fund ? "email-address" : "default"}
          editable={!busy && !attempt.current} onChangeText={text => { setInput(text); setError(""); }} />
        {!online && <Text style={s.warning}>{t.offline}</Text>}
        <Button disabled={busy || !online} onPress={send}
          title={busy ? t.working : attempt.current ? t.again : fund ? t.generate : t.join} />
      </>}
      {!!error && <Text accessibilityRole="alert" style={s.warning}>{error}</Text>}
      <Button secondary disabled={busy} title={completed ? t.done : t.cancel} onPress={leave} />
    </ScrollView>
  </Modal>;
}
