"""Synthetic B1 Financial exchanges. Each scenario starts from its stated snapshot."""
import json
from http.client import HTTPConnection
from urllib.parse import parse_qsl, urlencode, urlsplit


def request_target(path):
    url = urlsplit(path)
    query = urlencode(sorted(parse_qsl(url.query, keep_blank_values=True)))
    return url.path + ("?" + query if query else "")


def fixture_id(suffix):
    return f"00000000-0000-0000-0000-{suffix:012}"


def fixtures(ops, paths, example, check, seed):
    bootstrap, seal, verify = "BootstrapFinancial", "SealOpening", "GetOpeningSeal"
    created = example(bootstrap, 201)
    receipt = example(seal)
    assert receipt == example(verify)
    assert receipt["fundId"] == created["fundId"] != seed["fundId"]
    assert receipt["openingBatchId"] == created["openingBatchId"]
    assert created["cashPaise"] == created["outstandingPrincipalPaise"] == "0"
    assert int(receipt["openingNetPaise"]) == 400000 + 600000

    def request(name):
        return ops[name]["requestBody"]["content"]["application/json"]["example"]

    setup = request(bootstrap)
    assert setup["actorId"] == seed["adminId"]
    assert setup["rosterVersion"] == receipt["rosterVersion"]
    assert request(seal) == {k: receipt[k] for k in ("batchVersion", "rosterVersion")}
    assert setup["contributionPeriods"][0]["fromMonth"] == setup["startDate"][:7]

    cases = {}

    def add(name, status, *, body=None, token="bootstrapServiceToken", fund=None, batch=None,
            error=None, key=None, result=None, query=""):
        method, path = paths[name]
        path = path.format(fundId=fund or receipt["fundId"], id=batch or receipt["openingBatchId"],
                           sealId=receipt["sealId"])
        if method == "POST":
            media = ops[name]["requestBody"]["content"]["application/json"]
            if body is None:
                body = media["example"]
            check(media["schema"], body)
            header, = (p for p in ops[name]["parameters"] if p["name"] == "Idempotency-Key")
            assert header["name"] == "Idempotency-Key"
            key = key or header["example"]
            check(header["schema"], key)
        if result is None:
            result = example(name, status)
        if error:
            result = dict(result, code=error, message="Refresh the opening check.")
        schema = ops[name]["responses"][str(status)]["content"]["application/json"]["schema"]
        check(schema, result)
        signature = (method, request_target(path + query), token, key, json.dumps(body, sort_keys=True))
        assert signature not in cases
        cases[signature] = status, result

    add(bootstrap, 201)
    add(bootstrap, 201, body=dict(actorId=seed["adminId"], rosterVersion=1))
    add("GetOpeningStatus", 200, token="adminToken")
    add("GetOpeningStatus", 403, token="memberToken")
    add("GetOpeningStatus", 404, token="outsiderToken")
    assert example("GetOpeningStatus")["sealId"] == receipt["sealId"]
    add(bootstrap, 409, body=dict(setup, startDate="2026-01-02"))
    add(bootstrap, 409, key=fixture_id(307), error="ALREADY_BOOTSTRAPPED")
    add(bootstrap, 422, key=fixture_id(308),
        body=dict(setup, contributionPeriods=list(reversed(setup["contributionPeriods"]))))
    add(bootstrap, 503, fund=fixture_id(212))
    entry = request("EnterOpening")
    assert entry["openingBatchId"] == created["openingBatchId"]
    assert example("ReviewOpening")["member"] == entry["members"][0]
    assert example("ConfirmOpening")["membershipId"] == entry["members"][0]["membershipId"]
    assert request("ConfirmOpening") == request(seal)
    assert example("EnterOpening")["batchVersion"] == entry["batchVersion"] + 1 == receipt["batchVersion"]
    add("EnterOpening", 200, token="adminToken")
    add("EnterOpening", 403, token="memberToken")
    add("ReviewOpening", 200, token="memberToken")
    add("ReviewOpening", 404, token="outsiderToken")
    add("ConfirmOpening", 200, token="memberToken")
    add("ConfirmOpening", 200, token="adminToken", key=fixture_id(223),
        result=dict(example("ConfirmOpening"), membershipId=fixture_id(13)))
    add("ConfirmOpening", 409, token="memberToken", key=fixture_id(224),
        body=dict(request("ConfirmOpening"), batchVersion=1), error="STALE_VERSION")
    add(seal, 200, token="adminToken")
    add(seal, 403, token="memberToken")
    add(seal, 404, token="outsiderToken")
    for suffix, error in [(213, "UNBALANCED"), (214, "CONFIRMATIONS_PENDING"),
                          (215, "STALE_VERSION")]:
        add(seal, 409, token="adminToken", batch=fixture_id(suffix),
            key=fixture_id(suffix + 100), error=error)
    add(verify, 200)
    add(verify, 404, fund=fixture_id(211))
    expected = f"?openingBatchId={receipt['openingBatchId']}&batchVersion=2&rosterVersion="
    add(verify, 200, query=expected + "1")
    add(verify, 409, query=expected + "2", error="STALE_VERSION")
    add(verify, 422, query="?batchVersion=2")
    add(verify, 404, fund=fixture_id(211), query=expected + "1")
    assert set(example(verify, 404)) == {"code", "message", "traceId"}
    return cases


def exercise(cases, variables, url_key="bootstrapUrl"):
    for (method, path, token, key, body), expected in cases.items():
        headers = {"Authorization": "Bearer " + variables[token]}
        if path.endswith("/bootstrap"):
            headers["X-Actor-Token"] = variables["adminToken"]
        if method == "POST":
            headers["Content-Type"] = "application/json"
        if key:
            headers["Idempotency-Key"] = key
        # Repeat successful writes verbatim to check the mock replay contract.
        for _ in range(2 if method == "POST" and expected[0] < 300 else 1):
            connection = HTTPConnection(variables[url_key].removeprefix("http://"), timeout=5)
            try:
                connection.request(method, path, body if method == "POST" else None, headers)
                response = connection.getresponse()
                assert (response.status, json.loads(response.read())) == expected, (method, path)
            finally:
                connection.close()
    print(url_key, "exchanges and replay examples passed")
