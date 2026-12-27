import React from "react";
import { fireEvent, render, screen, waitFor } from "@testing-library/react-native";
import { AppShell } from "../App";
import { SetupScreen } from "../src/features/funds/SetupScreen";
import { labels as t, prepare, initialRules } from "../src/features/funds/setup";
import { opening } from "../src/features/funds/openingText";
import { createFund, readOpening, prepareOpening, getFunds } from "../src/api";

jest.mock("expo-network", () => ({ useNetworkState: () => ({ isConnected: true }) }));
jest.mock("expo-crypto", () => ({ randomUUID: () => "setup-key" }));
jest.mock("../src/api", () => ({
  readOpening: jest.fn(async () => ({ status: "NONE" })),
  prepareOpening: jest.fn(),
  createFund: jest.fn(),
  getFunds: jest.fn(),
  getProfile: async () => ({ id: "user", name: "Tester", email: "member@example.invalid" }),
}));

test("P02 keeps paise exact, accepts zero interest and rejects reversed periods", () => {
  const rules = { ...initialRules, limit: "100.01", interest: "0", deadline: "10", penalty: "0" };
  const rates = [{ month: "", amount: "1.01" }, { month: "2026-07", amount: "2" }];
  const build = () => prepare("Circle", "2026-01-15", rates, rules, "2026-12-10");
  expect(build()).toMatchObject({
    rules: { loanLimitPaise: "10001", interestRateBps: 0, dailyPenaltyPaise: "0", monthlyPenaltyCapPaise: null },
    contributionPeriods: [
      { fromMonth: "2026-01", monthlyContributionPaise: "101" },
      { fromMonth: "2026-07", monthlyContributionPaise: "200" },
    ],
  });
  rates[1].month = "2026-01";
  expect(build()).toBe(t.invalidRate);
});

test("P02 reviews input and retries a lost save with exactly one key", async () => {
  const close = jest.fn();
  createFund.mockRejectedValueOnce(new Error("timeout"))
    .mockImplementationOnce(async (_, setup) => ({ id: "f", setup }));
  render(<SetupScreen token="fixture" close={close} />);
  const press = title => fireEvent.press(screen.getByText(title));
  press(t.review);
  expect(screen.getByText(t.invalid)).toBeTruthy();
  for (const [field, value] of [
    [t.name, "Circle"], [t.date, "2025-01-15"], [t.monthly, "700"],
    [t.interest, "1.25"], [t.limit, "10000"], [t.deadline, "10"],
  ]) fireEvent.changeText(screen.getByLabelText(field), value);
  press(t.review);
  press(t.save);
  await screen.findByText(t.unknown);
  press(t.retry);
  await waitFor(() => expect(screen.getByText(t.saved)).toBeTruthy());
  expect(createFund.mock.calls[0]).toEqual(createFund.mock.calls[1]);
  expect(createFund.mock.calls[0][1].rules.interestRateBps).toEqual(125);
  await screen.findByText(opening.start);
  press(t.done);
  expect(close).toHaveBeenCalledWith(true);
});

test("My Funds reopens a Setup fund without the Live payment controls", async () => {
  const setup = require("../../../contracts/setup-v1.json");
  getFunds.mockResolvedValue({
    items: [{ id: "one", name: setup.name, role: "ADMIN", setup }],
  });
  render(<AppShell auth={{ restore: async () => "fixture" }} />);
  fireEvent.press(await screen.findByText(setup.name));
  await screen.findByText(opening.start);
  expect(screen.getByText(setup.startDate)).toBeTruthy();
  expect(screen.getByText("₹500")).toBeTruthy();
  expect(screen.getByText("₹700")).toBeTruthy();
  expect(screen.queryByText("View ledger")).toBeNull();
  expect(screen.queryByText(t.save)).toBeNull();
});

test("lost opening response recovers the draft without preparing twice", async () => {
  const setup = require("../../../contracts/setup-v1.json");
  prepareOpening.mockRejectedValueOnce(new Error("timeout"));
  readOpening.mockResolvedValueOnce({ status: "NONE" })
    .mockResolvedValueOnce({ fundId: "one", status: "DRAFT", confirmedCount: 0, requiredCount: 1 });
  render(<SetupScreen token="fixture" existing={setup} fundId="one" close={jest.fn()} />);
  fireEvent.press(await screen.findByText(opening.start));
  await screen.findByText(opening.DRAFT);
  expect(screen.getByText("0 / 1")).toBeTruthy();
  expect(screen.queryByText(opening.start)).toBeNull();
  expect(prepareOpening).toHaveBeenCalledTimes(1);
  expect(prepareOpening).toHaveBeenCalledWith("fixture", "one");
});
