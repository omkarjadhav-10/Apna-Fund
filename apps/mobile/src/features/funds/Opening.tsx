import React, { useCallback, useRef, useState } from "react";
import { Text, View } from "react-native";
import { OpeningFlow } from "./OpeningFlow";
import { prepareOpening, readOpening } from "../../api";
import { Button, color, Row, s, useRead } from "../payments/ui";
import { opening as t } from "./openingText";

export function Opening({ token, id, online, start, activated }: { start: string; activated: () => void; token: string; id: string; online: boolean }) {
  const load = useCallback(() => readOpening(token, id), [token, id]);
  const { data, ready, indicator, refresh } = useRead(load, online);
  const lock = useRef(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  async function prepare() {
    if (!ready || lock.current || data?.status !== "NONE") return;
    lock.current = true;
    setBusy(true);
    setError("");
    try {
      await prepareOpening(token, id);
    } catch (e) {
      setError(e instanceof Error && ["409", "422"].includes(e.message) ? t.conflict : t.unknown);
    } finally {
      refresh();
      lock.current = false;
      setBusy(false);
    }
  }

  return <View style={{ gap: 10, backgroundColor: color.soft, padding: 16, borderRadius: 16 }} accessibilityLiveRegion="polite">
    <Text accessibilityRole="header" style={s.heading}>{t.title}</Text>
    {data && (data.status === "NONE" ? <>
      <Text style={s.body}>{t.hint}</Text>
      {!!error && <Text style={s.warning}>{error}</Text>}
      <Button title={busy ? t.busy : t.start} disabled={busy || !ready} onPress={prepare} />
    </> : <>
      <Text style={s.strong}>{t[data.status]}</Text>
      <Row label={t.confirmed} value={data.confirmedCount + " / " + data.requiredCount} />
      {data.openingBatchId && data.status !== "STALE_ROSTER" &&
        <OpeningFlow key={data.openingBatchId + data.batchVersion + data.status} progress={data}
          token={token} start={start} ready={ready} refresh={refresh} activated={activated} />}
    </>)}
    {!busy && indicator}
  </View>;
}
