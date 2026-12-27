import json
import ssl
import unittest
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen

from check_identity import post, TLS

seed = json.loads(Path("contracts/seed.json").read_text())
examples = json.loads(Path("contracts/internal-v1.json").read_text())["paths"][
    "/funds/{fundId}/access"]["get"]["responses"]["200"]["content"]["application/json"]["examples"]


def get(url, headers, context):
    try:
        with urlopen(Request(url, headers=headers), context=context, timeout=25) as response:
            return response.status, json.load(response)
    except HTTPError as error:
        return error.code, json.load(error) if error.code == 404 else None


class Access(unittest.TestCase):
    def test_catch_up_delegation(self):
        context = ssl.create_default_context(cafile=".local/fund-service.pem")
        service = next(line.split("=", 1)[1] for line in Path(".env").read_text().splitlines()
                       if line.startswith("FUND_SERVICE_TOKEN="))
        status, tokens = post("google", {"idToken": "local-member"})
        self.assertEqual(status, 200)
        try:
            url = f"https://127.0.0.1:8082/internal/v1/funds/{seed['fundId']}/catch-up-access?actorId="
            headers = {"Authorization": "Bearer " + service, "X-Actor-Token": tokens["accessToken"]}
            member = url + seed["memberId"]
            self.assertEqual(get(member, {"Authorization": headers["Authorization"]}, context)[0], 401)
            self.assertEqual(get(member, {**headers, "Authorization": "Bearer wrong"}, context)[0], 401)
            self.assertEqual(get(url + seed["adminId"], headers, context)[0], 401)
            self.assertEqual(get(member, headers, context)[0], 404)
        finally:
            post("logout", {"refreshToken": tokens["refreshToken"]})

    def test_access(self):
        context = ssl.create_default_context(cafile=".local/fund-service.pem")
        service = next(line.split("=", 1)[1] for line in Path(".env").read_text().splitlines()
                       if line.startswith("FUND_SERVICE_TOKEN="))
        for account in ("member", "admin", "outsider"):
            with self.subTest(account=account):
                status, tokens = post("google", {"idToken": "local-" + account})
                self.assertEqual(status, 200)
                jwt = tokens["accessToken"]
                public = {"Authorization": "Bearer " + jwt}
                status, funds = get("https://127.0.0.1:8080/api/v1/funds", public, TLS)
                self.assertEqual(status, 200)
                headers = {"Authorization": "Bearer " + service, "X-Actor-Token": jwt}
                url = (f"https://127.0.0.1:8082/internal/v1/funds/{seed['fundId']}/access"
                       f"?actorId={seed[account + 'Id']}&on={seed['paidOn']}")
                self.assertEqual(get(url, public, context)[0], 401)
                status, access = get(url, headers, context)
                if account == "outsider":
                    self.assertEqual(funds["items"], [])
                    self.assertEqual((status, access["code"]), (404, "NOT_FOUND"))
                else:
                    self.assertEqual(status, 200)
                    self.assertEqual(access, examples[account]["value"])
                    self.assertEqual(funds["items"], [{"id": seed["fundId"], "name": "Demo Fund",
                                                       "role": access["role"]}])
                    wrong = url.replace(seed[account + "Id"], seed["outsiderId"])
                    self.assertEqual(get(wrong, headers, context)[0], 401)
                    foreign = url.replace(seed["fundId"], seed["outsiderId"])
                    self.assertEqual(get(foreign, headers, context)[0], 404)
                post("logout", {"refreshToken": tokens["refreshToken"]})


if __name__ == "__main__":
    unittest.main()
