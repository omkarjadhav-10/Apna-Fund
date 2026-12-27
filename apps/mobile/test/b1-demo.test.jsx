import React from "react";
import { randomUUID } from "node:crypto";
import { View } from "react-native";
import { act, configure, fireEvent, render, waitFor, within } from "@testing-library/react-native";
import { AppShell } from "../App";
import { device, localFetch } from "./local-transport";
import { labels as setup } from "../src/features/funds/setup";
import { opening } from "../src/features/funds/openingText";
import { invitations, offline } from "../src/features/funds/invitationText";
import { catchUp } from "../src/features/funds/catchUpText";
import { indiaDate } from "../src/features/funds/catchUpQuote";
import { rupees } from "../src/features/funds/client";
import { en } from "../src/en";

let mockOnline = true;
jest.mock("expo-network", () => ({
  useNetworkState: () => ({ isConnected: mockOnline, isInternetReachable: mockOnline }),
}));
jest.mock("expo-crypto", () => ({ randomUUID: () => require("node:crypto").randomUUID() }));

function controls(root, id) {
  const view = within(root.getByTestId(id));
  const press = async label => {
    const button = label === setup.done ? await view.findByRole("button", { name: label })
      : await view.findByText(label);
    await waitFor(() => expect(button).toBeEnabled());
    await act(async () => { fireEvent.press(button); });
  };
  const fill = (label, value) => fireEvent.changeText(view.getByLabelText(label), value);
  return { view, press, fill };
}

const demo = process.env.APNA_B1_DEMO === "1" ? test : test.skip;
demo("B1-M7 separate creator and invitee sessions through activation", async () => {
  configure({ asyncUtilTimeout: 30000 });
  const transport = jest.spyOn(global, "fetch").mockImplementation(localFetch);
  const owner = device();
  const guest = device();
  const name = "Circle " + randomUUID().slice(0, 8);
  const date = "2026-01-15";
  const app = () => <>
    <View testID="owner"><AppShell auth={owner.auth} /></View>
    <View testID="guest"><AppShell auth={guest.auth} /></View>
  </>;
  try {
    const root = render(app());
    const a = controls(root, "owner");
    const b = controls(root, "guest");
    await a.press(en.accounts.outsider);
    await b.press(en.accounts.admin);
    await b.view.findByText(en.funds);
    await a.press(setup.create);
    for (const [field, value] of [
      [setup.name, name], [setup.date, date], [setup.monthly, "700"],
      [setup.interest, "1"], [setup.limit, "10000"], [setup.deadline, "10"],
    ]) a.fill(field, value);
    await a.press(setup.review);
    await a.press(setup.save);
    await a.view.findByText(setup.saved);
    await a.press(setup.done);
    await a.view.findByText(name);
    expect(b.view.queryByText(name)).toBeNull();

    fireEvent.press(a.view.getByLabelText(offline.title + ", " + name));
    await a.view.findByText(offline.empty);
    a.fill(offline.name, "Local guest");
    await a.press(offline.add);
    await a.press(offline.link);
    a.fill(invitations.email, "local-admin@example.invalid");
    await a.press(invitations.generate);
    await a.view.findByText(invitations.ready);
    const code = a.view.getByText(/^[a-f0-9-]{36}$/).props.children;
    await b.press(invitations.accept);
    b.fill(invitations.code, code);
    await b.press(invitations.join);
    await b.view.findByText(invitations.joined);
    await b.press(invitations.done);
    await b.view.findByText(name);
    expect(b.view.queryByRole("button", { name: new RegExp("^" + name) })).toBeNull();
    await a.press(invitations.done);
    await a.view.findByText(offline.linked);
    await a.press(invitations.done);

    await a.press(name);
    await a.press(opening.start);
    await a.view.findByText(opening.enter);
    mockOnline = false;
    root.rerender(app());
    expect(a.view.getByText(opening.enter)).toBeDisabled();
    mockOnline = true;
    root.rerender(app());
    await a.view.findByText(opening.enter);
    await waitFor(() => expect(a.view.getByText(opening.enter)).toBeEnabled());
    await a.press(opening.enter);
    a.fill(opening.cutoff, date);
    a.fill(opening.cash, "4000");
    a.fill(opening.contributions, "10000");
    await a.press(opening.add);
    a.fill(opening.principal, "6000");
    a.fill(opening.rate, "1");
    a.fill(opening.due, "2027-01-15");
    await a.press(opening.preview);
    await a.press(opening.entry);
    await a.view.findByText(opening.confirm);
    expect(a.view.queryByText(opening.live)).toBeNull();
    await a.press(opening.confirm);
    await a.press(opening.seal);
    await a.press(opening.live);
    await a.view.findByText(en.signOut);
    await a.press(name);
    await a.view.findByText("Total fund");
    await a.view.findByText("₹10,000");
    await a.view.findByText("₹4,000");
    await a.view.findByText("₹6,000");
    await a.press(en.signOut);
    await a.view.findByText(en.test);
    expect(owner.cleared()).toBe(true);
    expect(guest.cleared()).toBe(false);
    // Remount with the invitee's independent refresh store after the fund goes Live.
    root.rerender(<View />);
    root.rerender(app());
    await within(root.getByTestId("owner")).findByText(en.test);
    const restored = controls(root, "guest");
    await restored.view.findByText(name);
    expect(restored.view.queryByRole("button", { name: new RegExp("^" + name) })).toBeNull();
    fireEvent.press(restored.view.getByLabelText(catchUp.view + ", " + name));
    await restored.view.findByText(catchUp.history);
    const today = indiaDate();
    const months = (Number(today.slice(0, 4)) - 2026) * 12 + Number(today.slice(5, 7));
    // One rate here, so both the period subtotal and total equal the full catch-up.
    expect(restored.view.getAllByText(rupees(String(months * 70000)))).toHaveLength(2);
    expect(restored.view.queryByText("Total fund")).toBeNull();
    await restored.press(catchUp.close);
    await restored.press(en.signOut);
    await restored.view.findByText(en.test);
    expect(guest.cleared()).toBe(true);
  } finally {
    mockOnline = true;
    transport.mockRestore();
  }
}, 300000);
