import React, { useRef, useState } from "react";
import { Modal, ScrollView, Text, TextInput, View } from "react-native";
import { useNetworkState } from "expo-network";
import { randomUUID } from "expo-crypto";
import { Opening } from "./Opening";
import { createFund } from "../../api";
import { Button, Row, s } from "../payments/ui";
import { rupees } from "./client";
import { displayRules, initialRules, labels as t, prepare, type Rules, type Setup } from "./setup";

const keys = Object.keys(initialRules) as (keyof Rules)[];

export function Field({ label, value, change, numeric = false }: {
  label: string; value: string; change: (value: string) => void; numeric?: boolean;
}) {
  return <View style={{ gap: 6 }}>
    <Text style={s.strong}>{label}</Text>
    <TextInput style={s.field} accessibilityLabel={label} value={value}
      keyboardType={numeric ? "decimal-pad" : "default"} onChangeText={change} />
  </View>;
}

function Summary({ data }: { data: Setup }) {
  const rules = displayRules(data.rules);
  return <>
    <Text style={s.heading}>{data.name}</Text>
    <Row label={t.date} value={data.startDate} />
    <Text style={s.strong}>{t.monthly}</Text>
    {data.contributionPeriods.map(p =>
      <Row key={p.fromMonth} label={p.fromMonth} value={rupees(p.monthlyContributionPaise)} />)}
    {keys.map(key => <Row key={key} label={t[key]} value={rules[key]} />)}
    <Text style={s.body}>{t.notice}</Text>
  </>;
}

export function SetupScreen({ token, existing, fundId, close }: {
  token: string; existing?: Setup; fundId?: string; close: (refresh: boolean) => void;
}) {
  const [name, setName] = useState("");
  const [date, setDate] = useState("");
  const [rates, setRates] = useState([{ month: "", amount: "" }]);
  const [rules, setRules] = useState(initialRules);
  const [review, setReview] = useState<Setup | undefined>(existing);
  const [id, setId] = useState(fundId);
  const [saved, setSaved] = useState(false);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const sending = useRef(false);
  const key = useRef<string | null>(null);
  const network = useNetworkState();
  const online = network.isConnected === true && network.isInternetReachable !== false;
  const finished = !!existing || saved;

  function preview() {
    const today = new Date(Date.now() + 330 * 60000).toISOString().slice(0, 10);
    const data = prepare(name, date, rates, rules, today);
    if (typeof data === "string") return setError(data);
    setError("");
    setReview(data);
  }

  async function save() {
    if (!review || !online || sending.current || finished) return;
    sending.current = true;
    setBusy(true);
    setError("");
    try {
      key.current ??= randomUUID();
      const result = await createFund(token, review, key.current);
      if (!result.id || !result.setup) throw new Error("Missing setup");
      setReview(result.setup);
      setId(result.id);
      setSaved(true);
    } catch (problem) {
      const code = problem instanceof Error ? problem.message : "";
      if (code === "422") {
        key.current = null;
        setReview(undefined);
        setError(t.rejected);
      } else {
        setError(code === "409" ? t.conflict : code === "401" ? t.denied : t.unknown);
      }
    } finally {
      sending.current = false;
      setBusy(false);
    }
  }

  function back() {
    if (sending.current) return;
    if (review && !finished && !key.current) setReview(undefined);
    else close(saved || !!key.current);
  }

  return <Modal visible animationType="slide" onRequestClose={back}>
    <ScrollView key={review ? "summary" : "edit"} style={s.page} keyboardShouldPersistTaps="handled"
      contentContainerStyle={[s.content, { paddingTop: 56, paddingBottom: 60, gap: 16 }]}>
      <Text style={s.link}>{t.setup}</Text>
      <Text accessibilityRole="header" style={[s.title, { flex: 0 }]}>
        {saved ? t.saved : existing ? t.rules : review ? t.review : t.create}
      </Text>
      {finished && id && <Opening start={review!.startDate} activated={() => close(true)} token={token} id={id} online={online} />}
      {review ? <Summary data={review} /> : <>
        <Field label={t.name} value={name} change={setName} />
        <Field label={t.date} value={date} change={setDate} />
        {rates.map((rate, index) => {
          const update = (part: Partial<typeof rate>) =>
            setRates(rows => rows.map((r, i) => i === index ? { ...r, ...part } : r));
          return <View key={index} style={{ gap: 12 }}>
            {index > 0 && <Field label={t.month} value={rate.month} change={month => update({ month })} />}
            <Field numeric label={t.monthly} value={rate.amount} change={amount => update({ amount })} />
          </View>;
        })}
        <Text style={s.body}>{t.history}</Text>
        <Button secondary title={t.add} onPress={() => setRates([...rates, { month: "", amount: "" }])} />
        {rates.length > 1 && <Button secondary title={t.remove} onPress={() => setRates(rates.slice(0, -1))} />}
        <Text style={s.heading}>{t.rules}</Text>
        {keys.map(k => <Field key={k} numeric label={t[k]} value={rules[k]}
          change={value => setRules(old => ({ ...old, [k]: value }))} />)}
      </>}
      {!!error && <Text accessibilityRole="alert" style={s.warning}>{error}</Text>}
      {!online && !finished && <Text style={s.warning}>{t.offline}</Text>}
      {!finished && error !== t.denied && error !== t.conflict &&
        <Button disabled={busy || (!!review && !online)}
          title={!review ? t.review : busy ? t.saving : key.current ? t.retry : t.save}
          onPress={review ? save : preview} />}
      <Button disabled={busy} secondary title={finished || key.current ? t.done : review ? t.edit : t.cancel}
        onPress={back} />
    </ScrollView>
  </Modal>;
}
