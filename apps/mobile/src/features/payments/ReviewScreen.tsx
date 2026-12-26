import { rupees as money } from "../funds/client";
import React, { useState } from "react";
import { Pressable, Text, View } from "react-native";
import { en } from "./en";
import { statusOf, type Payment, type ScreenProps } from "./session";
import { Button, Page, Row, color, s, useRead } from "./ui";

type Props = ScreenProps & {
  onLedger?: () => void;
  onBack: () => void;
  reviewer: boolean;
  loadQueue: () => Promise<Payment[]>;
};

export function Details({ item }: { item: Payment }) {
  const ref = item.upiRef?.replace(/^(\d{4})(\d{4})(\d{4})$/, "$1 $2 $3");
  return (
    <>
      <Row label={en.paid} value={item.paidOn ?? en.hidden} />
      <Row label={en.reference} value={ref ?? en.hidden} />
      <Row label={en.purpose} value={en.monthly} />
    </>
  );
}

export function ReviewScreen(props: Props) {
  if (props.session.fundId !== props.fundId) return <Page title={en.denied}>{null}</Page>;
  return <Review key={props.session.instance} {...props} />;
}

function Review({ session, onLedger, loadQueue, online, onBack, reviewer }: Props) {
  const [selected, select] = useState<string>();
  const { data, indicator, refresh, ready } = useRead(loadQueue, online);
  const [receipt, setReceipt] = useState<Payment>();
  const [busy, setBusy] = useState(false);
  const [failure, setFailure] = useState("");
  function closeDetails() {
    select(undefined);
    setFailure("");
  }
  async function confirm(target: Payment) {
    if (!ready || busy || !reviewer) return;
    setBusy(true);
    setFailure("");
    try {
      setReceipt(await session.confirm(target));
      refresh();
    } catch (error) {
      const status = statusOf(error);
      if (status === 403) setFailure(en.independent);
      else if (status === 409 || status === 422) setFailure(en.conflictDecision);
      else if (status === 401 || status === 404) setFailure(en.denied);
      else setFailure(en.uncertain);
    } finally {
      setBusy(false);
    }
  }

  if (receipt)
    return (
      <Page title={en.confirmed} back={onBack}>
        <Text style={s.body}>{en.recorded}</Text>
        <Text style={s.amount}>{money(receipt.amountPaise)}</Text>
        <View style={s.bottom}>
          {onLedger && <Button title={en.viewLedger} onPress={onLedger} />}
          <Button secondary title={en.done} onPress={onBack} />
        </View>
      </Page>
    );
  const pending = data?.filter((p) => p.status === "SUBMITTED");
  const item = pending?.find((p) => p.id === selected);
  if (item)
    return (
      <Page title={reviewer ? en.verify : en.status} back={busy ? undefined : closeDetails}>
        <Text style={s.body}>{item.payerName ?? en.payment}</Text>
        <Text style={s.amount}>{money(item.amountPaise)}</Text>
        <Details item={item} />
        <View style={s.note}>
          <Text style={s.link}>{en.submitted}</Text>
          <Text style={s.body}>{reviewer ? en.check : en.notice}</Text>
        </View>
        {busy ? null : indicator}
        {!!failure && (
          <Text accessibilityRole="alert" style={s.warning}>
            {failure}
          </Text>
        )}
        <View style={s.bottom}>
          {reviewer && !session.isOwn(item.id) && item.upiRef && !item.upiRef.includes("*") && (
            <Button
              title={busy ? en.confirming : session.hasDecision(item.id) ? en.retryConfirm : en.confirm}
              disabled={busy || !ready || (!!failure && failure !== en.uncertain)}
              onPress={() => confirm(item)}
            />
          )}
          <Button secondary disabled={busy} title={en.see} onPress={closeDetails} />
        </View>
      </Page>
    );
  return (
    <Page title={en.payments} back={onBack}>
      <Text style={s.heading}>{reviewer ? en.pending : en.myPending}</Text>
      {pending?.map((p) => (
        <Pressable
          key={p.id}
          accessibilityRole="button"
          style={s.row}
          onPress={() => {
            setFailure("");
            select(p.id);
          }}
        >
          <View
            style={{
              backgroundColor: color.soft,
              borderRadius: 22,
              width: 44,
              height: 44,
              alignItems: "center",
              justifyContent: "center",
            }}
          >
            <Text style={[s.link, { fontSize: 22 }]}>◷</Text>
          </View>
          <View style={{ flex: 1 }}>
            <Text style={s.strong}>{p.payerName ?? en.payment}</Text>
            <Text style={s.small}>
              {money(p.amountPaise)} · {p.paidOn}
            </Text>
          </View>
          <Text style={{ fontWeight: "700", color: color.warning }}>{en.submittedLabel}</Text>
        </Pressable>
      ))}
      {pending?.length === 0 && <Text style={s.body}>{en.empty}</Text>}
      {data && <Text style={[s.body, { marginTop: 24 }]}>{en.ledger}</Text>}
      {indicator}
    </Page>
  );
}
