import React, { useEffect, useState } from "react";
import { ActivityIndicator, Pressable, ScrollView, StyleSheet, Text, View } from "react-native";
import { en } from "./en";
import { statusOf } from "./session";

export const color = {
  ink: "#142e2b",
  deep: "#103e38",
  leaf: "#006c57",
  soft: "#e6f2eb",
  muted: "#526b65",
  line: "#dfe6e1",
  paper: "#fafbf8",
  warning: "#995000",
};
export const s = StyleSheet.create({
  page: { flex: 1, backgroundColor: color.paper },
  content: { flexGrow: 1, paddingHorizontal: 24, paddingTop: 14, paddingBottom: 28 },
  header: { flexDirection: "row", alignItems: "center", minHeight: 52, marginBottom: 16 },
  title: { fontSize: 25, lineHeight: 32, fontWeight: "700", letterSpacing: -0.8, color: color.ink, flex: 1 },
  heading: { fontSize: 19, fontWeight: "700", color: color.ink, marginBottom: 8 },
  amount: { fontSize: 40, fontWeight: "700", letterSpacing: -1.6, color: color.deep, marginVertical: 6 },
  body: { fontSize: 16, lineHeight: 23, color: color.muted },
  strong: { fontSize: 16, fontWeight: "600", color: color.ink },
  small: { fontSize: 13, lineHeight: 19, color: color.muted },
  link: { fontWeight: "700", fontSize: 16, color: color.leaf },
  field: {
    borderWidth: 1,
    borderColor: "#b7cec3",
    backgroundColor: "white",
    padding: 15,
    minHeight: 54,
    fontSize: 17,
    color: color.ink,
    borderRadius: 13,
    marginTop: 7,
    marginBottom: 18,
  },
  row: {
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "space-between",
    minHeight: 50,
    paddingVertical: 12,
    borderBottomWidth: 1,
    borderColor: color.line,
    gap: 10,
  },
  note: { backgroundColor: color.soft, borderRadius: 16, padding: 16, gap: 5, marginVertical: 16 },
  warning: { color: color.warning, fontSize: 15, lineHeight: 21, marginVertical: 8 },
  button: {
    minHeight: 54,
    alignItems: "center",
    justifyContent: "center",
    borderRadius: 15,
    backgroundColor: color.deep,
    marginTop: 12,
    padding: 12,
  },
  bottom: { marginTop: "auto", paddingTop: 24 },
});

export function Button({
  title,
  onPress,
  disabled,
  secondary,
}: {
  title: string;
  onPress: () => void;
  disabled?: boolean;
  secondary?: boolean;
}) {
  return (
    <Pressable
      accessibilityRole="button"
      disabled={disabled}
      accessibilityState={{ disabled: !!disabled }}
      onPress={onPress}
      style={({ pressed }) => [
        s.button,
        secondary && { backgroundColor: color.soft },
        { opacity: disabled ? 0.48 : pressed ? 0.8 : 1 },
      ]}
    >
      <Text style={[s.link, { color: secondary ? color.leaf : "white", fontSize: 17 }]}>{title}</Text>
    </Pressable>
  );
}

export function Page({
  title,
  back,
  children,
}: {
  title: string;
  back?: () => void;
  children: React.ReactNode;
}) {
  return (
    <ScrollView
      style={s.page}
      contentContainerStyle={s.content}
      keyboardShouldPersistTaps="handled"
      automaticallyAdjustKeyboardInsets
    >
      <View style={s.header}>
        {back && (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={en.back}
            onPress={back}
            style={{ minWidth: 46, minHeight: 48, justifyContent: "center" }}
          >
            <Text style={{ fontSize: 27, color: color.ink }}>←</Text>
          </Pressable>
        )}
        <Text accessibilityRole="header" style={s.title}>
          {title}
        </Text>
      </View>
      {children}
    </ScrollView>
  );
}

export function Row({ label, value }: { label: string; value: string }) {
  return (
    <View style={s.row}>
      <Text style={s.body}>{label}</Text>
      <Text selectable style={[s.strong, { flexShrink: 1, textAlign: "right" }]}>
        {value}
      </Text>
    </View>
  );
}

export function useRead<T>(load: () => Promise<T>, online: boolean) {
  const [version, setVersion] = useState(0);
  const [state, set] = useState<{
    data?: T;
    busy: boolean;
    denied?: boolean;
    failed?: boolean;
    time?: string;
  }>({ busy: online });
  useEffect(() => {
    let active = true;
    if (!online) {
      set((old) => ({ ...old, busy: false }));
      return;
    }
    set((old) => ({ ...old, busy: true }));
    load()
      .then((data) => {
        if (active)
          set({
            data,
            busy: false,
            time: new Date().toLocaleTimeString("en-IN", { hour: "2-digit", minute: "2-digit" }),
          });
      })
      .catch((error) => {
        if (!active) return;
        if ([401, 403, 404].includes(statusOf(error) ?? 0)) set({ busy: false, denied: true });
        else set((old) => ({ ...old, busy: false, failed: true }));
      });
    return () => {
      active = false;
    };
  }, [load, online, version]);
  const refresh = () => setVersion((v) => v + 1);
  const message = state.denied
    ? en.denied
    : !online
      ? en.offline
      : state.failed
        ? state.data
          ? en.stale
          : en.error
        : undefined;
  const indicator = (
    <View accessibilityLiveRegion="polite">
      {message && <Text style={s.warning}>{message}</Text>}
      {state.busy ? (
        <ActivityIndicator accessibilityLabel={en.loading} color={color.leaf} />
      ) : (
        <View style={{ flexDirection: "row", justifyContent: "space-between", alignItems: "center" }}>
          <Text style={s.small}>{state.time ? en.synced + " " + state.time : ""}</Text>
          {online && !state.denied && (
            <Pressable
              accessibilityRole="button"
              onPress={refresh}
              style={{ minHeight: 48, justifyContent: "center" }}
            >
              <Text style={s.link}>{state.failed ? en.retry : en.refresh}</Text>
            </Pressable>
          )}
        </View>
      )}
    </View>
  );
  return { data: state.data, ready: online && !!state.data && !state.busy && !message, indicator, refresh };
}
