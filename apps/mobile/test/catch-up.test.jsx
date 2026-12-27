import React from "react";
import { fireEvent, render, screen } from "@testing-library/react-native";
import { useNetworkState } from "expo-network";
import { readCatchUp } from "../src/api";
import { CatchUp } from "../src/features/funds/CatchUp";
import { checkQuote, indiaDate } from "../src/features/funds/catchUpQuote";
import { catchUp as t } from "../src/features/funds/catchUpText";

jest.mock("expo-network", () => ({ useNetworkState: jest.fn() }));
jest.mock("../src/api", () => ({ readCatchUp: jest.fn() }));

const first = { fromMonth: "2026-01", throughMonth: "2026-06", months: 6,
  monthlyContributionPaise: "50000", subtotalPaise: "300000" };
const second = { fromMonth: "2026-07", throughMonth: "2026-12", months: 6,
  monthlyContributionPaise: "70000", subtotalPaise: "420000" };
const quote = { fundId: "one", membershipId: "mine", joinedOn: "2026-03-01", asOf: "2026-12-20",
  fromMonth: "2026-01", throughMonth: "2026-12", totalPaise: "720000", periods: [first, second] };
const show = () => render(<CatchUp token="fixture" fund={{ id: "one", name: "Circle" }} close={jest.fn()} />);
beforeEach(() => {
  jest.resetAllMocks();
  useNetworkState.mockReturnValue({ isConnected: true });
});

test("T3 and T18 use the India month boundary and reject gaps, foreign and partial quotes", () => {
  expect(indiaDate(Date.parse("2026-11-30T18:29:59Z"))).toBe("2026-11-30");
  expect(indiaDate(Date.parse("2026-11-30T18:30:00Z"))).toBe("2026-12-01");
  const march = { ...quote, throughMonth: "2026-03", asOf: "2026-03-01", totalPaise: "150000",
    periods: [{ ...first, throughMonth: "2026-03", months: 3, subtotalPaise: "150000" }] };
  const november = { ...quote, throughMonth: "2026-11", asOf: "2026-11-30", totalPaise: "650000",
    periods: [first, { ...second, throughMonth: "2026-11", months: 5, subtotalPaise: "350000" }] };
  for (const q of [march, november, quote]) expect(checkQuote(q, "one", q.asOf)).toBe(q);
  for (const bad of [{ fundId: "other" }, { periods: [second] }, { periods: [first] },
    { totalPaise: "720001" }, { asOf: "2026-12-19" }, { totalPaise: 720000 }])
    expect(() => checkQuote({ ...quote, ...bad }, "one", quote.asOf)).toThrow();
});

test("read only quote shows exact period totals and clears them on lost access", async () => {
  readCatchUp.mockResolvedValueOnce(quote).mockRejectedValueOnce(new Error("404"));
  show();
  await screen.findByText("₹7,200");
  expect(screen.getByText("₹3,000")).toBeTruthy();
  expect(screen.getByText("₹4,200")).toBeTruthy();
  expect(readCatchUp).toHaveBeenCalledWith("fixture", "one");
  fireEvent.press(screen.getByText("Refresh"));
  await screen.findByText(t.unavailable);
  expect(screen.queryByText("₹7,200")).toBeNull();
});

test("a history conflict never presents a partial amount", async () => {
  readCatchUp.mockRejectedValue(new Error("409"));
  show();
  await screen.findByText(t.incomplete);
  expect(screen.queryByText(t.history)).toBeNull();
});

test("no request while offline", () => {
  useNetworkState.mockReturnValue({ isConnected: false });
  show();
  expect(readCatchUp).not.toHaveBeenCalled();
});
