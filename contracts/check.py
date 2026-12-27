"""Validate O1 and B1-O1 and optionally exercise the Bruno collections on loopback."""
import json
import os
import re
import secrets
import subprocess
import sys
import tempfile
import threading
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlsplit
from uuid import UUID

from openapi_schema_validator import OAS30Validator, oas30_format_checker
from openapi_spec_validator import validate

from bootstrap_fixtures import exercise, fixtures, request_target
from jobs_fixtures import jobs_fixtures

ROOT = Path(__file__).resolve().parent


def load(name):
    return json.loads((ROOT / name).read_text(encoding="utf8"))


def check(schema, body):
    OAS30Validator(schema, format_checker=oas30_format_checker).validate(body)


seed = load("seed.json")
ops = {}
paths = {}
for filename in ("week1.json", "internal-v1.json", "financial-bootstrap-v1.json", "financial-jobs-v1.json"):
    spec = load(filename)
    validate(spec)
    for path, methods in spec["paths"].items():
        for method, operation in methods.items():
            name = operation["operationId"]
            assert name not in ops, name
            ops[name] = operation
            paths[name] = (method.upper(), path)
            for code, response in operation["responses"].items():
                if "$ref" in response:
                    key = response["$ref"].split("/")[-1]
                    operation["responses"][code] = spec["components"]["responses"][key]
            for param in operation["parameters"]:
                if "example" in param:
                    check(param["schema"], param["example"])
            for part in [operation.get("requestBody"), *operation["responses"].values()]:
                if not part:
                    continue
                media = part["content"]["application/json"]
                if "example" in media:
                    check(media["schema"], media["example"])
                for sample in media.get("examples", {}).values():
                    check(media["schema"], sample["value"])
    print(filename, "valid")


def example(name, status=200, variant=None):
    media = ops[name]["responses"][str(status)]["content"]["application/json"]
    return media["example"] if variant is None else media["examples"][variant]["value"]


for i, key in enumerate(("fundId", "memberId", "adminId", "outsiderId"), 1):
    assert UUID(seed[key]).int == i
assert UUID(seed["submitKey"]) != UUID(seed["confirmKey"])
assert example("Funds")["items"][0]["id"] == seed["fundId"]
submit = ops["Submit"]["requestBody"]["content"]["application/json"]["example"]
assert submit["paidOn"] == seed["paidOn"] and submit["upiRef"] == seed["reference"]
masked = example("Review", variant="ordinaryMember")["items"][0]["upiRef"]
assert masked == "********" + seed["reference"][-4:]
member = example("FundAccess", variant="member")
admin = example("FundAccess", variant="admin")
assert member["membershipId"] != admin["membershipId"]
assert member["effectiveRoster"] == admin["effectiveRoster"] == [
    member["membershipId"], admin["membershipId"]]
assert set(example("FundAccess", 404)) == {"code", "message", "traceId"}

# Throwaway placeholders for a single local run. Never load real credentials.
variables = dict(seed)
for key in ("googleIdToken", "memberToken", "adminToken", "serviceToken", "bootstrapServiceToken", "outsiderToken", "jobToken", "pendingToken"):
    variables[key] = secrets.token_hex(16)
fund = "/funds/" + seed["fundId"]
payment = example("Submit", 201)["id"]
routes = {
    ("POST", "/auth/google"): ("SignIn", None, 200, None),
    ("GET", "/funds"): ("Funds", "memberToken", 200, None),
    ("GET", fund + "/dashboard"): ("Dashboard", "memberToken", 200, "initial"),
    ("POST", fund + "/payments"): ("Submit", "memberToken", 201, None),
    ("GET", fund + "/payments"): ("Review", "adminToken", 200, "assignedReviewer"),
    ("POST", fund + "/payments/" + payment + "/confirm"): ("Confirm", "adminToken", 200, None),
    ("GET", fund + "/ledger"): ("Ledger", "memberToken", 200, None),
}
for route, (name, *_) in routes.items():
    method, path = paths[name]
    assert route == (method, path.format(fundId=seed["fundId"], paymentId=payment)), name
assert paths["FundAccess"] == ("GET", "/funds/{fundId}/access")
assert set(ops) == {r[0] for r in routes.values()} | {
    "FundAccess", "BootstrapFinancial", "SealOpening", "GetOpeningSeal",
    "EnterOpening", "ReviewOpening", "ConfirmOpening", "GetOpeningStatus", "RunFinancialDay", "QuoteCatchUp"}
bootstrap_cases = fixtures(ops, paths, example, check, seed)
print(len(bootstrap_cases), "bootstrap fixtures valid")
daily_cases = jobs_fixtures(ops, paths, example, check)
print(len(daily_cases), "jobs and catch-up fixtures valid")
collections = [ROOT.parent / "bruno", ROOT / "internal-bruno", ROOT / "bootstrap-bruno", ROOT / "jobs-bruno"]
for folder, count in zip(collections, (7, 4, 12, 5)):
    files = sorted(folder.glob("*.bru"))
    assert len(files) == count
    for file in files:
        refs = set(re.findall(r"{{(.*?)}}", file.read_text()))
        assert refs <= variables.keys() | {"baseUrl", "fundUrl", "outageUrl", "bootstrapUrl", "jobsUrl", "paymentId"}, file
print("Fixture and variable checks passed")


class Mock(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def respond(self, code, body):
        data = json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        if self.server.mode == "jobsUrl" and self.command == "GET":
            self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        try:
            self.dispatch()
        except (AssertionError, KeyError, ValueError):
            self.respond(400, {"message": "Unexpected fixture request"})

    do_POST = do_GET

    def dispatch(self):
        url = urlsplit(self.path)
        if self.server.mode == "jobsUrl":
            token = next((key for key in ("jobToken", "pendingToken", "outsiderToken", "memberToken")
                          if self.headers.get("Authorization") == "Bearer " + variables[key]), None)
            if token is None:
                return self.respond(401, example("RunFinancialDay", 401))
            body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))) or "null")
            signature = (self.command, request_target(self.path), token, None, json.dumps(body, sort_keys=True))
            return self.respond(*daily_cases[signature])
        if self.server.mode == "bootstrapUrl":
            token = next((k for k in ("bootstrapServiceToken", "adminToken", "memberToken", "outsiderToken")
                          if self.headers.get("Authorization") == "Bearer " + variables[k]), None)
            if token is None or (url.path.endswith("/bootstrap")
                                 and self.headers.get("X-Actor-Token") != variables["adminToken"]):
                return self.respond(401, example("BootstrapFinancial", 401))
            body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))) or "null")
            signature = (self.command, request_target(self.path), token, self.headers.get("Idempotency-Key"),
                         json.dumps(body, sort_keys=True))
            return self.respond(*bootstrap_cases[signature])
        if self.server.mode == "baseUrl":
            assert url.path.startswith("/api/v1/") and not url.query
            name, token, status, variant = routes[self.command, url.path[7:]]
        else:
            assert self.command == "GET" and url.path == "/internal/v1" + fund + "/access"
            query = parse_qs(url.query)
            assert query["on"] == [seed["paidOn"]] and len(query["actorId"]) == 1
            actor = query["actorId"][0]
            name, token = "FundAccess", "serviceToken"
            if self.server.mode == "outageUrl":
                status, variant = 503, None
            elif actor == seed["memberId"]:
                status, variant = 200, "member"
            elif actor == seed["adminId"]:
                status, variant = 200, "admin"
            else:
                assert actor == seed["outsiderId"]
                status, variant = 404, None
        if token:
            assert self.headers.get("Authorization") == "Bearer " + variables[token]
        if name in ("Submit", "Confirm"):
            assert self.headers.get("Idempotency-Key") == seed[name.lower() + "Key"]
        if name in ("SignIn", "Submit"):
            body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
            check(ops[name]["requestBody"]["content"]["application/json"]["schema"], body)
            assert body == (submit if name == "Submit" else {"idToken": variables["googleIdToken"]})
        if name == "SignIn":
            result = dict(accessToken=variables["memberToken"], refreshToken=secrets.token_hex(16))
            check(ops[name]["responses"]["200"]["content"]["application/json"]["schema"], result)
        else:
            result = example(name, status, variant)
        self.respond(status, result)


def run():
    servers = []
    try:
        for mode in ("baseUrl", "fundUrl", "outageUrl", "bootstrapUrl", "jobsUrl"):
            server = HTTPServer(("127.0.0.1", 0), Mock)
            servers.append(server)
            server.mode = mode
            prefix = {"bootstrapUrl": "", "jobsUrl": "", "baseUrl": "/api/v1"}.get(mode, "/internal/v1")
            variables[mode] = f"http://127.0.0.1:{server.server_port}{prefix}"
            threading.Thread(target=server.serve_forever, daemon=True).start()
        exercise(bootstrap_cases, variables)
        exercise(daily_cases, variables, "jobsUrl")
        with tempfile.TemporaryDirectory() as tmp:
            env = Path(tmp) / "mock.bru"
            env.write_text("vars {\n" + "".join(f"  {k}: {v}\n" for k, v in variables.items()) + "}\n")
            if "--serve" in sys.argv:
                print("Private mock environment", env, flush=True)
                threading.Event().wait()
            else:
                for folder in collections:
                    subprocess.run([os.environ.get("BRU", "bru.cmd" if os.name == "nt" else "bru"),
                                    "run", "--env-file", str(env)], cwd=folder, check=True)
    finally:
        for server in servers:
            server.shutdown()
            server.server_close()


if __name__ == "__main__" and ("--bru" in sys.argv or "--serve" in sys.argv):
    run()
