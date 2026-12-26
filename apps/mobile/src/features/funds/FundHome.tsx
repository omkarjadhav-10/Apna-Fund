import React, { useEffect, useState } from "react";
import { ActivityIndicator, Pressable, StyleSheet, Text, View } from "react-native";
import { en } from "../../en";
import { Dashboard, FundScreenProps, rupees } from "./client";

export function FundHome({ client, role }: FundScreenProps) {
  const [data, setData] = useState<Dashboard>();
  const [error, setError] = useState("");
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    let current = true;
    client.dashboard().then(result => {
      if (current) setData(result);
    }).catch(reason => {
      if (!current) return;
      if (reason.message === "401") setError(en.denied);
      else if (["403", "404"].includes(reason.message)) setError(en.noAccess);
      else setError(en.failed);
    });
    return () => { current = false; };
  }, [client, attempt]);

  if (error) return <View>
    <Text accessibilityRole="alert" style={s.error}>{error}</Text>
    {error === en.failed && <Pressable accessibilityRole="button" style={s.row}
      onPress={() => { setError(""); setAttempt(attempt + 1); }}>
      <Text style={s.amount}>{en.retry}</Text>
    </Pressable>}
  </View>;
  if (!data) return <ActivityIndicator color="#086B56" />;

  return <>
    <Text style={s.role}>{en.roles[role]}</Text>
    <View style={s.balance}>
      <Text style={s.label}>{en.total}</Text>
      <Text style={s.total}>{rupees(data.totalPaise)}</Text>
      <Text style={s.label}>{en.cash}   {rupees(data.cashPaise)}</Text>
    </View>
    <View style={s.row}>
      <Text style={s.amount}>{en.dues}</Text>
      <Text style={s.amount}>{rupees(data.duesPaise)}</Text>
    </View>
  </>;
}

const s = StyleSheet.create({
  balance: { backgroundColor: "#103E38", borderRadius: 22, padding: 22, gap: 10 },
  total: { color: "white", fontWeight: "700", fontSize: 36 },
  label: { color: "#C4F2DB", fontSize: 17 },
  row: { flexDirection: "row", flexWrap: "wrap", justifyContent: "space-between", paddingVertical: 16 },
  amount: { color: "#142E2B", fontSize: 19, fontWeight: "600" },
  role: { color: "#48645D", fontSize: 17 },
  error: { color: "#963613", fontSize: 16 },
});
