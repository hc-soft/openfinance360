import os
import sys
import unittest
from datetime import date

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



class _Json:
    def __init__(self, data):
        self.data = data

    def json(self):
        return self.data


class CragrCardsTest(unittest.TestCase):
    """The deferred debit cards of Crédit Agricole, on a fake website."""

    def setUp(self):
        operations = {
            3: [{"date_heure_achat": "2026-12-20T10:00:00", "libelle": "BAKERY", "montant_impute": "-4.50"}],
            2: [{"date_heure_achat": "2026-12-02T09:00:00", "libelle": "BOOKS", "libelle_complementaire": "PARIS", "montant_impute": -30}],
            1: [{"date_heure_achat": "2026-10-30T09:00:00", "libelle": "OLD", "montant_impute": "-1,00"}],
        }
        cards = [{"pan_masque": "XXXX XXXX XXXX 1234", "date_fin_validite": "2029-01-31", "porteur": "M  JOHN DOE"}]
        periods = {
            "differe_en_cours": {"id_differe": 3, "date_arrete": "2027-01-18", "date_prelevement": "2027-01-29"},
            "differe_arrete_non_preleve": {"id_differe": 2, "date_arrete": "2026-12-18", "date_prelevement": "2026-12-31"},
            "differes_preleves": [{"id_differe": 1, "date_arrete": "2026-11-18", "date_prelevement": "2026-11-30"}],
        }
        posted = self.posted = []

        class Browser:
            BASEURL = "https://bank.test"
            region = "ca-test"
            marche = "particulier"
            url = "https://cards.test/fe/authorize?code=abc"

            def __init__(self):
                nothing = type("Cookies", (), {"clear": lambda s, d: None})()
                self.session = type("Session", (), {"cookies": nothing})()
                self.page = type("Page", (), {"get_context_id": lambda s: "ctx"})()
                self.sso = self.authorize = type("Url", (), {"go": lambda s, **kw: None})()

            def location(self, url, **kw):
                pass

            def open(self, url, json=None, **kw):
                if url.endswith("/cartes/differes"):
                    return _Json([{"numeroCompte": "111"}])
                if url.endswith("/compte"):
                    return _Json({"cartes": cards})
                if url.endswith("/differes"):
                    return _Json(periods)
                if url.endswith("/differe/operations"):
                    posted.append(json["mois_differes"])
                    return _Json(operations[json["mois_differes"]])
                return _Json({"state": "s", "clientId": "c"})

        self.backend = type("Backend", (), {"browser": Browser()})()
        self.accounts = [type("Account", (), {"id": i})() for i in ("111", "222")]

    def read(self, wanted=(), since=None):
        return bridge._cragr_cards(self.backend, self.accounts, set(wanted), since, ())

    def test_card_with_its_paying_account(self):
        [card] = self.read()
        self.assertEqual(("CARD-111-1234", "CARD", "111"), (card["id"], card["type"], card["cardOf"]))
        self.assertEqual(("Carte 1234 M JOHN DOE", "-34.50"), (card["label"], card["balance"]))
        self.assertEqual((18, 31), (card["cardCutoffDay"], card["cardDebitDay"]))
        self.assertIsNone(card["transactions"])
        self.assertEqual([3, 2], self.posted)  # the debited periods are not read

    def test_purchases_since_a_date(self):
        [card] = self.read(["CARD-111-1234"], date(2026, 11, 1))
        self.assertEqual([("2026-12-20", "-4.50", "BAKERY"), ("2026-12-02", "-30", "BOOKS")],
                         [(t["date"], t["amount"], t["label"]) for t in card["transactions"]])
        self.assertEqual("BOOKS PARIS", card["transactions"][1]["raw"])
        self.assertEqual([3, 2, 1], self.posted)

if __name__ == "__main__":
    unittest.main()
