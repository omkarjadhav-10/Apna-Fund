"""Independent synthetic Financial job and catch-up exchanges."""
import json

from bootstrap_fixtures import fixture_id, request_target


def jobs_fixtures(ops, paths, example, check):
    cases = {}
    run, quote = "RunFinancialDay", "QuoteCatchUp"
    receipt = example(run)
    offer = example(quote)

    def add(name, status, token, *, day=None, fund=None, roster=7, code=None, result=None):
        method, pattern = paths[name]
        path = pattern.format(fundId=fund or offer["fundId"], businessDate=day or receipt["businessDate"])
        body = dict(rosterVersion=roster) if method == "POST" else None
        if body is not None:
            check(ops[name]["requestBody"]["content"]["application/json"]["schema"], body)
        else:
            path += "?asOf=" + (day or offer["asOf"])
        result = dict(example(name, status) if result is None else result)
        if code:
            result["code"] = code
        check(ops[name]["responses"][str(status)]["content"]["application/json"]["schema"], result)
        signature = (method, request_target(path), token, None, json.dumps(body, sort_keys=True))
        assert signature not in cases
        cases[signature] = status, result

    add(run, 200, "jobToken")
    add(run, 409, "jobToken", roster=8, code="KEY_CONFLICT")
    add(run, 409, "jobToken", day="2026-12-03", code="PREDECESSOR_PENDING")
    add(run, 409, "jobToken", day="2026-12-02", roster=6, code="STALE_VERSION")
    add(run, 409, "jobToken", day="2026-02-01", code="POLICY_UNRESOLVED")
    add(run, 404, "jobToken", fund=fixture_id(303))
    add(run, 503, "jobToken", fund=fixture_id(302))
    add(run, 401, "pendingToken")
    # Isolated T4 snapshot with one daily penalty per date from 16 to 20 inclusive.
    for day in range(16, 21):
        effective = f"2026-12-{day}"
        add(run, 200, "jobToken", day=effective,
            result=dict(receipt, runId=fixture_id(340 + day), businessDate=effective,
                        contributionsCreated=0, interestCreated=0, penaltiesCreated=1))

    # T17 uses separate fund snapshots for the same date and rule.
    effective = "2026-12-21"
    for suffix, penalties in [(306, 1), (307, 0), (308, 1)]:
        fund = fixture_id(suffix)
        add(run, 200, "jobToken", day=effective, fund=fund,
            result=dict(receipt, fundId=fund, runId=fixture_id(suffix + 70), businessDate=effective,
                        contributionsCreated=0, interestCreated=0, penaltiesCreated=penalties))

    add(quote, 200, "pendingToken")
    november = dict(offer["periods"][1], throughMonth="2026-11", months=5, subtotalPaise="350000")
    add(quote, 200, "pendingToken", day="2026-11-30",
        result=dict(offer, asOf="2026-11-30", throughMonth="2026-11",
                    totalPaise="650000", periods=[offer["periods"][0], november]))
    march = dict(offer["periods"][0], throughMonth="2026-03", months=3, subtotalPaise="150000")
    add(quote, 200, "pendingToken", fund=fixture_id(304), day="2026-03-31",
        result=dict(offer, fundId=fixture_id(304), asOf="2026-03-31", joinedOn="2026-03-01",
                    throughMonth="2026-03", totalPaise="150000", periods=[march]))
    add(quote, 404, "outsiderToken")
    add(quote, 404, "memberToken")
    add(quote, 503, "pendingToken", fund=fixture_id(302))
    add(quote, 409, "pendingToken", fund=fixture_id(305), code="RULE_HISTORY_INCOMPLETE")
    add(quote, 422, "pendingToken", day="2026-12-22")

    for status, result in cases.values():
        if status != 200 or "periods" not in result:
            continue
        subtotals = [p["months"] * int(p["monthlyContributionPaise"]) for p in result["periods"]]
        assert subtotals == [int(p["subtotalPaise"]) for p in result["periods"]]
        assert sum(subtotals) == int(result["totalPaise"])
        assert set(result) == {"fundId", "membershipId", "asOf", "joinedOn", "fromMonth", "throughMonth",
                               "totalPaise", "periods"}
    charges = [r for status, r in cases.values() if status == 200 and r.get("penaltiesCreated")]
    charges = [r for r in charges if r["fundId"] == receipt["fundId"]]
    assert len({r["runId"] for r in charges}) == 5
    assert 56000 + 5000 * sum(r["penaltiesCreated"] for r in charges) == 81000
    return cases
