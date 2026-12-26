import { rupees as money } from "../funds/client";
import React from "react";
import { Text, View } from "react-native";
import { SvgXml } from "react-native-svg";
import { en } from "../payments/en";
import { type ScreenProps } from "../payments/session";
import { Button, Page, Row, s, useRead } from "../payments/ui";
import { engraving } from "./engraving";

type Props = ScreenProps & {
  reviewer?: boolean;
  onLedger?: () => void;
  fundName?: string;
  onPay: () => void;
  onReview: () => void;
};

export function HomeScreen(props: Props) {
  if (props.session.fundId !== props.fundId) return <Page title={en.denied}>{null}</Page>;
  return <Home key={props.session.instance} {...props} />;
}

function Home({ onLedger, reviewer, fundName, onPay, onReview, session, online }: Props) {
  const { data, indicator, ready } = useRead(session.dashboard, online);
  const pending = session.pending();
  const total = BigInt(data?.totalPaise ?? 0);
  const cash = BigInt(data?.cashPaise ?? 0);
  const cashShare = total ? Number((cash * 10000n) / total) / 100 : 0;
  const content = (
    <>
      {data && (
        <>
          <View
            style={{
              marginHorizontal: -4,
              borderRadius: 22,
              overflow: "hidden",
              backgroundColor: "#103e38",
              padding: 20,
              marginBottom: 26,
              minHeight: 194,
            }}
          >
            <View
              pointerEvents="none"
              accessibilityElementsHidden
              importantForAccessibility="no-hide-descendants"
            >
              {engraving.map((xml, i) => (
                <View key={i} style={{ position: "absolute", top: -49 - 7 * i, right: -63 - 9 * i }}>
                  <SvgXml xml={xml} />
                </View>
              ))}
            </View>
            <Text style={[s.body, { color: "#c4f2db" }]}>{en.total}</Text>
            <Text adjustsFontSizeToFit numberOfLines={1} style={[s.amount, { color: "white" }]}>
              {money(data.totalPaise)}
            </Text>
            <View style={{ height: 5, backgroundColor: "#639a89", borderRadius: 3, marginVertical: 12 }}>
              <View
                style={{
                  height: 5,
                  width: (cashShare + "%") as `${number}%`,
                  backgroundColor: "#c4f2db",
                  borderRadius: 3,
                }}
              />
            </View>
            <View style={{ flexDirection: "row", gap: 12 }}>
              {[
                [en.cash, data.cashPaise],
                [en.loans, String(total - cash)],
              ].map(([label, amount]) => (
                <View key={label} style={{ flex: 1 }}>
                  <Text style={[s.small, { color: "#d6eee5" }]}>{label}</Text>
                  <Text
                    adjustsFontSizeToFit
                    numberOfLines={1}
                    style={[s.heading, { color: "white", marginBottom: 0 }]}
                  >
                    {money(amount)}
                  </Text>
                </View>
              ))}
            </View>
          </View>
          <Text style={s.heading}>{en.dues}</Text>
          <Row label={en.contribution} value={money(data.duesPaise)} />
          {pending && <Text style={s.warning}>{en.pendingRetry}</Text>}
          {pending || BigInt(data.duesPaise) > 0n ? (
            <Button
              title={pending ? en.resume : en.pay + " " + money(data.duesPaise)}
              disabled={!ready}
              onPress={onPay}
            />
          ) : (
            <Text style={[s.link, { marginTop: 16 }]}>{en.clear}</Text>
          )}
          {onLedger && <Button secondary title={en.viewLedger} onPress={onLedger} />}
          {(reviewer || session.hasReceipts()) && (
            <Button title={reviewer ? en.pending : en.see} secondary onPress={onReview} />
          )}
        </>
      )}
      {indicator}
    </>
  );
  return fundName ? <Page title={fundName}>{content}</Page> : content;
}
