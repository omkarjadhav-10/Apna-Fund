import React from "react";
import { fireEvent, render, screen, waitFor } from "@testing-library/react-native";
import { OpeningFlow } from "../src/features/funds/OpeningFlow";
import { opening as t } from "../src/features/funds/openingText";
import { getFunds, writeOpening } from "../src/api";

jest.mock("expo-crypto", () => ({ randomUUID: () => "request-key" }));
jest.mock("../src/api", () => ({ writeOpening: jest.fn(), getFunds: jest.fn() }));

const start = "2025-01-01";
const draft = { fundId: "fund", membershipId: "admin", openingBatchId: "batch", batchVersion: 1,
  rosterVersion: 1, status: "DRAFT", requiredCount: 1, confirmedCount: 0, differencePaise: "0" };
const member = { joinedOn: start, contributionsPaise: "100", advancePaise: "0", incomeSharePaise: "0",
  unpaidDuesPaise: "0", loans: [] };
const confirmed = { ...draft, status: "READY_TO_SEAL", batchVersion: 2, confirmedCount: 1,
  review: { confirmed: true, member, cutoff: start } };
const sealed = { ...confirmed, status: "SEALED", sealId: "verified" };
const show = (progress, ready = true, activated = jest.fn()) =>
  render(<OpeningFlow token="fixture" start={start} ready={ready} progress={progress}
    refresh={jest.fn()} activated={activated} />);
const press = label => fireEvent.press(screen.getByText(label));
const fill = (label, value) => fireEvent.changeText(screen.getByLabelText(label), value);
beforeEach(() => jest.resetAllMocks());

test("one paisa blocks saving until the loan and cash reconcile, then retries exactly", async () => {
  show(draft);
  press(t.enter);
  fill(t.cutoff, start);
  fill(t.contributions, "10000");
  fill(t.cash, "3999.99");
  press(t.add);
  fill(t.principal, "6000");
  fill(t.rate, "1.25");
  fill(t.due, "2027-01-01");
  press(t.preview);
  expect(screen.getByText(t.mismatch)).toBeTruthy();
  press(t.entry);
  expect(writeOpening).not.toHaveBeenCalled();
  press(t.edit);
  fill(t.cash, "4000");
  press(t.preview);
  writeOpening.mockRejectedValueOnce(new Error("timeout")).mockResolvedValueOnce(undefined);
  press(t.entry);
  await screen.findByText(t.retry);
  press(t.retry);
  await waitFor(() => expect(screen.queryByText(t.saving)).toBeNull());
  expect(writeOpening.mock.calls[0]).toEqual(writeOpening.mock.calls[1]);
  expect(JSON.parse(writeOpening.mock.calls[0][3])).toMatchObject({
    cashPaise: "400000", members: [{ membershipId: "admin", contributionsPaise: "1000000",
      loans: [{ interestRateBps: 125, outstandingPaise: "600000" }] }],
  });
});

test("sealing requires confirmation and does not enable activation offline", () => {
  show({ ...confirmed, confirmedCount: 0 });
  expect(screen.queryByText(t.seal)).toBeNull();
  screen.unmount();
  show(sealed, false);
  press(t.live);
  expect(writeOpening).not.toHaveBeenCalled();
});

test("a lost activation response resolves through My Funds without a second transition", async () => {
  const activated = jest.fn();
  writeOpening.mockRejectedValueOnce(new Error("timeout"));
  getFunds.mockResolvedValueOnce({ items: [{ id: "fund", role: "ADMIN" }] });
  show(sealed, true, activated);
  press(t.live);
  await waitFor(() => expect(activated).toHaveBeenCalledTimes(1));
  expect(writeOpening).toHaveBeenCalledTimes(1);
  expect(JSON.parse(writeOpening.mock.calls[0][3])).toEqual({
    batchVersion: 2, rosterVersion: 1, openingBatchId: "batch", sealId: "verified",
  });
});

test("correction preserves the reviewed loan and requires fresh fund totals", () => {
  show({ ...confirmed, review: { ...confirmed.review, member: { ...member, incomeSharePaise: "-10",
    loans: [{ loanId: "existing", outstandingPaise: "20005", interestRateBps: 150, dueDate: start }] } } });
  press(t.replace);
  expect(screen.getByLabelText(t.principal).props.value).toEqual("200.05");
  expect(screen.getByLabelText(t.share).props.value).toEqual("-0.10");
  expect(screen.getByLabelText(t.income).props.value).toEqual("");
  press(t.preview);
  expect(screen.getByText(t.invalid)).toBeTruthy();
  expect(writeOpening).not.toHaveBeenCalled();
});
