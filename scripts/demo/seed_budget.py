#!/usr/bin/env python3
"""Add a fictitious current account with a budget to a workspace seeded by seed_demo.py.

Shows what the first demo data does not have: payees, budget categories and splits, a planned
operation (forecast balance), bank details, and the purpose / risk categories of the assets.

    python3 scripts/demo/seed_budget.py [--url http://localhost:8080] [--email demo@example.com] [--lang en]
"""
import argparse
import random
from datetime import date, timedelta

import requests

p = argparse.ArgumentParser()
p.add_argument("--url", default="http://localhost:8080")
p.add_argument("--email", default="demo@example.com")
p.add_argument("--name", default="Demo")
p.add_argument("--lang", default="fr", choices=["fr", "en"], help="Language of the data, the same as for seed_demo.py")
p.add_argument("--today", default=date.today().isoformat())
args = p.parse_args()
TODAY = date.fromisoformat(args.today)
API = args.url.rstrip("/") + "/api/v1"

s = requests.Session()
s.get(API + "/auth/providers")
xsrf = {"X-XSRF-TOKEN": s.cookies.get("XSRF-TOKEN")}
s.post(API + "/auth/dev-login", json={"email": args.email, "name": args.name}, headers=xsrf).raise_for_status()
s.headers["Authorization"] = "Bearer " + s.post(API + "/auth/token", headers=xsrf).json()["accessToken"]
s.headers["X-Workspace-Id"] = str(s.get(API + "/me").json()["workspaces"][0]["workspaceId"])


def call(method, path, body=None):
    r = s.request(method, API + path, json=body)
    if r.status_code >= 400:
        raise SystemExit(f"{method} {path} -> {r.status_code} {r.text}\n{body}")
    return r.json() if r.content else None


ENGLISH = {
    "Compte courant": "Current account", "Alimentation": "Food", "Courses": "Groceries", "Restaurant": "Restaurant",
    "Logement": "Home", "Prêt immobilier": "Mortgage", "Énergie": "Energy", "Internet et mobile": "Internet and mobile",
    "Entretien": "Upkeep", "Transports": "Transport", "Carburant": "Fuel", "Train": "Train",
    "Crédit auto": "Car loan", "Loisirs": "Leisure", "Sorties": "Outings", "Livres et jeux": "Books and games",
    "Vacances": "Holidays", "Santé": "Health", "Pharmacie": "Pharmacy", "Mutuelle": "Health insurance",
    "Revenus": "Income", "Salaire": "Salary", "Remboursements": "Refunds", "Solde de départ": "Opening balance",
    "Électricité Verte": "Green Power", "Mutuelle Azur": "Azur Health", "Atelier Nova": "Nova Studio", "Auto Crédit": "Auto Credit",
    "Bistrot du Marché": "Market Bistro", "Station du Pont": "Bridge Station", "Librairie Papier": "Paper Bookshop", "Pharmacie du Centre": "Central Pharmacy",
    "Cinéma Lumière": "Lumière Cinema", "Marché Bio": "Organic Market", "Gîte des Pins": "Pine Cottage", "Une semaine en juillet": "A week in July",
    "Courses et cadeaux": "Groceries and gifts", "Jeu de société": "Board game",
}


def tr(fr):
    """French text, or its English version with --lang en; "Category:Subcategory" is translated part by part."""
    if args.lang == "fr" or not fr:
        return fr
    return ":".join(ENGLISH.get(part, part) for part in fr.split(":"))


ACCOUNT = tr("Compte courant")
if any(a["account"]["name"] == ACCOUNT for a in call("GET", "/accounts")):
    raise SystemExit("The current account already exists.")
lists = call("GET", "/lists")
ids = {k: {v["code"]: v["listValueId"] for v in vals} for k, vals in lists.items()}
OP, EXPENSE_FAMILY, TAG = ids["OPERATION_TYPE"], ids["EXPENSE_FAMILY"], ids["TAG"]

# --- Purpose and risk level of the assets --------------------------------------------------
TAGS = {
    "WLD": ("RETIREMENT", "DYNAMIC"), "EM": ("RETIREMENT", "AGGRESSIVE"), "AI": ("INVESTMENT", "AGGRESSIVE"), "SU": ("INVESTMENT", "AGGRESSIVE"),
    "TTE": ("INVESTMENT", "AGGRESSIVE"), "FDS_EURO": ("PROJECT", "DEFENSIVE"), "LIVRET_A": ("EMERGENCY_FUND", "DEFENSIVE"), "CASH_PEA": ("INVESTMENT", "DEFENSIVE"),
}
for a in call("GET", "/assets"):
    if a["code"] in TAGS:
        call("PUT", f"/assets/{a['assetId']}", {**a, "categoryTagIds": [TAG[c] for c in TAGS[a["code"]]]})

# --- Budget categories -----------------------------------------------------------------------
CATEGORIES = [  # kind, name, expense family, subcategories
    ("EXPENSE", "Alimentation", "EVERYDAY", ["Courses", "Restaurant"]),
    ("EXPENSE", "Logement", "FIXED", ["Prêt immobilier", "Énergie", "Internet et mobile", "Entretien"]),
    ("EXPENSE", "Transports", "EVERYDAY", ["Carburant", "Train", "Crédit auto"]),
    ("EXPENSE", "Loisirs", "LEISURE", ["Sorties", "Livres et jeux", "Vacances"]),
    ("EXPENSE", "Santé", "EVERYDAY", ["Pharmacie", "Mutuelle"]),
    ("INCOME", "Revenus", None, ["Salaire", "Remboursements"]),
]
CAT = {}
for i, (kind, name, family, subs) in enumerate(CATEGORIES):
    parent = call("POST", "/categories", {"name": tr(name), "kind": kind, "familyId": EXPENSE_FAMILY.get(family), "sortOrder": (i + 1) * 10})["categoryId"]
    CAT[name] = parent
    for j, sub in enumerate(subs):
        CAT[f"{name}:{sub}"] = call("POST", "/categories", {"name": tr(sub), "kind": kind, "parentId": parent, "sortOrder": (j + 1) * 10})["categoryId"]

# --- Current account ---------------------------------------------------------------------------
opened = date(TODAY.year, 1, 2)
asset = call("POST", "/assets", {"name": ACCOUNT, "code": "CC", "assetClassId": ids["ASSET_CLASS"]["CASH"], "familyId": ids["FAMILY"].get("CASH"),
                                 "interestMethod": "NONE", "categoryTagIds": [TAG["EMERGENCY_FUND"], TAG["DEFENSIVE"]]})["assetId"]
acc = call("POST", "/accounts", {"name": ACCOUNT, "accountTypeId": ids["ACCOUNT_TYPE"]["CASH"], "institution": "Banque Horizon", "openingDate": opened.isoformat()})["accountId"]
pos = call("POST", f"/accounts/{acc}/positions", {"assetId": asset})["positionId"]


def op(d, amount, payee, category=None, comment=None, splits=None):
    if splits is None:
        splits = [{"categoryId": CAT[category]}] if category else None
    call("POST", "/operations", {"positionId": pos, "operationDate": d.isoformat(), "operationTypeId": OP["DEPOSIT" if amount > 0 else "WITHDRAWAL"],
                                 "amount": amount, "payee": tr(payee), "comment": tr(comment), "splits": splits})


rng = random.Random(24)
op(opened, 2400, "Banque Horizon", comment="Solde de départ")
MONTHLY = [  # day, amount, payee, category
    (3, -590.42, "Banque Horizon", "Logement:Prêt immobilier"), (4, -38.99, "Fibre & Co", "Logement:Internet et mobile"),
    (6, -96.40, "Électricité Verte", "Logement:Énergie"), (8, -54.20, "Mutuelle Azur", "Santé:Mutuelle"),
    (10, -413.72, "Auto Crédit", "Transports:Crédit auto"), (28, 2650.00, "Atelier Nova", "Revenus:Salaire"),
]
OCCASIONAL = [  # payee, category, min, max
    ("Bistrot du Marché", "Alimentation:Restaurant", 24, 62), ("Station du Pont", "Transports:Carburant", 45, 72), ("Librairie Papier", "Loisirs:Livres et jeux", 12, 48),
    ("Pharmacie du Centre", "Santé:Pharmacie", 8, 35), ("Cinéma Lumière", "Loisirs:Sorties", 18, 40), ("Rail Express", "Transports:Train", 35, 110),
]
for month in range(1, TODAY.month + 1):
    ops = [(date(TODAY.year, month, d), a, who, cat, None) for d, a, who, cat in MONTHLY]
    ops += [(date(TODAY.year, month, d), -round(rng.uniform(70, 135), 2), "Marché Bio", "Alimentation:Courses", None) for d in (5, 12, 19, 26)]
    ops += [(date(TODAY.year, month, rng.randint(2, 27)), -round(rng.uniform(lo, hi), 2), who, cat, None) for who, cat, lo, hi in OCCASIONAL]
    if month == 7:
        ops.append((date(TODAY.year, 7, 15), -860.00, "Gîte des Pins", "Loisirs:Vacances", "Une semaine en juillet"))
    for d, a, who, cat, comment in sorted(ops):
        if d <= TODAY:
            op(d, a, who, cat, comment)
d = TODAY - timedelta(days=6)
op(d, -148.30, "Hyper Plaine", comment="Courses et cadeaux", splits=[
    {"categoryId": CAT["Alimentation:Courses"], "amount": -96.40}, {"categoryId": CAT["Loisirs:Livres et jeux"], "amount": -39.90, "memo": tr("Jeu de société")},
    {"categoryId": CAT["Santé:Pharmacie"], "amount": -12.00}])
# Planned: counts in the forecast balance only.
op(TODAY + timedelta(days=10), -590.42, "Banque Horizon", "Logement:Prêt immobilier")
# A well-known example IBAN (valid check digits, no real account).
call("PUT", f"/accounts/{acc}/bank-details", {"iban": "FR76 3000 6000 0112 3456 7890 189", "bic": "HRZNFRPPXXX"})
print("Done:", ACCOUNT, acc)
