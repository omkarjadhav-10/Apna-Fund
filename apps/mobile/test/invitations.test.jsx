import React from "react";
import { fireEvent, render, screen } from "@testing-library/react-native";
import { AppShell } from "../App";
import { invitations as text } from "../src/features/funds/invitationText";
import { getFunds, acceptInvitation, issueInvitation } from "../src/api";
import { randomUUID } from "expo-crypto";
import { useNetworkState } from "expo-network";

jest.mock("expo-network", () => ({ useNetworkState: jest.fn() }));
jest.mock("expo-crypto", () => ({ randomUUID: jest.fn() }));
jest.mock("../src/api", () => ({
  getFunds: jest.fn(), acceptInvitation: jest.fn(), issueInvitation: jest.fn(),
  getProfile: async () => ({ id: "me", email: "me@example.invalid" }),
}));

jest.setTimeout(20000);
const code = "aa97ed56-9c32-4efa-a431-8df217cfd744";
const auth = { restore: async () => "fixture" };
const admin = { id: "one", name: "First", role: "ADMIN" };
beforeEach(() => {
  jest.resetAllMocks();
  useNetworkState.mockReturnValue({ isConnected: true });
  randomUUID.mockReturnValueOnce("request-key").mockReturnValueOnce(code);
});

test("Admin can retry without generating a second invitation", async () => {
  getFunds.mockResolvedValue({ items: [admin] });
  issueInvitation.mockRejectedValueOnce(new Error("timeout"))
    .mockResolvedValueOnce({ id: "invitation", expiresAt: "2027-01-01T00:00:00Z" });
  render(<AppShell auth={auth} />);
  fireEvent.press(await screen.findByText(text.invite));
  fireEvent.changeText(screen.getByLabelText(text.email), "friend@example.invalid");
  fireEvent.press(screen.getByText(text.generate));
  fireEvent.press(await screen.findByText(text.again));
  await screen.findByText(text.ready);
  expect(screen.getByText(code)).toBeTruthy();
  expect(issueInvitation.mock.calls[0]).toEqual(issueInvitation.mock.calls[1]);
  expect(issueInvitation.mock.calls[0][3]).toEqual({ email: "friend@example.invalid", code });
});

test("Member accepts once and sees pending status without payment access", async () => {
  getFunds.mockResolvedValueOnce({items: []})
    .mockResolvedValueOnce({items: [{ ...admin, role: "MEMBER", status: "CATCH_UP_DUE" }]});
  acceptInvitation.mockResolvedValue({status: "CATCH_UP_DUE"});
  render(<AppShell auth={auth} />);
  fireEvent.press(await screen.findByText(text.accept));
  fireEvent.changeText(screen.getByLabelText(text.code), code);
  fireEvent.press(screen.getByRole("button", {name: text.join}));
  fireEvent.press(await screen.findByText(text.done));
  await screen.findByText(text.pending);
  expect(acceptInvitation).toHaveBeenCalledTimes(1);
  expect(screen.queryByText(text.invite)).toBeNull();
  expect(screen.queryByRole("button", {name: /^First/})).toBeNull();
  expect(screen.queryByText("View ledger")).toBeNull();
});

test("Offline blocks invitation creation", async () => {
  useNetworkState.mockReturnValue({ isConnected: false });
  getFunds.mockResolvedValue({ items: [admin] });
  render(<AppShell auth={auth} />);
  fireEvent.press(await screen.findByText(text.invite));
  expect(screen.getByText(text.generate)).toBeDisabled();
  expect(screen.getByText(text.offline)).toBeTruthy();
});
