import React from "react";
import { View } from "react-native";
import { fireEvent, render, screen, within, waitFor } from "@testing-library/react-native";
import { FundHome } from "../home/FundHome";
import { createFundClient } from "../funds/client";

jest.mock("expo-network", () => ({
  useNetworkState: () => ({ isConnected: true, isInternetReachable: true }),
}));
jest.mock("expo-crypto", () => ({ randomUUID: () => "confirmation-key" }));
jest.setTimeout(20000);

const pending = {
  id: "p1",
  status: "SUBMITTED",
  amountPaise: "70000",
  paidOn: "2026-12-10",
  upiRef: "261210000123",
};
const entry = {
  id: "entry1",
  entryType: "CONTRIBUTION",
  effectiveDate: pending.paidOn,
  amountPaise: "70000",
};

test("T12 two sessions refresh to one posting after independent confirmation", async () => {
  let posted = false,
    writes = 0;
  function client(admin: boolean) {
    return createFundClient("demo", async (path, init) => {
      if (path.endsWith("/dashboard"))
        return {
          cashPaise: posted ? "70000" : "0",
          totalPaise: posted ? "70000" : "0",
          duesPaise: admin || posted ? "0" : "70000",
        };
      if (path.endsWith("/ledger")) return { items: posted ? [entry] : [] };
      if (path.endsWith("/payments"))
        return { items: [{ ...pending, status: posted ? "CONFIRMED" : "SUBMITTED" }] };
      expect(admin).toBe(true);
      expect(path).toBe("/funds/demo/payments/p1/confirm");
      expect(init.headers).toEqual({ "Idempotency-Key": "confirmation-key" });
      writes++;
      posted = true;
      return { ...pending, status: "CONFIRMED" };
    });
  }
  render(
    <View>
      <View testID="member">
        <FundHome fundId="demo" client={client(false)} role="MEMBER" />
      </View>
      <View testID="admin">
        <FundHome fundId="demo" client={client(true)} role="ADMIN" />
      </View>
    </View>,
  );
  const member = within(screen.getByTestId("member"));
  const admin = within(screen.getByTestId("admin"));
  fireEvent.press(await member.findByText("View ledger"));
  await member.findByText("No confirmed entries yet.");

  fireEvent.press(await admin.findByText("Pending review"));
  fireEvent.press(await admin.findByText("Submitted"));
  fireEvent.press(await admin.findByText("Confirm payment"));
  await admin.findByText("Confirmed");
  fireEvent.press(admin.getByText("View ledger"));
  await admin.findByText("+₹700");
  fireEvent.press(member.getByText("Refresh"));
  await member.findByText("+₹700");
  for (const view of [admin, member]) {
    expect(view.getAllByText("+₹700")).toHaveLength(1);
    expect(view.getByText("₹700")).toBeTruthy();
    expect(view.queryByText(pending.upiRef)).toBeNull();
  }
  fireEvent.press(member.getByText("Advances"));
  expect(member.getByText("No matching entries.")).toBeTruthy();
  fireEvent.press(member.getByText("All transactions"));
  fireEvent.press(member.getByText("+₹700"));
  expect(member.getByText("entry1")).toBeTruthy();
  expect(writes).toBe(1);
});

test("an ineligible reviewer gets no successful receipt", async () => {
  const client = createFundClient("demo", async (path) => {
    if (path.endsWith("/dashboard")) return { cashPaise: "0", totalPaise: "0", duesPaise: "0" };
    if (path.endsWith("/payments")) return { items: [pending] };
    throw new Error("403");
  });
  render(<FundHome fundId="demo" client={client} role="ADMIN" />);
  fireEvent.press(await screen.findByText("Pending review"));
  fireEvent.press(await screen.findByText("Submitted"));
  fireEvent.press(await screen.findByText("Confirm payment"));
  await waitFor(() => expect(screen.getByText("An independent reviewer is required.")).toBeTruthy());
  expect(screen.queryByText("Confirmed")).toBeNull();
});
