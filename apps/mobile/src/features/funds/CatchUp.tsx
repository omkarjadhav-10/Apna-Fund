import React, { useCallback } from "react";
import { Modal, ScrollView, Text, View } from "react-native";
import { useNetworkState } from "expo-network";
import { readCatchUp, type Fund } from "../../api";
import { Button, Row, s, useRead } from "../payments/ui";
import { rupees } from "./client";
import { catchUp as t } from "./catchUpText";

export function CatchUp({ token, fund, close }: { token: string; fund: Fund; close: () => void }) {
  const net = useNetworkState();
  const online = net.isConnected === true && net.isInternetReachable !== false;
  const load = useCallback(async () => {
    try {
      return await readCatchUp(token, fund.id);
    } catch (e) {
      if (e instanceof Error) {
        if (e.message === "404") return t.unavailable;
        if (e.message === "409") return t.incomplete;
        if (e.message === "422") return t.invalid;
      }
      throw e;
    }
  }, [fund.id, token]);
  const { data, indicator } = useRead(load, online);

  return <Modal visible animationType="slide" onRequestClose={close}>
    <ScrollView style={s.page} contentContainerStyle={[s.content, { paddingTop: 54, gap: 12 }]}>
      <Text style={s.link}>{fund.name}</Text>
      <Text accessibilityRole="header" style={[s.title, { flex: 0 }]}>{t.title}</Text>
      {indicator}
      {typeof data === "string" ? <Text accessibilityRole="alert" style={s.warning}>{data}</Text> : data && <>
        <View style={s.note}>
          <Text accessibilityRole="header" style={[s.title, { flex: 0 }]}>{rupees(data.totalPaise)}</Text>
          <Row label={t.asOf} value={data.asOf} />
          <Row label={t.joined} value={data.joinedOn} />
        </View>
        <Text style={s.body}>{t.note}</Text>
        <Text accessibilityRole="header" style={s.heading}>{t.history}</Text>
        {data.periods.map(p => <View key={p.fromMonth} style={{ gap: 6 }}>
          <Text style={s.strong}>{p.fromMonth === p.throughMonth ? p.fromMonth : p.fromMonth + " – " + p.throughMonth}</Text>
          <Row label={p.months + " " + (p.months === 1 ? t.month : t.months) + " × " + rupees(p.monthlyContributionPaise)}
            value={rupees(p.subtotalPaise)} />
        </View>)}
      </>}
      <Button title={t.close} secondary onPress={close} />
    </ScrollView>
  </Modal>;
}
