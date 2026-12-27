import React, { useState } from "react";
import { Text, TextInput } from "react-native";
import { randomUUID } from "expo-crypto";
import type { OpeningMember, OpeningStatus } from "../../api";
import { decimal, paise, validDay } from "../payments/session";
import { Button, Row, s } from "../payments/ui";
import { rupees } from "./client";
import { opening as t } from "./openingText";

const amounts = ["cash", "income", "expenses", "residual", "contributions", "advance", "dues", "share"] as const;
type Loan = { loanId: string; principal: string; rate: string; due: string };
type Fields = Record<typeof amounts[number] | "joined" | "cutoff", string>;

function money(raw: string, signed = false): string {
  if (signed && raw.startsWith("-")) return String(-BigInt(money(raw.slice(1))));
  if (/^0+(\.0{1,2})?$/.test(raw)) return "0";
  const value = paise(raw);
  if (!value) throw new Error();
  return value;
}

const currencyInput = (v: string) => v.startsWith("-") ? "-" + decimal(v.slice(1)) : decimal(v);
export const currency = (v: string) => v.startsWith("-") ? "−" + rupees(v.slice(1)) : rupees(v);

export function buildEntry(progress: OpeningStatus, start: string, fields: Fields, loans: Loan[]) {
  const today = new Date(Date.now() + 330 * 60000).toISOString().slice(0, 10);
  if (!validDay(fields.cutoff, today) || !validDay(fields.joined, fields.cutoff) || fields.joined < start)
    throw new Error();
  const member: OpeningMember = {
    membershipId: progress.membershipId, joinedOn: fields.joined,
    contributionsPaise: money(fields.contributions), advancePaise: money(fields.advance),
    unpaidDuesPaise: money(fields.dues), incomeSharePaise: money(fields.share, true),
    loans: loans.map(l => {
      const rate = Number(money(l.rate));
      const outstanding = paise(l.principal);
      if (!outstanding || rate > 2147483647 || !validDay(l.due, "9999-12-31") || l.due < fields.joined)
        throw new Error();
      return { loanId: l.loanId, outstandingPaise: outstanding, interestRateBps: rate, dueDate: l.due };
    }),
  };
  const body = {
    openingBatchId: progress.openingBatchId, batchVersion: progress.batchVersion, rosterVersion: progress.rosterVersion,
    cutoff: fields.cutoff, cashPaise: money(fields.cash), incomePaise: money(fields.income),
    expensesPaise: money(fields.expenses), residualPaise: money(fields.residual, true), members: [member],
  };
  const netIncome = BigInt(body.incomePaise) - BigInt(body.expensesPaise);
  const net = BigInt(member.contributionsPaise) + BigInt(member.advancePaise) + netIncome;
  const assets = member.loans.reduce((sum, l) => sum + BigInt(l.outstandingPaise), BigInt(body.cashPaise));
  if (netIncome !== BigInt(member.incomeSharePaise) + BigInt(body.residualPaise) || net < 0n ||
      net > 9223372036854775807n || assets > 9223372036854775807n) throw new Error();
  return { body, difference: String(assets - net) };
}

export function Figures({ member }: { member: OpeningMember }) {
  return <>
    <Text style={s.strong}>{t.mine}</Text>
    <Row label={t.joined} value={member.joinedOn} />
    <Row label={t.contributions} value={currency(member.contributionsPaise)} />
    <Row label={t.advance} value={currency(member.advancePaise)} />
    <Row label={t.dues} value={currency(member.unpaidDuesPaise)} />
    <Row label={t.share} value={currency(member.incomeSharePaise)} />
    {member.loans.map((loan, i) => <React.Fragment key={loan.loanId}>
      <Text style={s.strong}>{t.loan} {i + 1}</Text>
      <Row label={t.principal} value={currency(loan.outstandingPaise)} />
      <Row label={t.rate} value={decimal(String(loan.interestRateBps))} />
      <Row label={t.due} value={loan.dueDate} />
    </React.Fragment>)}
  </>;
}

export function OpeningForm({ progress, start, submit, cancel, enabled, frozen }: {
  progress: OpeningStatus; start: string; submit: (body: object) => void; cancel: () => void;
  enabled: boolean; frozen: boolean;
}) {
  const member = progress.review?.member;
  // Financial returns the caller's own row. Require fresh aggregate values on correction.
  const aggregate = member ? "" : "0";
  const [fields, setFields] = useState<Fields>({
    cutoff: progress.review?.cutoff ?? "", joined: member?.joinedOn ?? start,
    cash: "", income: aggregate, expenses: aggregate, residual: aggregate,
    contributions: member ? decimal(member.contributionsPaise) : "",
    advance: member ? decimal(member.advancePaise) : "0",
    dues: member ? decimal(member.unpaidDuesPaise) : "0",
    share: member ? currencyInput(member.incomeSharePaise) : "0",
  });
  const [loans, setLoans] = useState<Loan[]>(() => member?.loans.map(l => ({
    loanId: l.loanId, principal: decimal(l.outstandingPaise), rate: decimal(String(l.interestRateBps)), due: l.dueDate,
  })) ?? []);
  const [preview, setPreview] = useState<ReturnType<typeof buildEntry>>();
  const [invalid, setInvalid] = useState(false);
  function field(label: string, value: string, change: (v: string) => void, date = false) {
    return <React.Fragment key={label}>
      <Text style={s.strong}>{label}</Text>
      <TextInput accessibilityLabel={label} style={s.field} value={value} onChangeText={change}
        keyboardType={date || label === t.share || label === t.residual ? "default" : "decimal-pad"} />
    </React.Fragment>;
  }
  if (preview) return <>
    <Row label={t.cutoff} value={preview.body.cutoff} />
    <Row label={t.cash} value={currency(preview.body.cashPaise)} />
    <Row label={t.income} value={currency(preview.body.incomePaise)} />
    <Row label={t.expenses} value={currency(preview.body.expensesPaise)} />
    <Row label={t.residual} value={currency(preview.body.residualPaise)} />
    <Figures member={preview.body.members[0]} />
    <Row label={t.balance} value={currency(preview.difference)} />
    {preview.difference !== "0" && <Text style={s.warning}>{t.mismatch}</Text>}
    {!frozen && <>
      <Button title={t.entry} disabled={!enabled || preview.difference !== "0"} onPress={() => submit(preview.body)} />
      <Button title={t.edit} secondary onPress={() => setPreview(undefined)} />
    </>}
  </>;
  return <>
    {progress.review && <Text style={s.warning}>{t.replaceHint}</Text>}
    <Text style={s.body}>{t.amounts}</Text>
    {(["cutoff", "joined", ...amounts] as const).map(k =>
      field(t[k], fields[k], v => setFields({ ...fields, [k]: v }), k === "joined" || k === "cutoff"))}
    {loans.map((loan, i) => <React.Fragment key={loan.loanId}>
      <Text style={s.strong}>{t.loan} {i + 1}</Text>
      {(["principal", "rate", "due"] as const).map(k => field(t[k], loan[k],
        v => setLoans(loans.map(l => l === loan ? { ...l, [k]: v } : l)), k === "due"))}
      <Button secondary title={t.remove} onPress={() => setLoans(loans.filter(l => l !== loan))} />
    </React.Fragment>)}
    <Button secondary title={t.add} onPress={() => setLoans([...loans,
      { loanId: randomUUID(), principal: "", rate: "", due: "" }])} />
    {invalid && <Text accessibilityRole="alert" style={s.warning}>{t.invalid}</Text>}
    <Button title={t.preview} onPress={() => {
      try { setPreview(buildEntry(progress, start, fields, loans)); setInvalid(false); }
      catch { setInvalid(true); }
    }} />
    <Button title={t.cancel} secondary onPress={cancel} />
  </>;
}
