import React from "react";
import { render, fireEvent, screen, waitFor } from "@testing-library/react-native";
import { CashPayments } from "../src/features/funds/CashPayments";
import { cash as t } from "../src/features/funds/cashText";
import { canRecord, decision } from "../src/features/funds/cash";

jest.mock("expo-crypto", () => ({ randomUUID: () => "test-key" }));
const admin = { role: "ADMIN", id: "admin", offline: false };
const vice = { role: "VICE_ADMIN", id: "vice", offline: false };
const payer = { role: "MEMBER", id: "payer", offline: false };
const offline = { ...payer, id: "offline", offline: true };
const members = self => ({ self, items: [admin, vice, payer, offline] });
const receipt = { id: "payment", status: "SUBMITTED", method: "CASH", payerMembershipId: payer.id,
  recordedByMembershipId: admin.id, paidOn: "2026-12-10", amountPaise: "75000",
  recordedAt: "2026-12-20T10:00:00Z" };
const press = title => fireEvent.press(screen.getByText(title));
const fill = (title, text) => fireEvent.changeText(screen.getByLabelText(title), text);

function show(self, payments) {
  const client = { cashMembers: jest.fn().mockResolvedValue(members(self)),
    payments: jest.fn().mockResolvedValue({ items: payments }), submit: jest.fn(), confirm: jest.fn(), disputeCash: jest.fn() };
  const refresh = jest.fn();
  const app = online => <CashPayments client={client} online={online} refreshHome={refresh} />;
  render(app(true));
  press(t.title);
  return { client, refresh, app };
}

test("T25 independent officer, linking and seven full days from recording", () => {
  expect(canRecord(vice, payer)).toBe(false);
  expect(canRecord(vice, offline)).toBe(true);
  expect(canRecord(payer, offline)).toBe(false);
  expect(decision(members("admin"), receipt)).toBeUndefined();
  expect(decision(members("payer"), receipt)).toBe("review");
  const deadline = Date.parse("2026-12-27T10:00:00Z");
  expect(decision(members("vice"), receipt, deadline - 1)).toBeUndefined();
  expect(decision(members("vice"), receipt, deadline)).toBe("fallback");
  expect(decision(members("vice"), { ...receipt, status: "DISPUTED" }, deadline)).toBeUndefined();
  const manual = { ...receipt, payerMembershipId: offline.id };
  expect(decision(members("vice"), manual, deadline - 1)).toBe("review");
  expect(decision(members("offline"), { ...manual, recordedByMembershipId: "vice" })).toBeUndefined();
  expect(decision(members("vice"), { ...receipt, payerMembershipId: "admin" }, deadline - 1)).toBe("review");
});

test("T11 and T12 record only after review and retain the intent across a lost response", async () => {
  const { client } = show("admin", []);
  client.submit.mockRejectedValueOnce(new Error("timeout")).mockResolvedValueOnce(receipt);
  fireEvent.press(await screen.findByText(/Member · payer/));
  fill(t.amount, "750.001");
  press(t.next);
  expect(screen.getByText(t.invalid)).toBeTruthy();
  fill(t.amount, "750");
  fill(t.date, receipt.paidOn);
  press(t.next);
  expect(client.submit).not.toHaveBeenCalled();
  press(t.record);
  await screen.findByText(t.retry);
  press(t.close);
  press(t.title);
  fireEvent.press(await screen.findByText(t.retry));
  await screen.findByText(t.recorded);
  expect(client.submit.mock.calls[0]).toEqual(client.submit.mock.calls[1]);
  expect(client.submit.mock.calls[0][0]).toEqual({ method: "CASH", purpose: "DUES",
    paidOn: receipt.paidOn, amountPaise: "75000", payerMembershipId: "payer" });
  expect(client.confirm).not.toHaveBeenCalled();
});

test("the payer can dispute with a reason and offline decisions are disabled", async () => {
  const { client, app } = show("payer", [receipt]);
  client.disputeCash.mockResolvedValue({ ...receipt, status: "DISPUTED" });
  fireEvent.press(await screen.findByText(t.dispute));
  press(t.next);
  expect(screen.getByText(t.invalidReason)).toBeTruthy();
  fill(t.reason, " Amount differs ");
  press(t.next);
  screen.rerender(app(false));
  expect(screen.getByText(t.send)).toBeDisabled();
  screen.rerender(app(true));
  await waitFor(() => expect(screen.getByText(t.send)).toBeEnabled());
  press(t.send);
  await screen.findByText(t.held);
  expect(client.disputeCash).toHaveBeenCalledWith(receipt.id, "Amount differs", "test-key");
  expect(client.confirm).not.toHaveBeenCalled();
});

test("the recorder cannot review their submission", async () => {
  show("admin", [receipt]);
  await screen.findByText(t.pending);
  expect(screen.queryByText(t.confirm)).toBeNull();
  expect(screen.queryByText(t.dispute)).toBeNull();
});

test("a linked payer reviews a specific receipt before acknowledging", async () => {
  const { client, refresh } = show("payer", [receipt]);
  client.confirm.mockResolvedValue({ ...receipt, status: "CONFIRMED" });
  fireEvent.press(await screen.findByText(t.confirm));
  expect(client.confirm).not.toHaveBeenCalled();
  expect(screen.getByText(receipt.id)).toBeTruthy();
  press(t.confirm);
  await screen.findByText(t.confirmed);
  expect(client.confirm).toHaveBeenCalledWith(receipt.id, "test-key");
  expect(refresh).toHaveBeenCalledTimes(1);
});
