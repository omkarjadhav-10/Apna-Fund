import React from "react";
import { render, fireEvent, screen, waitFor } from "@testing-library/react-native";
import { Charges } from "../src/features/funds/Charges";
import { charges as t } from "../src/features/funds/chargeText";
import { canWaive, waiverRequest, shiftMonth } from "../src/features/funds/waiver";

jest.mock("expo-crypto", () => ({ randomUUID: () => "same-key" }));
const admin = { id: "admin", role: "ADMIN" };
const member = { id: "member", role: "MEMBER" };
const vice = { id: "vice", role: "VICE_ADMIN" };
const charge = { id: "penalty", membershipId: member.id, type: "PENALTY", chargeDate: "2026-12-09",
  amountPaise: "5000", paidPaise: "0", waivedPaise: "1000", remainingPaise: "4000", status: "PARTIAL",
  waivers: [{ id: "old", waivedOn: "2026-12-10", reason: "Bank holiday", amountPaise: "1000" }] };
const press = title => fireEvent.press(screen.getByText(title));

test("only eligible reviewers of an outstanding penalty", () => {
  expect(canWaive(admin, member, charge)).toBe(true);
  expect(canWaive(vice, admin, { ...charge, membershipId: admin.id })).toBe(true);
  expect(canWaive(vice, member, charge)).toBe(false);
  expect(canWaive(member, admin, { ...charge, membershipId: admin.id })).toBe(false);
  expect(canWaive(admin, admin, { ...charge, membershipId: admin.id })).toBe(false);
  expect(canWaive(admin, member, { ...charge, type: "INTEREST" })).toBe(false);
  expect(canWaive(admin, member, { ...charge, remainingPaise: "0" })).toBe(false);
  expect(shiftMonth("2027-01", -1)).toBe("2026-12");
});

test("validate public reason and amount in exact paise", () => {
  for (const reason of [" ", "a\nb", "x".repeat(256)]) expect(waiverRequest(reason, "", "4000")).toBeUndefined();
  for (const amount of ["0", "40.01", "-1", "0.001"]) expect(waiverRequest("ok", amount, "4000")).toBeUndefined();
  expect(waiverRequest(" ok ", "", "4000")).toEqual({ reason: "ok" });
});

test("show public reason, require online review and replay a timeout after reopening", async () => {
  const client = {
    cashMembers: async () => ({ self: admin.id, items: [admin, member] }),
    charges: jest.fn().mockResolvedValue({ items: [charge] }),
    waive: jest.fn().mockRejectedValueOnce(new Error("timeout"))
      .mockResolvedValue({ amountPaise: "2025", remainingPaise: "1975" }),
  };
  const refreshHome = jest.fn();
  const view = online => <Charges {...{ online, client, refreshHome }} />;
  const { rerender } = render(view(true));
  press(t.title);
  await screen.findByText("Bank holiday");
  press(t.waive);
  fireEvent.changeText(screen.getByLabelText(t.amount), "20.25");
  fireEvent.changeText(screen.getByLabelText(t.reason), "Office closed");
  press(t.review);
  rerender(view(false));
  press(t.approve);
  expect(client.waive).not.toHaveBeenCalled();
  rerender(view(true));
  await waitFor(() => expect(screen.getByText(t.approve)).toBeEnabled());
  press(t.approve);
  await screen.findByText(t.unknown);
  press(t.close);
  press(t.title);
  await screen.findByText(t.retry);
  press(t.retry);
  await waitFor(() => expect(refreshHome).toHaveBeenCalledTimes(1));
  expect(client.waive).toHaveBeenCalledWith("penalty", { reason: "Office closed", amountPaise: "2025" }, "same-key");
  expect(client.waive.mock.calls[1]).toEqual(client.waive.mock.calls[0]);
}, 15000);
