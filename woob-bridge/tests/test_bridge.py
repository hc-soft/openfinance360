import os
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
os.environ["WOOB_MODULES_PATH"] = os.path.join(HERE, "modules")
sys.path.insert(0, os.path.dirname(HERE))

import bridge  # noqa: E402

bridge.MODULES["fakebank"] = "Fake bank"


def call(**kw):
    req = {"module": "fakebank", "params": {"login": "12345678901", "password": "123456"}}
    req.update(kw)
    return bridge.fetch(req)


class BridgeTest(unittest.TestCase):
    def test_fields(self):
        fields = bridge.module_fields("fakebank")
        self.assertEqual(["login", "password"], [f["name"] for f in fields])
        self.assertEqual([False, True], [f["secret"] for f in fields])

    def test_bad_password(self):
        r = call(params={"login": "1", "password": "000000"}, interactive=True)
        self.assertEqual(("ERROR", "BAD_LOGIN"), (r["status"], r["kind"]))

    def test_background_call_needs_the_user(self):
        r = call()
        self.assertEqual(("ERROR", "NEED_INTERACTIVE"), (r["status"], r["kind"]))

    def test_code_then_state_then_history(self):
        r = call(interactive=True)
        self.assertEqual(("NEED_INPUT", "CODE"), (r["status"], r["kind"]))
        self.assertEqual(["code"], r["fields"])
        self.assertIn("SMS", r["message"])
        r = call(interactive=True, answers={"code": "4242"}, state=r["state"])
        self.assertEqual("OK", r["status"], r)
        self.assertTrue(r["state"]["trusted"])
        # Later, unattended: the state is enough.
        r = call(state=r["state"], accounts=["LA1"], since="2026-11-01")
        self.assertEqual("OK", r["status"], r)
        a = r["accounts"][1]
        self.assertEqual(("LA1", "Livret A", "LIVRET_A", "EUR", "1162.34"), (a["id"], a["label"], a["type"], a["currency"], a["balance"]))
        self.assertEqual(("12345678901", "FR7630004000031234567890143", "2015-03-02"), (a["number"], a["iban"], a["openingDate"]))
        self.assertEqual("MME MARIE DUPONT / M. JEAN DUPONT", a["owner"])
        self.assertEqual(["2026-12-10", "2026-11-02"], [t["date"] for t in a["transactions"]])
        self.assertEqual("150", a["transactions"][0]["amount"])

    def test_a_history_that_fails_leaves_the_other_accounts(self):
        r = call(state={"trusted": True}, accounts=["PEA1", "LA1"], since="2026-11-01")
        self.assertEqual("OK", r["status"], r)
        pea, livret = r["accounts"]
        self.assertEqual(("2100", None, "AttributeError: page not read"), (pea["balance"], pea["transactions"], pea["error"]))
        self.assertEqual((2, None), (len(livret["transactions"]), livret["error"]))

    def test_unknown_module(self):
        r = bridge.fetch({"module": "nope", "params": {}})
        self.assertEqual("UNKNOWN_MODULE", r["kind"])


if __name__ == "__main__":
    unittest.main()
