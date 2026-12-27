import React, { useCallback, useRef, useState } from "react";
import { Modal, ScrollView, Text, View } from "react-native";
import { randomUUID } from "expo-crypto";
import { useNetworkState } from "expo-network";
import { Button, Row, s, useRead } from "../payments/ui";
import type { FundScreenProps } from "./client";
import { Field } from "./SetupScreen";
import { initialRules, labels } from "./setup";
import { checkSnapshot, edit, prepareChange, samePolicy, type Draft, type RuleChange,
  type RuleSnapshot, type RuleVersion } from "./rules";
import { rulesText as t } from "./rulesText";

const keys = ["monthly", ...Object.keys(initialRules)] as (keyof Draft)[];

function Values({ values, before }: { values: Draft; before?: Draft }) {
  return <>{keys.map(k => {
    if (before && values[k] === before[k]) return null;
    const value = values[k] || labels.noCap;
    return <Row key={k} label={labels[k]}
      value={before ? (before[k] || labels.noCap) + " → " + value : value} />;
  })}</>;
}

function Version({ title, version }: { title: string; version: RuleVersion }) {
  return <View style={{ gap: 8 }}>
    <Text accessibilityRole="header" style={s.heading}>{title}</Text>
    <Row label={t.version} value={String(version.version)} />
    <Row label={t.effective} value={version.effectiveFrom} />
    <Values values={edit(version)} />
  </View>;
}

export function LiveRules(props: FundScreenProps) {
  const [visible, show] = useState(false);
  return <>
    <Button title={labels.rules} secondary onPress={() => show(true)} />
    {visible && <RulesModal key={props.fundId} {...props} close={() => show(false)} />}
  </>;
}

function RulesModal({ client, fundId, role, close }: FundScreenProps & { close: () => void }) {
  const net = useNetworkState();
  const online = net.isConnected === true && net.isInternetReachable !== false;
  const load = useCallback(async () => {
    try {
      return checkSnapshot(fundId, await client.rules());
    } catch (error) {
      if (error instanceof Error && error.message === "404") return null;
      throw error;
    }
  }, [client, fundId]);
  const { data, indicator, ready, refresh } = useRead(load, online);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState("");
  const [saved, setSaved] = useState<RuleVersion>();
  const scheduled = data?.scheduled ?? (saved?.effectiveFrom === data?.nextEffectiveFrom ? saved : undefined);

  return <Modal visible animationType="slide" onRequestClose={() => { if (!busy) close(); }}>
    <ScrollView style={s.page} keyboardShouldPersistTaps="handled"
      contentContainerStyle={[s.content, { paddingTop: 52, paddingBottom: 48, gap: 16 }]}>
      <Text accessibilityRole="header" style={[s.title, { flex: 0 }]}>{labels.rules}</Text>
      {!busy && indicator}
      {data === null && <Text accessibilityRole="alert" style={s.warning}>{t.unavailable}</Text>}
      {data && !!message && <Text accessibilityLiveRegion="polite" style={s.warning}>{message}</Text>}
      {data && <>
        {scheduled ? <View style={s.note}><Version title={t.scheduled} version={scheduled} /></View>
          : <>
            <Text style={s.body}>{t.empty}</Text>
            {role === "ADMIN" && <Editor key={data.current.version + data.nextEffectiveFrom}
              data={data} client={client} ready={ready} busy={busy} setBusy={setBusy}
              notify={setMessage} save={setSaved} refresh={refresh} />}
          </>}
        <Version title={t.current} version={data.current} />
      </>}
      <Button title={t.close} disabled={busy} secondary onPress={close} />
    </ScrollView>
  </Modal>;
}

function Editor({ data, client, ready, busy, setBusy, notify, save, refresh }: {
  data: RuleSnapshot; client: FundScreenProps["client"]; ready: boolean; busy: boolean;
  setBusy: (busy: boolean) => void; notify: (text: string) => void;
  save: (v: RuleVersion) => void; refresh: () => void;
}) {
  const [draft, setDraft] = useState<Draft>();
  const [change, setChange] = useState<RuleChange>();
  const [error, setError] = useState("");
  const key = useRef<string | null>(null);
  const lock = useRef(false);
  if (!draft) return <Button title={t.edit} disabled={!ready}
    onPress={() => { notify(""); setDraft(edit(data.current)); }} />;

  function review(fields: Draft) {
    const next = prepareChange(data, fields);
    if (!next) return setError(t.invalid);
    if (samePolicy(next, data.current)) return setError(t.unchanged);
    setError("");
    setChange(next);
  }

  async function submit(body: RuleChange) {
    if (lock.current || !ready) return;
    lock.current = true;
    setBusy(true);
    setError("");
    try {
      key.current ??= randomUUID();
      const result = await client.scheduleRules(body, key.current);
      checkSnapshot(data.fundId, { ...data, scheduled: result });
      if (!samePolicy(body, result)) throw new Error("Unexpected receipt");
      save(result);
      notify(t.saved);
      refresh();
    } catch (problem) {
      const code = problem instanceof Error ? problem.message : "";
      if (["400", "401", "403", "404", "409", "422"].includes(code)) {
        key.current = null;
        setChange(undefined);
        if (code === "422" || code === "400") setError(t.invalid);
        else {
          setDraft(undefined);
          notify(code === "409" ? t.conflict : t.unavailable);
          refresh();
        }
      } else {
        setError(t.unknown);
        refresh();
      }
    } finally {
      setBusy(false);
      lock.current = false;
    }
  }

  return <>
    <Text style={s.heading}>{t.change}</Text>
    <Row label={t.effective} value={data.nextEffectiveFrom} />
    <Text style={s.body}>{t.notice}</Text>
    {change ? <Values before={edit(data.current)} values={edit(change)} />
      : keys.map(k => <Field key={k} numeric label={labels[k]} value={draft[k]}
          change={value => { setError(""); setDraft({ ...draft, [k]: value }); }} />)}
    {!!error && <Text accessibilityRole="alert" style={s.warning}>{error}</Text>}
    <Button title={busy ? labels.saving : key.current ? t.retry : change ? t.save : t.review}
      disabled={busy || !ready} onPress={() => change ? submit(change) : review(draft)} />
    {!key.current && <Button secondary title={change ? labels.edit : t.back}
      onPress={() => { setError(""); if (change) setChange(undefined); else setDraft(undefined); }} />}
  </>;
}
