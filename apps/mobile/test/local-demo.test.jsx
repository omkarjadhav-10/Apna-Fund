import React from "react";
import { request } from "node:https";
import { View } from "react-native";
import { act, configure, fireEvent, render, within } from "@testing-library/react-native";
import { AppShell } from "../App";
import { base, createAppSession } from "../src/api";

jest.mock("expo-network", () => ({
  useNetworkState: () => ({ isConnected: true, isInternetReachable: true }),
}));
jest.mock("expo-crypto", () => {
  const { submitKey, confirmKey } = require("../../../contracts/seed.json");
  return { randomUUID: jest.fn().mockReturnValueOnce(submitKey).mockReturnValueOnce(confirmKey) };
});

const seed = require("../../../contracts/seed.json");

// Only the emulator address and native boundaries change. Keep TLS verification on.
function localFetch(url, { method, headers, body, signal }) {
  if (!url.startsWith(base + "/")) throw new Error("Unexpected destination");
  return new Promise((resolve, reject) => {
    const req = request(url.replace("10.0.2.2", "127.0.0.1"), { method, headers }, res => {
      let data = "";
      res.setEncoding("utf8");
      res.on("data", chunk => { data += chunk; });
      res.on("error", reject);
      res.on("end", () => resolve({
        status: res.statusCode, ok: res.statusCode >= 200 && res.statusCode < 300, json: () => JSON.parse(data),
      }));
    });
    req.on("error", reject);
    signal.addEventListener("abort", () => req.destroy(new Error("Timed out")));
    req.end(body);
  });
}

function device() {
  let token = null;
  const auth = createAppSession({
    save: async value => { token = value; },
    load: async () => token,
    clear: async () => { token = null; },
  });
  return { auth, cleared: () => token === null };
}

async function signIn(root, role, client) {
  const view = within(root.getByTestId(role));
  const press = async label => {
    const button = await view.findByText(label);
    await act(async () => { await fireEvent.press(button); });
  };
  await press(role);
  await press("Demo Fund");
  await view.findByText("Total fund");
  async function logout() {
    await press("Sign out");
    await view.findByText("Local test accounts");
    expect(client.cleared()).toBe(true);
  }
  return { view, press, logout };
}

const demo = process.env.APNA_LOCAL_DEMO === "1" ? test : test.skip;
demo("M7 independent member and admin sessions post one local contribution", async () => {
  configure({ asyncUtilTimeout: 25000 });
  const transport = jest.spyOn(global, "fetch").mockImplementation(localFetch);
  try {
    const first = device();
    const second = device();
    const root = render(<>
      <View testID="Member"><AppShell auth={first.auth} /></View>
      <View testID="Admin"><AppShell auth={second.auth} /></View>
    </>);
    const member = await signIn(root, "Member", first);
    expect(member.view.queryByText("Pending review")).toBeNull();
    const admin = await signIn(root, "Admin", second);
    await admin.press("Pending review");
    await admin.view.findByText("No payments are waiting for review.");
    await member.press("View ledger");
    await member.view.findByText("No confirmed entries yet.");
    fireEvent.press(member.view.getByLabelText("Back"));
    await member.press("Pay ₹700");
    await member.view.findByDisplayValue("700");
    await member.press("Enter payment details");
    fireEvent.changeText(member.view.getByLabelText("UPI reference number"), seed.reference);
    fireEvent.changeText(member.view.getByLabelText("Payment date"), seed.paidOn);
    await member.press("Submit for review");
    await member.view.findByText("Submitted for review");
    await member.press("View payments");
    await member.press("Submitted");
    expect(member.view.queryByText("Confirm payment")).toBeNull();
    await admin.press("Refresh");
    await admin.press("Submitted");
    await admin.view.findByText("2612 1000 0123");
    await admin.press("Confirm payment");
    await admin.view.findByText("Confirmed");
    await admin.press("Done");
    await member.press("View payments");
    fireEvent.press(member.view.getByLabelText("Back"));
    for (const client of [admin, member]) {
      await client.press("Switch fund");
      await client.view.findByText("My Funds");
      await client.press("Demo Fund");
      await client.view.findByText("Your dues are paid.");
      await client.press("View ledger");
      await client.view.findByText("+₹700");
      expect(client.view.getAllByText("Monthly contribution")).toHaveLength(1);
      fireEvent.press(client.view.getByLabelText("Back"));
      await client.logout();
    }
  } finally {
    transport.mockRestore();
  }
}, 180000);
