import React from "react";
import { act, fireEvent, render, screen } from "@testing-library/react-native";
import { AppShell } from "../App";
import { addOffline, listOffline, issueInvitation } from "../src/api";
import { invitations as t, offline } from "../src/features/funds/invitationText";

jest.mock("expo-network", () => ({ useNetworkState: () => ({ isConnected: true }) }));
jest.mock("expo-crypto", () => ({ randomUUID: jest.fn()
  .mockReturnValueOnce("add-key").mockReturnValueOnce("invite-key").mockReturnValueOnce("code") }));
jest.mock("../src/api", () => ({
  getProfile: async () => ({ id: "owner", email: "owner@example.invalid" }),
  getFunds: async () => ({ items: [{id: "fund", role: "ADMIN", name: "Circle"}] }),
  addOffline: jest.fn(), listOffline: jest.fn(), issueInvitation: jest.fn(),
}));

const person = { id: "one", displayName: "Demo", status: "CATCH_UP_DUE", joinedOn: "2026-12-10" };
const open = async () => {
  render(<AppShell auth={{ restore: async () => "fixture" }} />);
  const button = await screen.findByText(offline.title);
  await act(async () => { fireEvent.press(button); });
};

test("lost save retries the original name and key, then links by ID", async () => {
  listOffline.mockResolvedValueOnce([]).mockResolvedValue([person]);
  addOffline.mockRejectedValueOnce(new Error("timeout")).mockResolvedValueOnce(person);
  issueInvitation.mockResolvedValue({ expiresAt: "2027-01-01T00:00:00Z" });
  await open();
  await screen.findByText(offline.empty);
  fireEvent.changeText(screen.getByLabelText(offline.name), " Demo ");
  fireEvent.press(screen.getByText(offline.add));
  fireEvent.press(await screen.findByText(t.again));
  fireEvent.press(await screen.findByText(offline.link));
  expect(addOffline.mock.calls[0]).toEqual(["fixture", "fund", "add-key", "Demo"]);
  expect(addOffline.mock.calls[1]).toEqual(addOffline.mock.calls[0]);
  fireEvent.changeText(screen.getByLabelText(t.email), "demo@example.invalid");
  fireEvent.press(screen.getByText(t.generate));
  await screen.findByText(t.ready);
  expect(issueInvitation).toHaveBeenCalledWith("fixture", "fund", "invite-key",
    { email: "demo@example.invalid", membershipId: person.id, code: "code" });
}, 20000);

test("linked records cannot be invited again", async () => {
  listOffline.mockResolvedValue([{ ...person, linked: true }]);
  await open();
  await screen.findByText(offline.linked);
  expect(screen.queryByText(offline.link)).toBeNull();
});
