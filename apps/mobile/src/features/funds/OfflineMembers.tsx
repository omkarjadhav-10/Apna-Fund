import React, { useCallback, useRef, useState } from "react";
import { Modal, ScrollView, Text, TextInput, View } from "react-native";
import { randomUUID } from "expo-crypto";
import { useNetworkState } from "expo-network";
import { addOffline, listOffline, type Fund, type OfflineMember } from "../../api";
import { Button, s, useRead } from "../payments/ui";
import { InvitationScreen } from "./InvitationScreen";
import { invitations, offline as t } from "./invitationText";

export function OfflineMembers({ token, fund, close }: {
  token: string; fund: Fund; close: () => void;
}) {
  const network = useNetworkState();
  const online = network.isConnected === true && network.isInternetReachable !== false;
  const load = useCallback(() => listOffline(token, fund.id), [token, fund.id]);
  const { data, indicator, refresh, ready } = useRead(load, online);
  const [selected, setSelected] = useState<OfflineMember>();
  const [name, setName] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [added, setAdded] = useState("");
  const sending = useRef(false);
  const pending = useRef<{ key: string; displayName: string } | null>(null);

  async function add() {
    if (sending.current || !ready) return;
    const displayName = name.trim();
    if (!displayName || displayName.length > 100) return setError(t.invalid);
    sending.current = true;
    setBusy(true);
    setError("");
    setAdded("");
    try {
      pending.current ??= { key: randomUUID(), displayName };
      const result = await addOffline(token, fund.id, pending.current.key, pending.current.displayName);
      pending.current = null;
      setAdded(result.displayName);
      setName("");
      refresh();
    } catch (problem) {
      const code = problem instanceof Error ? problem.message : "";
      if (["401", "403", "404", "409", "422"].includes(code)) {
        pending.current = null;
        setError(code === "422" ? t.invalid : code === "409" ? t.conflict : t.denied);
        refresh();
      } else setError(invitations.retry);
    } finally {
      sending.current = false;
      setBusy(false);
    }
  }

  if (selected) return <InvitationScreen token={token} fund={fund} member={selected}
    close={() => { setSelected(undefined); refresh(); }} />;

  return <Modal visible animationType="slide" onRequestClose={() => { if (!sending.current) close(); }}>
    <ScrollView style={s.page} keyboardShouldPersistTaps="handled"
      contentContainerStyle={[s.content, { paddingTop: 56, paddingBottom: 48, gap: 16 }]}>
      <Text style={s.link}>{fund.name}</Text>
      <Text accessibilityRole="header" style={[s.title, { flex: 0 }]}>{t.title}</Text>
      <Text style={s.body}>{t.hint}</Text>
      <Text style={s.strong}>{t.name}</Text>
      <TextInput accessibilityLabel={t.name} style={s.field} value={name} autoCapitalize="words"
        editable={!busy && !pending.current} onChangeText={value => {
          setName(value); setError(""); setAdded("");
        }} />
      <Button title={busy ? invitations.working : pending.current ? invitations.again : t.add}
        onPress={add} disabled={!ready || busy} />
      {!!error && <Text style={s.warning} accessibilityRole="alert">{error}</Text>}
      {!!added && <Text style={s.link} accessibilityLiveRegion="polite">{t.added} {added}</Text>}
      {indicator}
      {data?.length === 0 && <Text style={s.body}>{t.empty}</Text>}
      {data?.map(person => <View key={person.id} style={[s.note, { gap: 8 }]}>
        <Text style={s.heading}>{person.displayName}</Text>
        <Text style={s.small}>{person.joinedOn} · {person.id.slice(0, 8)}</Text>
        <Text style={s.body}>{person.status === "ACTIVE" ? t.active : invitations.pending}</Text>
        {person.linked ? <Text style={s.link}>{t.linked}</Text> :
          <Button secondary title={t.link} disabled={!ready || busy || !!pending.current}
            onPress={() => setSelected(person)} />}
      </View>)}
      <Button secondary title={invitations.done} onPress={close} disabled={busy} />
    </ScrollView>
  </Modal>;
}
