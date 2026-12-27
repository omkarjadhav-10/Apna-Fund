import React, { useCallback, useRef, useState } from "react";
import { Modal, ScrollView, Text, TextInput, View } from "react-native";
import { randomUUID } from "expo-crypto";
import { en } from "../../en";
import { paise, statusOf, validDay } from "../payments/session";
import { Button, Row, s, useRead } from "../payments/ui";
import { indiaDate } from "./catchUpQuote";
import { canRecord, decision } from "./cash";
import { cash as t } from "./cashText";
import { rupees, type CashMember, type CashSubmission, type FundClient, type Payment } from "./client";

type Props = { client: FundClient; online: boolean; refreshHome: () => void };
type Intent = { action: "record"; body: CashSubmission }
  | { action: "confirm" | "dispute"; payment: Payment; reason: string };

function name(member: CashMember, self: string) {
  const label = member.id === self ? t.you : member.displayName || en.roles[member.role];
  return label + " · " + member.id.slice(-8) + (member.offline ? " · " + t.offline : "");
}

export function CashPayments(props: Props) {
  const [open, show] = useState(false);
  const [pending, setPending] = useState<Attempt>();
  const [busy, setBusy] = useState(false);
  function close() {
    if (!busy) show(false);
  }
  return <>
    <Button secondary title={t.title} onPress={() => show(true)} />
    {open && <Modal visible animationType="slide" onRequestClose={close}>
      <CashScreen {...props} close={close} pending={pending} remember={setPending} busy={busy} setBusy={setBusy} />
    </Modal>}
  </>;
}

type Attempt = { intent: Intent; key: string };
function CashScreen({ client, online, refreshHome, close, pending, remember, busy, setBusy }: Props & {
  close: () => void; pending?: Attempt; remember: (a?: Attempt) => void;
  busy: boolean; setBusy: (v: boolean) => void;
}) {
  const load = useCallback(async () => {
    const [list, payments] = await Promise.all([client.cashMembers(), client.payments()]);
    const me = list.items.find(m => m.id === list.self);
    if (!me) throw new Error("403");
    const receipts = payments.items.filter(p => p.method === "CASH" && p.payerMembershipId &&
      (p.status === "SUBMITTED" || p.status === "DISPUTED"));
    return { list, me, receipts };
  }, [client]);
  const { ready, data, refresh, indicator } = useRead(load, online);
  const [payer, select] = useState<string>();
  const [amount, setAmount] = useState("");
  const [date, setDate] = useState(indiaDate());
  const [disputing, setDisputing] = useState<string>();
  const [reason, setReason] = useState("");
  const [preview, setPreview] = useState<Intent>();
  const [message, setMessage] = useState(pending ? t.unknown : "");
  const lock = useRef(false);
  const intent = pending?.intent ?? preview;
  const targets = data?.list.items.filter(p => canRecord(data.me, p)) ?? [];
  const selected = targets.find(m => m.id === payer);

  function reset() {
    select(undefined);
    setAmount("");
    setDate(indiaDate());
    setDisputing(undefined);
    setReason("");
    setPreview(undefined);
    setMessage("");
  }

  function prepare() {
    const value = paise(amount);
    if (!selected || !value || !validDay(date, indiaDate())) return setMessage(t.invalid);
    setMessage("");
    setPreview({ action: "record", body: { method: "CASH", purpose: "DUES",
      paidOn: date, payerMembershipId: selected.id, amountPaise: value } });
  }

  async function send(operation: Intent) {
    if (!ready || lock.current) return;
    lock.current = true;
    setBusy(true);
    setMessage("");
    try {
      const attempt = pending ?? { key: randomUUID(), intent: operation };
      remember(attempt);
      const { key } = attempt;
      const result = operation.action === "record" ? await client.submit(operation.body, key)
        : operation.action === "confirm" ? await client.confirm(operation.payment.id, key)
        : await client.disputeCash(operation.payment.id, operation.reason, key);
      const expected = { record: "SUBMITTED", confirm: "CONFIRMED", dispute: "DISPUTED" };
      if (!result.id || result.status !== expected[operation.action] ||
          (operation.action === "record" ? result.amountPaise !== operation.body.amountPaise :
            result.id !== operation.payment.id || result.amountPaise !== operation.payment.amountPaise))
        throw new Error("Invalid receipt");
      remember();
      reset();
      setMessage(operation.action === "record" ? t.recorded : operation.action === "confirm" ? t.confirmed : t.held);
      refreshHome();
    } catch (e) {
      const status = statusOf(e);
      if ([400, 401, 403, 404, 409, 422].includes(status ?? 0)) {
        remember();
        reset();
        setMessage(status === 409 ? t.changed : t.rejected);
      } else setMessage(t.unknown);
    } finally {
      lock.current = false;
      setBusy(false);
      refresh();
    }
  }

  const item = intent?.action === "record" ? intent.body : intent?.payment;
  const target = data?.list.items.find(m => m.id === item?.payerMembershipId);
  return <ScrollView style={s.page} keyboardShouldPersistTaps="handled"
      contentContainerStyle={[s.content, { paddingTop: 54, gap: 14 }]}>
    <Text accessibilityRole="header" style={[s.title, { flex: 0 }]}>{t.title}</Text>
    {data && <Row label={t.memberCode} value={data.me.id.slice(-8)} />}
    {!busy && indicator}
    {!!message && <Text accessibilityLiveRegion="polite" style={s.strong}>{message}</Text>}
    {data && (intent && item ? <>
      <Text style={s.body}>{t.check}</Text>
      <Row label={t.payer} value={target ? name(target, data.list.self) : "—"} />
      {intent.action !== "record" && <Row label={t.receiptCode} value={intent.payment.id.slice(-8)} />}
      <Row label={t.amount} value={rupees(item.amountPaise)} />
      <Row label={t.date} value={item.paidOn ?? "—"} />
      {intent.action === "dispute" && <Text style={s.body}>{intent.reason}</Text>}
      <Button title={busy ? t.busy : pending ? t.retry : intent.action === "dispute" ? t.send : t[intent.action]}
        disabled={!ready || busy || !target} onPress={() => send(intent)} />
      {!pending && <Button secondary title={t.cancel} onPress={reset} />}
    </> : selected ? <>
      <Row label={t.payer} value={name(selected, data.list.self)} />
      <Text style={s.strong}>{t.amount}</Text>
      <TextInput style={s.field} accessibilityLabel={t.amount} value={amount}
        keyboardType="decimal-pad" onChangeText={setAmount} />
      <Text style={s.strong}>{t.date}</Text>
      <TextInput style={s.field} accessibilityLabel={t.date} value={date} onChangeText={setDate} />
      <Button title={t.next} disabled={!ready} onPress={prepare} />
      <Button secondary title={t.cancel} onPress={reset} />
    </> : <>
      {data.receipts.length === 0 && <Text style={s.body}>{t.none}</Text>}
      {data.receipts.map(p => {
        const access = decision(data.list, p);
        const person = data.list.items.find(m => m.id === p.payerMembershipId);
        return <View style={s.note} key={p.id}>
          <Text style={s.strong}>{p.status === "DISPUTED" ? t.disputed : t.pending}</Text>
          <Row label={t.receiptCode} value={p.id.slice(-8)} />
          {person && <Text style={s.body}>{name(person, data.list.self)}</Text>}
          <Row label={p.paidOn ?? "—"} value={rupees(p.amountPaise)} />
          {!!p.disputeReason && <Text style={s.body}>{p.disputeReason}</Text>}
          {access === "fallback" && <Text style={s.warning}>{t.fallback}</Text>}
          {access && disputing !== p.id && <Button disabled={!ready} title={t.confirm}
            onPress={() => setPreview({ action: "confirm", payment: p, reason: "" })} />}
          {access === "review" && (disputing === p.id ? <>
            <Text style={s.strong}>{t.reason}</Text>
            <TextInput style={s.field} accessibilityLabel={t.reason} value={reason} onChangeText={setReason} maxLength={255} />
            <Button title={t.next} disabled={!ready} onPress={() => {
              if (!reason.trim() || /[\x00-\x1f\x7f-\x9f]/.test(reason)) return setMessage(t.invalidReason);
              setMessage("");
              setPreview({ action: "dispute", payment: p, reason: reason.trim() });
            }} />
            <Button secondary title={t.cancel} onPress={reset} />
          </> : <Button secondary disabled={!ready} title={t.dispute}
              onPress={() => { reset(); setDisputing(p.id); }} />)}
        </View>;
      })}
      {targets.length > 0 && <Text style={s.heading}>{t.record}</Text>}
      {targets.map(m => <Button key={m.id} secondary title={name(m, data.list.self)}
        disabled={!ready} onPress={() => { reset(); select(m.id); }} />)}
    </>)}
    <Button title={t.close} secondary disabled={busy} onPress={close} />
  </ScrollView>;
}
