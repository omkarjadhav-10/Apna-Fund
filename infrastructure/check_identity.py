"""Run from the repo root against the local-only Compose profile."""
import base64
import json
import ssl
import unittest
from urllib.error import HTTPError
from urllib.request import Request, urlopen

TLS = ssl.create_default_context(cafile=".local/gateway.pem")
BASE = "https://127.0.0.1:8080/api/v1/auth/"


def post(action, payload):
    request = Request(BASE + action, json.dumps(payload).encode(),
                      {"Content-Type": "application/json"})
    try:
        with urlopen(request, context=TLS, timeout=25) as response:
            return response.status, json.load(response) if response.status != 204 else None
    except HTTPError as error:
        return error.code, json.load(error)


def protected_status(token):
    # An authenticated probe passes security and reaches an unmapped path.
    request = Request("https://127.0.0.1:8080/api/v1/identity-probe",
                      headers={"Authorization": "Bearer " + token})
    try:
        with urlopen(request, context=TLS, timeout=25) as response:
            return response.status
    except HTTPError as error:
        return error.code


def subject(token):
    return json.loads(base64.urlsafe_b64decode(token.split(".")[1] + "=="))["sub"]


class IdentityTest(unittest.TestCase):
    def test_invalid_sign_in(self):
        self.assertEqual(protected_status("invalid"), 401)
        status, error = post("google", {"idToken": "invalid"})
        self.assertEqual(status, 401)
        self.assertTrue(all(error.get(key) for key in ("code", "message", "traceId")))

    def test_accounts_and_rotation(self):
        for account, suffix in (("member", 2), ("admin", 3), ("outsider", 4)):
            with self.subTest(account=account):
                status, session = post("google", {"idToken": "local-" + account})
                self.assertEqual(status, 200)
                expected = f"00000000-0000-0000-0000-{suffix:012d}"
                self.assertEqual(subject(session["accessToken"]), expected)
                self.assertEqual(protected_status(session["accessToken"]), 404)
                original = {"refreshToken": session["refreshToken"]}
                status, rotated = post("refresh", original)
                self.assertEqual(status, 200)
                self.assertEqual(subject(rotated["accessToken"]), expected)
                self.assertEqual(post("refresh", original)[0], 401)
                current = {"refreshToken": rotated["refreshToken"]}
                self.assertEqual(post("logout", current)[0], 204)
                self.assertEqual(post("refresh", current)[0], 401)


if __name__ == "__main__":
    unittest.main()
