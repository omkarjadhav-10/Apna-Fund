import React from "react";
import { fireEvent, render, screen, waitFor } from "@testing-library/react-native";
import { useNetworkState } from "expo-network";
import { randomUUID } from "expo-crypto";
import { LiveRules } from "../src/features/funds/LiveRules";
import { checkSnapshot, edit, prepareChange } from "../src/features/funds/rules";
import { labels } from "../src/features/funds/setup";
import { rulesText as t } from "../src/features/funds/rulesText";

jest.mock("expo-network", () => ({ useNetworkState: jest.fn() }));
jest.mock("expo-crypto", () => ({ randomUUID: jest.fn() }));
const { read, scheduled, request } = require("../../../contracts/rules-v1.json");
const next = { ...read, scheduled };
const press = label => fireEvent.press(screen.getByText(label));
const fill = (label, text) => fireEvent.changeText(screen.getByLabelText(label), text);
const view = (client, role = "ADMIN") => <LiveRules client={client} fundId={read.fundId} role={role} />;
let client;
beforeEach(() => {
  jest.resetAllMocks();
  randomUUID.mockReturnValue("key");
  useNetworkState.mockReturnValue({ isConnected: true });
  client = { rules: jest.fn().mockResolvedValue(read), scheduleRules: jest.fn() };
});

async function begin() {
  render(view(client));
  press(labels.rules);
  await screen.findByText(t.current);
  press(t.edit);
  fill(labels.monthly, "800.50");
  fill(labels.interest, "1.25");
  fill(labels.cap, "250");
  press(t.review);
}

test.each(["MEMBER", "VICE_ADMIN"])("%s sees both versions without edit controls", async role => {
  client.rules.mockResolvedValue(next);
  render(view(client, role));
  press(labels.rules);
  await screen.findByText(t.scheduled);
  expect(screen.getByText(t.current)).toBeTruthy();
  expect(screen.getByText("2027-01-01")).toBeTruthy();
  expect(screen.queryByText(t.edit)).toBeNull();
});

test("P14 uses the server cycle, separates no cap from zero and rejects invalid data", () => {
  const draft = edit(read.current);
  expect(prepareChange(read, draft).rules.monthlyPenaltyCapPaise).toBeNull();
  expect(prepareChange(read, { ...draft, cap: "0" }).rules.monthlyPenaltyCapPaise).toBe("0");
  for (const change of [{ monthly: "0" }, { interest: "0.001" }, { deadline: "32" }, { cap: "-2" }])
    expect(prepareChange(read, { ...draft, ...change })).toBeUndefined();
  expect(prepareChange(next, draft)).toBeUndefined();
  expect(() => checkSnapshot("foreign", read)).toThrow();
  expect(() => checkSnapshot(read.fundId, { ...next, nextEffectiveFrom: "2026-12-01" })).toThrow();
});

test("P14 review and timeout retry keep one key and exact paise", async () => {
  client.scheduleRules.mockRejectedValueOnce(new Error("timeout")).mockResolvedValueOnce(scheduled);
  await begin();
  expect(screen.getByText("700 → 800.50")).toBeTruthy();
  expect(client.scheduleRules).not.toHaveBeenCalled();
  press(t.save);
  await screen.findByText(t.retry);
  await waitFor(() => expect(screen.getByText(t.retry)).toBeEnabled());
  press(t.retry);
  await screen.findByText(t.scheduled);
  expect(client.scheduleRules.mock.calls).toEqual([[request, "key"], [request, "key"]]);
  expect(randomUUID).toHaveBeenCalledTimes(1);
  expect(screen.queryByText(t.edit)).toBeNull();
});

test("a conflict refreshes the schedule without silently submitting again", async () => {
  client.scheduleRules.mockRejectedValueOnce(new Error("409"));
  await begin();
  client.rules.mockResolvedValue(next);
  press(t.save);
  await screen.findByText(t.scheduled);
  expect(screen.getByText(t.conflict)).toBeTruthy();
  expect(client.scheduleRules).toHaveBeenCalledTimes(1);
});

test("T19 losing connectivity on review disables scheduling", async () => {
  await begin();
  useNetworkState.mockReturnValue({ isConnected: false });
  screen.rerender(view(client));
  expect(screen.getByText(t.save)).toBeDisabled();
  press(t.save);
  expect(client.scheduleRules).not.toHaveBeenCalled();
});

test("a missing provider never supplies sample data or enables a write", async () => {
  client.rules.mockRejectedValue(new Error("404"));
  render(view(client));
  press(labels.rules);
  await screen.findByText(t.unavailable);
  expect(screen.queryByText(t.current)).toBeNull();
  expect(screen.queryByText(t.edit)).toBeNull();
  expect(client.scheduleRules).not.toHaveBeenCalled();
});
