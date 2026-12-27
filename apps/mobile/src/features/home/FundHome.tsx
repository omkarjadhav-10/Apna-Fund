import React, { useMemo, useState } from "react";
import { Modal, Text, View } from "react-native";
import { randomUUID } from "expo-crypto";
import { useNetworkState } from "expo-network";
import { canOpenReview, reviewQueue, type FundScreenProps } from "../funds/client";
import { en } from "../../en";
import { LedgerScreen } from "../ledger/LedgerScreen";
import { Charges } from "../funds/Charges";
import { CashPayments } from "../funds/CashPayments";
import { HomeScreen } from "./HomeScreen";
import { PayScreen } from "../payments/PayScreen";
import { ReviewScreen } from "../payments/ReviewScreen";
import { createSession } from "../payments/session";
import { s } from "../payments/ui";

// Keep the intent on the selected client while Pay and Review mount and unmount.
export function FundHome({ fundId, client, role }: FundScreenProps) {
  const session = useMemo(() => createSession(fundId, client, randomUUID), [fundId, client]);
  const [revision, reload] = useState(0);
  const reviewer = canOpenReview(role);
  const loadQueue = useMemo(
    () => (reviewer ? () => reviewQueue({ role, client }) : session.myPending),
    [client, role, session, reviewer],
  );
  const [page, setPage] = useState<"home" | "pay" | "review" | "ledger">("home");
  const network = useNetworkState();
  const online = network.isConnected === true && network.isInternetReachable !== false;
  const today = new Date(Date.now() + 330 * 60000).toISOString().slice(0, 10);
  const props = {
    fundId,
    session,
    today,
    online,
    onLedger: () => setPage("ledger"),
    onReview: () => setPage("review"),
    onBack: () => setPage("home"),
  };

  return (
    <>
      <Text style={s.link}>{en.roles[role]}</Text>
      {page === "home" ? (
        <>
          <HomeScreen key={revision} {...props} reviewer={reviewer} onPay={() => setPage("pay")} />
          <CashPayments key={fundId} client={client} online={online} refreshHome={() => reload(v => v + 1)} />
        </>
      ) : (
        <Modal visible animationType="slide" onRequestClose={props.onBack}>
          <View style={s.page}>
            {page === "ledger" ? (
              <LedgerScreen {...props} />
            ) : page === "pay" ? (
              <PayScreen {...props} />
            ) : (
              <ReviewScreen {...props} reviewer={reviewer} loadQueue={loadQueue} />
            )}
          </View>
        </Modal>
      )}
      <Charges key={fundId} client={client} online={online} refreshHome={() => reload(v => v + 1)} />
    </>
  );
}
