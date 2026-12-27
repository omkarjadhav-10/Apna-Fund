import React, { useRef, useState } from "react";
import { Text } from "react-native";
import { randomUUID } from "expo-crypto";
import { getFunds, writeOpening, type OpeningAction, type OpeningStatus } from "../../api";
import { Button, Row, s } from "../payments/ui";
import { opening as t } from "./openingText";
import { currency, Figures, OpeningForm } from "./OpeningForm";

type Intent = { action: OpeningAction; body: string; key: string };

export function OpeningFlow({ token, progress: p, ready, start, activated, refresh }: {
  token: string; progress: OpeningStatus; ready: boolean; start: string;
  activated: () => void; refresh: () => void;
}) {
  const [editing, setEditing] = useState(false);
  const [busy, setBusy] = useState(false);
  const lock = useRef(false);
  const [pending, setPending] = useState<Intent>();
  const [error, setError] = useState("");
  const versions = { batchVersion: p.batchVersion, rosterVersion: p.rosterVersion };
  const frozen = busy || !!pending;

  async function send(intent: Intent) {
    if (!ready || lock.current) return;
    lock.current = true;
    setBusy(true);
    setError("");
    try {
      await writeOpening(token, p, intent.action, intent.body, intent.key);
      setPending(undefined);
      if (intent.action === "live") activated();
      else refresh();
    } catch (e) {
      const code = e instanceof Error ? e.message : "";
      if (intent.action === "live") {
        // A committed activation removes Setup access. Reconcile via My Funds before retry.
        const funds = await getFunds(token).catch(() => undefined);
        if (funds?.items.some(f => f.id === p.fundId && !f.setup && !f.status)) {
          activated();
          return;
        }
      }
      const rejected = ["400", "401", "403", "404", "409", "422"].includes(code);
      setPending(rejected ? undefined : intent);
      setError(code === "422" ? t.invalid : rejected ? t.conflict : t.unknown);
      if (intent.action !== "live" || rejected) refresh();
    } finally {
      setBusy(false);
      lock.current = false;
    }
  }
  function write(action: OpeningAction, body: object = versions) {
    if (!frozen) void send({ action, body: JSON.stringify(body), key: randomUUID() });
  }

  const balanced = p.differencePaise === "0";
  const confirmed = p.review?.confirmed && p.confirmedCount === p.requiredCount;
  return <>
    {editing ? <OpeningForm progress={p} start={start} enabled={ready} frozen={frozen}
      submit={body => write("entry", body)} cancel={() => setEditing(false)} /> : <>
      {p.review && <>
        <Row label={t.cutoff} value={p.review.cutoff} />
        <Figures member={p.review.member} />
        <Row label={t.balance} value={currency(p.differencePaise)} />
        {!balanced && <Text style={s.warning}>{t.mismatch}</Text>}
      </>}
      {!frozen && <>
        {p.status === "CONFIRMATIONS_PENDING" && balanced && p.review?.confirmed === false &&
          <Button title={t.confirm} disabled={!ready} onPress={() => write("confirm")} />}
        {p.status === "READY_TO_SEAL" && balanced && confirmed && <>
          <Text style={s.warning}>{t.locked}</Text>
          <Button title={t.seal} disabled={!ready} onPress={() => write("seal")} />
        </>}
        {p.status === "SEALED" && balanced && confirmed && p.sealId && <>
          <Text style={s.warning}>{t.launch}</Text>
          <Button title={t.live} disabled={!ready} onPress={() => write("live",
            { ...versions, openingBatchId: p.openingBatchId, sealId: p.sealId })} />
        </>}
        {p.status !== "SEALED" && (p.requiredCount === 1 ?
          <Button title={p.review ? t.replace : t.enter} secondary={!!p.review} disabled={!ready}
            onPress={() => setEditing(true)} /> : <Text style={s.warning}>{t.blocked}</Text>)}
      </>}
    </>}
    {busy && <Text style={s.body}>{t.saving}</Text>}
    {!!error && <Text accessibilityRole="alert" style={s.warning}>{error}</Text>}
    {!busy && pending && <Button title={t.retry} disabled={!ready} onPress={() => send(pending)} />}
  </>;
}
