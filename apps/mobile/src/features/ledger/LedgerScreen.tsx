import React, { useState } from "react";
import { Pressable, Text, View } from "react-native";
import { rupees } from "../funds/client";
import { en } from "../payments/en";
import type { ScreenProps } from "../payments/session";
import { Page, Row, s, useRead, color } from "../payments/ui";

type Props = ScreenProps & { onBack: () => void };
const types = { ALL: en.allTypes, CONTRIBUTION: en.contributions, ADVANCE_IN: en.advances };
type Filter = keyof typeof types;

export function LedgerScreen(props: Props) {
  if (props.session.fundId !== props.fundId)
    return (
      <Page title={en.denied} back={props.onBack}>
        {null}
      </Page>
    );
  return <Ledger key={props.session.instance} {...props} />;
}

function Ledger({ session, online, onBack }: Props) {
  const { data, indicator } = useRead(session.ledger, online);
  const [filter, setFilter] = useState<Filter>("ALL");
  const [expanded, setExpanded] = useState<string>();
  const rows = data?.entries.filter((row) => filter === "ALL" || row.entryType === filter);
  return (
    <Page title={en.ledgerTitle} back={onBack}>
      {data && (
        <>
          <View style={{ backgroundColor: color.deep, borderRadius: 22, padding: 20, marginBottom: 20 }}>
            <Text style={[s.body, { color: "#c4f2db" }]}>{en.cash}</Text>
            <Text numberOfLines={1} adjustsFontSizeToFit style={[s.amount, { color: "white" }]}>
              {rupees(data.cashPaise)}
            </Text>
          </View>
          <Text style={s.heading}>{en.posted}</Text>
          {!!data.entries.length && (
            <View style={{ flexDirection: "row", flexWrap: "wrap", gap: 6 }}>
              {(Object.keys(types) as Filter[]).map((type) => (
                <Pressable
                  accessibilityRole="button"
                  accessibilityState={{ selected: filter === type }}
                  key={type}
                  onPress={() => {
                    setFilter(type);
                    setExpanded(undefined);
                  }}
                  style={{
                    minHeight: 46,
                    borderRadius: 18,
                    justifyContent: "center",
                    paddingHorizontal: 10,
                    backgroundColor: filter === type ? color.soft : color.paper,
                  }}
                >
                  <Text
                    style={[
                      s.small,
                      { color: filter === type ? color.leaf : color.muted, fontWeight: "600" },
                    ]}
                  >
                    {types[type]}
                  </Text>
                </Pressable>
              ))}
            </View>
          )}
          {rows?.length === 0 && (
            <Text style={s.body}>{data.entries.length ? en.noMatches : en.noEntries}</Text>
          )}
          {rows?.map((row) => {
            const contribution = row.entryType === "CONTRIBUTION";
            const advance = row.entryType === "ADVANCE_IN";
            const incoming = contribution || advance;
            const open = row.id === expanded;
            return (
              <View key={row.id}>
                <Pressable
                  style={s.row}
                  accessibilityRole="button"
                  accessibilityState={{ expanded: open }}
                  onPress={() => setExpanded(open ? undefined : row.id)}
                >
                  <View
                    style={{
                      width: 44,
                      height: 44,
                      alignItems: "center",
                      justifyContent: "center",
                      backgroundColor: color.soft,
                      borderRadius: 22,
                    }}
                  >
                    <Text style={[s.link, { fontSize: 22 }]}>{incoming ? "↓" : "·"}</Text>
                  </View>
                  <View style={{ flex: 1 }}>
                    <Text style={s.strong}>
                      {contribution ? en.contribution : advance ? en.advance : en.other}
                    </Text>
                    <Text style={s.small}>{row.effectiveDate ?? en.hidden}</Text>
                  </View>
                  <Text style={[s.link, { flexShrink: 1 }]}>
                    {incoming ? "+" : ""}
                    {rupees(row.amountPaise)}
                  </Text>
                </Pressable>
                {open && (
                  <View style={s.note}>
                    <Row label={en.effective} value={row.effectiveDate ?? en.hidden} />
                    <Row label={en.entryId} value={row.id} />
                  </View>
                )}
              </View>
            );
          })}
        </>
      )}
      {indicator}
    </Page>
  );
}
