import React, { useCallback, useRef, useState } from "react";
import { Modal, ScrollView, Text, TextInput, View } from "react-native";
import { randomUUID } from "expo-crypto";
import { en } from "../../en";
import { Button, Row, s, useRead } from "../payments/ui";
import { statusOf } from "../payments/session";
import { indiaDate } from "./catchUpQuote";
import { rupees, type FundClient } from "./client";
import { canWaive, shiftMonth, waiverRequest, type WaiverRequest } from "./waiver";
import { charges as t } from "./chargeText";

type Props = { client: FundClient; online: boolean; refreshHome: () => void };
type Attempt = { id: string; body: WaiverRequest; key: string };

export function Charges(props: Props) {
  const [open, show] = useState(false);
  const [month, select] = useState(() => indiaDate().slice(0, 7));
  const [pending, remember] = useState<Attempt>();
  const [busy, setBusy] = useState(false);
  const close = () => { if (!busy) show(false); };
  return <>
    <Button secondary title={t.title} onPress={() => show(true)} />
    {open && <Modal visible animationType="slide" onRequestClose={close}>
      <History key={month} {...props} {...{ month, select, close, pending, remember, busy, setBusy }} />
    </Modal>}
  </>;
}

function History({ client, online, refreshHome, month, select, close, pending, remember, busy, setBusy }: Props & {
  month: string; select: (month: string) => void; close: () => void;
  pending?: Attempt; remember: (attempt?: Attempt) => void; busy: boolean; setBusy: (v: boolean) => void;
}) {
  const load = useCallback(async () => {
    const [history, roster] = await Promise.all([client.charges(month), client.cashMembers()]);
    const me = roster.items.find(m => m.id === roster.self);
    if (!me) throw new Error("403");
    return { history, roster, me };
  }, [client, month]);
  const { data, ready, indicator, refresh } = useRead(load, online);
  const [editing, edit] = useState<string>();
  const [amount, setAmount] = useState("");
  const [reason, setReason] = useState("");
  const [review, preview] = useState<Attempt>();
  const [message, notify] = useState("");
  const locked = useRef(false);
  const attempt = pending ?? review;
  const selected = attempt?.id ?? editing;
  function reset() {
    remember(undefined);
    preview(undefined);
    edit(undefined);
    setAmount("");
    setReason("");
  }
  async function approve(request: Attempt) {
    if (!ready || locked.current) return;
    locked.current = true;
    setBusy(true);
    try {
      const receipt = await client.waive(request.id, request.body, request.key);
      reset();
      notify(t.success + " · " + rupees(receipt.amountPaise) + " · " + t.remaining + " " + rupees(receipt.remainingPaise));
      refresh();
      refreshHome();
    } catch (error) {
      if ([400, 401, 403, 404, 409, 422].includes(statusOf(error) ?? 0)) {
        reset();
        notify(t.conflict);
        refresh();
      } else {
        remember(request);
      }
    } finally {
      locked.current = false;
      setBusy(false);
    }
  }
  return <ScrollView style={s.page} contentContainerStyle={s.content} keyboardShouldPersistTaps="handled">
    <Button secondary title={t.close} disabled={busy} onPress={close} />
    <Text style={s.heading}>{t.title} · {month}</Text>
    {!selected && <>
      <Button secondary title={t.previous} disabled={month <= "0001-01"} onPress={() => select(shiftMonth(month, -1))} />
      <Button secondary title={t.next} disabled={month >= indiaDate().slice(0, 7)} onPress={() => select(shiftMonth(month, 1))} />
    </>}
    {indicator}
    {!!message && <Text accessibilityLiveRegion="polite" style={s.strong}>{message}</Text>}
    {data?.history.items.length === 0 && <Text style={s.body}>{t.empty}</Text>}
    {data?.history.items.map(c => {
      if (selected && c.id !== selected) return null;
      const target = data.roster.items.find(m => m.id === c.membershipId);
      const label = c.membershipId === data.me.id ? t.you : target?.displayName || (target ? en.roles[target.role] : t.member);
      const eligible = canWaive(data.me, target, c);
      const body = waiverRequest(reason, amount, c.remainingPaise);
      return <View key={c.id} style={s.note}>
        <Text style={s.heading}>{t.types[c.type]} · {c.chargeDate}</Text>
        <Text style={s.strong}>{label} · {c.membershipId.slice(-8)}</Text>
        <Row label={t.assessed} value={rupees(c.amountPaise)} />
        <Row label={t.paid} value={rupees(c.paidPaise)} />
        <Row label={t.waived} value={rupees(c.waivedPaise)} />
        <Row label={t.remaining} value={rupees(c.remainingPaise)} />
        {c.waivers.map(w => <View key={w.id}>
          <Text style={s.strong}>{w.waivedOn} · {t.waived} {rupees(w.amountPaise)}</Text>
          <Text style={s.body}>{w.reason}</Text>
        </View>)}
        {!selected && eligible && <Button title={t.waive} disabled={!ready} onPress={() => { notify(""); edit(c.id); }} />}
        {selected && !attempt && <>
          <Text style={s.strong}>{t.amount}</Text>
          <Text style={s.body}>{t.full}</Text>
          <TextInput style={s.field} accessibilityLabel={t.amount} keyboardType="decimal-pad" value={amount} onChangeText={setAmount} />
          <Text style={s.strong}>{t.reason}</Text>
          <Text style={s.body}>{t.public}</Text>
          <TextInput style={s.field} accessibilityLabel={t.reason} value={reason} onChangeText={setReason} maxLength={255} />
          {!body && <Text style={s.warning}>{t.invalid}</Text>}
          <Button title={t.review} disabled={!ready || !eligible || !body}
            onPress={() => body && preview({ id: c.id, body, key: randomUUID() })} />
        </>}
        {attempt && <>
          <Text style={s.heading}>{attempt.body.amountPaise ? rupees(attempt.body.amountPaise) : t.all}</Text>
          <Text style={s.body}>{attempt.body.reason}</Text>
          <Text style={s.small}>{t.public}</Text>
          {pending && <Text style={s.warning}>{t.unknown}</Text>}
          <Button title={pending ? t.retry : t.approve} disabled={!ready || busy || (!pending && !eligible)}
            onPress={() => approve(attempt)} />
        </>}
      </View>;
    })}
    {selected && !pending && <Button secondary title={t.cancel} disabled={busy} onPress={reset} />}
  </ScrollView>;
}
