#!/usr/bin/env python3
"""Seed an empty OpenFinance360 workspace with fictitious demo data, through the REST API.

Needs a backend with DEV_LOGIN_ENABLED=true and the e-mail below in SERVER_ADMIN_EMAILS.
All names, amounts and prices are fictitious (prices are a deterministic random walk).

    python3 scripts/demo/seed_demo.py [--url http://localhost:8080] [--email demo@example.com]

Content (about 200,000 EUR in total):
- PEA funded in three deposits, invested in 1 ETF and 3 stocks (2 or 3 operations each).
- Two life insurance contracts with an initial deposit and a 500 EUR monthly DCA over the last
  12 months (50 % ETF World, 20 % ETF Emerging markets, 30 % euro fund), plus monthly recurring
  templates so the next occurrences show up as "due".
- Livret A: 5,000 then 3,000, with its rate history and interest.
"""
import argparse
import math
import random
from datetime import date, timedelta

import requests

p = argparse.ArgumentParser()
p.add_argument("--url", default="http://localhost:8080")
p.add_argument("--email", default="demo@example.com")
p.add_argument("--name", default="Demo")
p.add_argument("--today", default=date.today().isoformat())
p.add_argument("--lang", default="fr", choices=["fr", "en"], help="Language of the UI and of the data (names, comments)")
args = p.parse_args()
TODAY = date.fromisoformat(args.today)
API = args.url.rstrip("/") + "/api/v1"

# --- Session -------------------------------------------------------------------------------
s = requests.Session()
s.get(API + "/auth/providers")
xsrf = {"X-XSRF-TOKEN": s.cookies.get("XSRF-TOKEN")}
s.post(API + "/auth/dev-login", json={"email": args.email, "name": args.name}, headers=xsrf).raise_for_status()
token = s.post(API + "/auth/token", headers=xsrf).json()["accessToken"]
s.headers["Authorization"] = "Bearer " + token
me = s.get(API + "/me").json()
s.headers["X-Workspace-Id"] = str(me["workspaces"][0]["workspaceId"])


def call(method, path, body=None):
    r = s.request(method, API + path, json=body)
    if r.status_code >= 400:
        raise SystemExit(f"{method} {path} -> {r.status_code} {r.text}\n{body}")
    return r.json() if r.content else None


if call("GET", "/accounts"):
    raise SystemExit("The workspace already has accounts: reset the database first.")

lists = call("GET", "/lists")
ids = {k: {v["code"]: v["listValueId"] for v in vals} for k, vals in lists.items()}
ACC, CLS, OP = ids["ACCOUNT_TYPE"], ids["ASSET_CLASS"], ids["OPERATION_TYPE"]

EN = args.lang == "en"


def tr(fr, en):
    return en if EN else fr


ws = call("GET", "/workspace")
call("PUT", "/workspace", {**ws, "defaultLocale": args.lang})

# --- Assets and prices ---------------------------------------------------------------------
START = date(2025, 1, 2)
rng = random.Random(360)


def walk(p0, p1, vol):
    """Daily business-day closes from START to TODAY, from p0 to p1 (Brownian bridge on log price)."""
    days = [START + timedelta(d) for d in range((TODAY - START).days + 1)]
    days = [d for d in days if d.weekday() < 5]
    n = len(days) - 1
    steps = [rng.gauss(0, vol) for _ in range(n)]
    drift = (math.log(p1 / p0) - sum(steps)) / n
    out, lp = {}, math.log(p0)
    for i, d in enumerate(days):
        out[d] = round(math.exp(lp), 2)
        if i < n:
            lp += steps[i] + drift
    return out


FAMILIES = {  # code: (fr, en)
    "WORLD_EQUITY": ("Actions monde", "World equity"),
    "EMERGING_EQUITY": ("Actions émergentes", "Emerging markets equity"),
    "FRENCH_EQUITY": ("Actions françaises", "French equity"),
    "SECURED": ("Fonds sécurisés", "Secured funds"),
    "REGULATED_SAVINGS": ("Épargne réglementée", "Regulated savings"),
    "CASH": ("Liquidités", "Cash"),
}
FAM = {code: call("POST", "/lists/FAMILY", {"code": code, "sortOrder": i, "labels": {"fr": fr, "en": en}})["listValueId"]
       for i, (code, (fr, en)) in enumerate(FAMILIES.items())}


def asset(name, code, cls, family, interest="NONE", tags=()):
    return call("POST", "/assets", {"name": name, "code": code, "assetClassId": CLS[cls], "familyId": FAM[family],
                                    "interestMethod": interest, "tags": list(tags)})["assetId"]


market = {  # code: (name, class, family, start price, end price, daily vol, tags)
    "WLD": ("ETF MSCI World", "ETF_EQUITY", "WORLD_EQUITY", 28.40, 34.10, 0.009, ["ETF"]),
    "EM": ("ETF MSCI Emerging Markets", "ETF_EQUITY", "EMERGING_EQUITY", 21.80, 25.30, 0.011, ["ETF"]),
    "AI": ("Air Liquide", "STOCK", "FRENCH_EQUITY", 158.0, 171.0, 0.012, ["CAC40"]),
    "SU": ("Schneider Electric", "STOCK", "FRENCH_EQUITY", 238.0, 262.0, 0.015, ["CAC40"]),
    "TTE": ("TotalEnergies", "STOCK", "FRENCH_EQUITY", 57.5, 54.2, 0.013, ["CAC40"]),
}
A, PRICES = {}, {}
for code, (name, cls, family, p0, p1, vol, tags) in market.items():
    A[code] = asset(name, code, cls, family, tags=tags)
    PRICES[code] = walk(p0, p1, vol)
    print(f"prices {code}: {len(PRICES[code])}")
    for d, px in PRICES[code].items():
        call("POST", "/prices", {"assetId": A[code], "priceDate": d.isoformat(), "price": px})
A["EUR_FUND"] = asset(tr("Fonds euro", "Euro fund"), "FDS_EURO", "EURO_FUND", "SECURED", interest="DAILY")
A["LIVRET_A"] = asset("Livret A", "LIVRET_A", "SAVINGS", "REGULATED_SAVINGS", interest="FORTNIGHT")
A["CASH"] = asset(tr("Espèces PEA", "PEA cash"), "CASH_PEA", "CASH", "CASH")


def price(code, d):
    while d not in PRICES[code]:
        d -= timedelta(1)
    return PRICES[code][d]


# --- Helpers ---------------------------------------------------------------------------------
def account(name, typ, institution, opened):
    return call("POST", "/accounts", {"name": name, "accountTypeId": ACC[typ], "institution": institution,
                                      "openingDate": opened.isoformat()})["accountId"]


def position(account_id, asset_code):
    return call("POST", f"/accounts/{account_id}/positions", {"assetId": A[asset_code]})["positionId"]


def op(pos, typ, d, amount, quantity=None, counterpart=None, comment=None):
    body = {"positionId": pos, "operationDate": d.isoformat(), "operationTypeId": OP[typ], "amount": amount,
            "quantity": quantity, "counterpartPositionId": counterpart, "comment": comment}
    return call("POST", "/operations", body)


def buy(pos, code, cash, d, amount, comment=None):
    px = price(code, d)
    qty = math.floor(amount / px)
    op(pos, "BUY", d, round(qty * px, 2), qty, counterpart=cash, comment=comment)


def fund_deposit(pos, code, d, amount, comment=None):
    """Deposit on a unit-linked fund: units at the day's price."""
    px = price(code, d)
    op(pos, "DEPOSIT", d, amount, round(amount / px, 4), comment=comment)


# --- PEA -----------------------------------------------------------------------------------
pea = account("PEA", "PEA", "Banque Horizon", date(2025, 1, 10))
cash, wld, ai, su, tte = (position(pea, c) for c in ("CASH", "WLD", "AI", "SU", "TTE"))
op(cash, "DEPOSIT", date(2025, 1, 15), 55000, comment=tr("Premier versement", "First deposit"))
op(cash, "DEPOSIT", date(2025, 6, 16), 40000, comment=tr("Deuxième versement", "Second deposit"))
op(cash, "DEPOSIT", date(2026, 2, 16), 25000, comment=tr("Troisième versement", "Third deposit"))
buy(wld, "WLD", cash, date(2025, 1, 20), 25000)
buy(wld, "WLD", cash, date(2025, 6, 20), 20000)
buy(wld, "WLD", cash, date(2026, 2, 20), 12000)
buy(ai, "AI", cash, date(2025, 1, 22), 10000)
buy(ai, "AI", cash, date(2025, 10, 10), 8000)
buy(su, "SU", cash, date(2025, 1, 23), 10000)
buy(su, "SU", cash, date(2025, 6, 25), 10000)
buy(su, "SU", cash, date(2026, 2, 25), 7000)
buy(tte, "TTE", cash, date(2025, 6, 26), 8000)
buy(tte, "TTE", cash, date(2026, 3, 2), 6000)
call("POST", "/operations/income", {"sourcePositionId": tte, "destinationPositionId": cash,
                                    "operationDate": "2026-06-24", "amount": 412.80, "comment": tr("Dividende", "Dividend")})

# --- Life insurance with monthly DCA -------------------------------------------------------
SPLIT = {"WLD": 0.5, "EM": 0.2, "EUR_FUND": 0.3}
contracts = [  # name, institution, opened, initial deposits, monthly DCA
    (tr("Assurance vie Horizon", "Horizon life insurance"), "Horizon Vie", date(2025, 3, 10), {"EUR_FUND": 20000, "WLD": 10000}, 300),
    (tr("Assurance vie Sérénité", "Sérénité life insurance"), "Sérénité Assurances", date(2025, 5, 12), {"EUR_FUND": 15000}, 200),
]
def add_months(d, n):
    return date(d.year + (d.month - 1 + n) // 12, (d.month - 1 + n) % 12 + 1, d.day)


# The latest 5th of the month is left "due" (to confirm in the UI); the 12 months before are recorded.
next_dca = date(TODAY.year, TODAY.month, 5) if TODAY.day >= 5 else add_months(date(TODAY.year, TODAY.month, 5), -1)
past = [add_months(next_dca, -i) for i in range(12, 0, -1)]
for name, inst, opened, initial, monthly in contracts:
    acc = account(name, "LIFE_INSURANCE", inst, opened)
    pos = {c: position(acc, c) for c in SPLIT}
    call("POST", f"/positions/{pos['EUR_FUND']}/rates", {"annualRate": 0.025, "effectiveDate": "2025-01-01", "endDate": "2025-12-31", "comment": tr("Taux servi 2025", "2025 rate")})
    call("POST", f"/positions/{pos['EUR_FUND']}/rates", {"annualRate": 0.023, "effectiveDate": "2026-01-01", "comment": tr("Taux 2026 (estimé)", "2026 rate (estimated)")})
    for c, amount in initial.items():
        if c == "EUR_FUND":
            op(pos[c], "DEPOSIT", opened, amount, comment=tr("Versement initial", "Initial deposit"))
        else:
            fund_deposit(pos[c], c, opened, amount, comment=tr("Versement initial", "Initial deposit"))
    for m in past:
        for c, share in SPLIT.items():
            amount = round(monthly * share, 2)
            if c == "EUR_FUND":
                op(pos[c], "DEPOSIT", m, amount, comment=tr("DCA mensuel", "Monthly DCA"))
            else:
                fund_deposit(pos[c], c, m, amount, comment=tr("DCA mensuel", "Monthly DCA"))
    # Interest credited at year end on the euro fund (estimated afterwards).
    days = (date(2025, 12, 31) - opened).days
    op(pos["EUR_FUND"], "INTEREST", date(2025, 12, 31), round(initial["EUR_FUND"] * 0.025 * days / 365, 2), comment=tr("Participation aux bénéfices 2025", "2025 profit sharing"))
    # Monthly recurring templates: the next DCA occurrences show up as due.
    for c, share in SPLIT.items():
        call("POST", "/recurring", {"positionId": pos[c], "operationTypeId": OP["DEPOSIT"], "amount": round(monthly * share, 2),
                                    "frequency": "MONTHLY", "nextDate": next_dca.isoformat(),
                                    "comment": tr("DCA mensuel", "Monthly DCA")})

# --- Livret A ------------------------------------------------------------------------------
livret_acc = account("Livret A", "SAVINGS", "Banque Horizon", date(2025, 2, 1))
livret = position(livret_acc, "LIVRET_A")
for rate, start, end in ((0.03, "2025-01-01", "2025-01-31"), (0.024, "2025-02-01", "2025-07-31"), (0.017, "2025-08-01", "2026-01-31"), (0.015, "2026-02-01", None)):
    call("POST", f"/positions/{livret}/rates", {"annualRate": rate, "effectiveDate": start, "endDate": end})
op(livret, "DEPOSIT", date(2025, 2, 3), 5000, comment=tr("Ouverture", "Opening"))
op(livret, "DEPOSIT", date(2025, 9, 1), 3000)
op(livret, "INTEREST", date(2025, 12, 31), 96.46, comment=tr("Intérêts 2025", "2025 interest"))

# --- Real estate and loans ----------------------------------------------------------------
home = call("POST", "/properties", {
    "name": tr("Maison", "House"), "usage": "MAIN_RESIDENCE", "ownershipPct": 50, "acquisitionDate": "2019-06-14",
    "acquisitionPrice": 320000, "acquisitionFees": 24000, "growth": {"prudent": 0.0, "central": 0.015, "optimistic": 0.03},
})["propertyId"]
for year, value in ((2023, 355000), (2024, 348000), (2025, 352000), (2026, 360000)):
    call("POST", f"/properties/{home}/values", {"valueDate": f"{year}-06-30", "value": value, "comment": tr("Estimation", "Estimate")})
call("POST", "/loans", {
    "name": tr("Prêt maison", "House mortgage"), "kind": "MORTGAGE", "propertyId": home, "principal": 280000, "annualRate": 0.0135,
    "durationMonths": 300, "startDate": "2019-06-14", "insuranceMonthly": 42, "ownershipPct": 50,
})
flat = call("POST", "/properties", {
    "name": tr("Studio Lyon", "Studio flat"), "usage": "RENTAL", "acquisitionDate": "2023-03-01", "acquisitionPrice": 145000,
    "acquisitionFees": 12000, "monthlyRent": 650, "rentGrowth": 0.015, "vacancyPct": 4, "managementPct": 7, "propertyTax": 780,
    "condoFees": 540, "insurance": 120, "otherCharges": 150, "incomePositionId": livret,
})["propertyId"]
call("POST", f"/properties/{flat}/values", {"valueDate": "2026-01-15", "value": 150000})
flat_loan = call("POST", "/loans", {
    "name": tr("Prêt studio", "Studio loan"), "kind": "MORTGAGE", "propertyId": flat, "principal": 130000, "annualRate": 0.032,
    "durationMonths": 240, "startDate": "2023-03-01", "insuranceMonthly": 18,
})["loanId"]
call("POST", f"/loans/{flat_loan}/prepayments", {"prepaymentDate": "2028-03-15", "amount": 20000, "mode": "REDUCE_DURATION", "fees": 600})
call("POST", "/loans", {
    "name": tr("Crédit auto", "Car loan"), "kind": "CAR", "principal": 18000, "annualRate": 0.049, "durationMonths": 48,
    "startDate": "2025-09-10",
})

# --- Projection plan: DCA per year and one-off events -------------------------------------
call("POST", "/projection-plan/dca", {"assetId": A["WLD"], "fromYear": TODAY.year + 1, "toYear": TODAY.year + 3, "yearlyAmount": 6000, "frequency": "QUARTERLY"})
call("POST", "/projection-plan/events", {"label": tr("Voiture", "Car"), "eventDate": f"{TODAY.year + 4}-06-01", "amount": -22000})
call("POST", "/projection-plan/events", {"label": tr("Prime exceptionnelle", "Bonus"), "eventDate": f"{TODAY.year + 1}-03-31", "amount": 8000, "positionId": livret})

print("Done. Accounts:", [a["account"]["name"] for a in call("GET", "/accounts")])
