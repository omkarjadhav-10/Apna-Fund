import React from "react";
import { fireEvent, render, screen, waitFor } from "@testing-library/react-native";
import { FundHome } from "../home/FundHome";
import { HomeScreen } from "../home/HomeScreen";
import { PayScreen } from "./PayScreen";
import { ReviewScreen } from "./ReviewScreen";
import { createSession } from "./session";

import { createFundClient } from "../funds/client";
type Transport = Parameters<typeof createFundClient>[1];

jest.mock("expo-network", () => ({
  useNetworkState: () => ({ isConnected: true, isInternetReachable: true }),
}));
jest.mock("expo-crypto", () => ({ randomUUID: () => "fixture-key" }));

jest.setTimeout(20000);

const balances = { cashPaise: "0", totalPaise: "0", duesPaise: "70000" };
const payment = {
  id: "p1",
  status: "SUBMITTED",
  amountPaise: "70000",
  upiRef: "261210000123",
  paidOn: "2026-12-10",
};
const props = (request: Transport) => ({
  fundId: "demo",
  session: createSession("demo", createFundClient("demo", request), () => "fixed-key"),
  today: "2026-12-10",
  online: true,
  onBack: jest.fn(),
  onReview: jest.fn(),
  onPay: jest.fn(),
  fundName: "Demo Fund",
});

test("T11 member enters a reference, loses response, retries and sees pending status", async () => {
  const writes: RequestInit[] = [];
  let reject!: (reason: Error) => void;
  const p = props(async (path, init) => {
    if (path.endsWith("/dashboard")) return balances;
    if (!init.method) return { items: [payment] };
    writes.push(init);
    if (writes.length === 1)
      return new Promise((_, fail) => {
        reject = fail;
      });
    return payment;
  });
  const view = render(<PayScreen {...p} />);
  await screen.findByDisplayValue("700");
  fireEvent.press(screen.getByText("Enter payment details"));
  fireEvent.press(screen.getByText("Submit for review"));
  expect(screen.getByText(/Check the 12 digits/)).toBeTruthy();
  fireEvent.changeText(screen.getByLabelText("UPI reference number"), payment.upiRef);
  fireEvent.press(screen.getByText("Submit for review"));
  expect(screen.getByText("Submitting…")).toBeDisabled();
  reject(new Error("timeout"));
  await screen.findByText("Retry submission");
  view.unmount();
  render(<PayScreen {...p} />);
  await screen.findByDisplayValue(payment.upiRef);
  fireEvent.press(screen.getByText("Retry submission"));
  await screen.findByText("Submitted for review");
  expect(writes).toHaveLength(2);
  expect(writes[0]).toEqual(writes[1]);
  expect(writes[0].headers).toMatchObject({ "Idempotency-Key": "fixed-key" });
  fireEvent.press(screen.getByText("View payments"));
  expect(p.onReview).toHaveBeenCalledTimes(1);
});

test("T19 going offline blocks payment and switching funds hides balances", async () => {
  const p = props(async () => balances);
  const view = render(<HomeScreen {...p} />);
  await screen.findByText("Pay ₹700");
  fireEvent.press(screen.getByText("Pay ₹700"));
  expect(p.onPay).toHaveBeenCalledTimes(1);
  view.rerender(<HomeScreen {...p} online={false} />);
  expect(screen.getByText("Pay ₹700")).toBeDisabled();
  view.rerender(<HomeScreen {...p} fundId="other" />);
  expect(screen.queryByText("Pay ₹700")).toBeNull();
});

test("review lists pending items only and preserves server masking", async () => {
  const p = props(async () => ({
    items: [
      { ...payment, upiRef: "********0123" },
      { ...payment, id: "p2", status: "CONFIRMED" },
    ],
  }));
  render(<ReviewScreen {...p} loadQueue={p.session.payments} reviewer={false} />);
  fireEvent.press(await screen.findByText("Submitted"));
  expect(screen.getByText("********0123")).toBeTruthy();
  expect(screen.queryByText(payment.upiRef)).toBeNull();
});

test("failure can refresh to an empty list and access denial clears cached content", async () => {
  let step = 0;
  const p = props(async () => {
    if (++step === 1) throw new Error("offline");
    if (step === 2) return { items: [] };
    throw { status: 404 };
  });
  render(<ReviewScreen {...p} loadQueue={p.session.payments} reviewer />);
  fireEvent.press(await screen.findByText("Try again"));
  await screen.findByText("No payments are waiting for review.");
  fireEvent.press(screen.getByText("Refresh"));
  await waitFor(() => expect(screen.getByText("You don’t have access to this fund.")).toBeTruthy());
  expect(screen.queryByText("No payments are waiting for review.")).toBeNull();
});

test("a 422 keeps the draft editable and a corrected intent gets a new key", async () => {
  let count = 0;
  const keys: string[] = [];
  const client = createFundClient("demo", async (path, options) => {
    if (!options.method) return balances;
    keys.push((options.headers as Record<string, string>)["Idempotency-Key"]);
    if (keys.length === 1) throw new Error("422");
    return payment;
  });
  const p = props(async () => balances);
  render(<PayScreen {...p} session={createSession("demo", client, () => String(++count))} />);
  await screen.findByDisplayValue("700");
  fireEvent.press(screen.getByText("Enter payment details"));
  fireEvent.changeText(screen.getByLabelText("UPI reference number"), "261210000124");
  fireEvent.press(screen.getByText("Submit for review"));
  await screen.findByText("Check the payment details and try again.");
  expect(screen.getByDisplayValue("261210000124")).toBeEnabled();
  fireEvent.changeText(screen.getByLabelText("UPI reference number"), payment.upiRef);
  fireEvent.press(screen.getByText("Submit for review"));
  await screen.findByText("Submitted for review");
  expect(keys).toEqual(["1", "2"]);
});

test("M5 selected fund opens Pay and shows the pending item after submitting", async () => {
  let posted = false;
  const client = createFundClient("demo", async (path, options) => {
    if (path.endsWith("/dashboard")) return balances;
    if (options.method === "POST") {
      posted = true;
      return payment;
    }
    return { items: posted ? [payment] : [] };
  });
  render(<FundHome fundId="demo" client={client} role="MEMBER" />);
  fireEvent.press(await screen.findByText("Pay ₹700"));
  await screen.findByDisplayValue("700");
  fireEvent.press(screen.getByText("Enter payment details"));
  fireEvent.changeText(screen.getByLabelText("UPI reference number"), payment.upiRef);
  fireEvent.press(screen.getByText("Submit for review"));
  await screen.findByText("Submitted for review");
  fireEvent.press(screen.getByText("View payments"));
  expect(await screen.findByText("Submitted")).toBeTruthy();
});

test("M6 only reviewers can enter the pending queue from Home", async () => {
  const client = createFundClient("demo", async (path) =>
    path.endsWith("/dashboard") ? balances : { items: [payment] },
  );
  const view = render(<FundHome fundId="demo" client={client} role="MEMBER" />);
  await screen.findByText("Pay ₹700");
  expect(screen.queryByText("Pending review")).toBeNull();
  view.rerender(<FundHome fundId="demo" client={client} role="ADMIN" />);
  fireEvent.press(await screen.findByText("Pending review"));
  fireEvent.press(await screen.findByText("Submitted"));
  expect(screen.getByText("Verify payment")).toBeTruthy();
});
