"""
Woob bridge: a small HTTP service, reachable only from the backend on the Compose network, that signs
in to a bank's website with Woob and returns its accounts and their history as JSON.

It keeps nothing: the backend sends the module, the decrypted login, the browser state saved after the
previous call, and any code the user typed (SMS, app validation). The answer carries the new state.
"""

from __future__ import annotations

import json
import logging
import os
import re
import sys
import traceback
from itertools import chain
from datetime import date, datetime
from decimal import Decimal
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any

log = logging.getLogger("woob-bridge")

MODULES_PATH = os.environ.get("WOOB_MODULES_PATH", "/opt/woob/modules")
TOKEN = os.environ.get("WOOB_BRIDGE_TOKEN", "")
# The institutions the app offers. Others can be added after checking their module.
MODULES = {
    "cragr": "Crédit Agricole",
    "boursorama": "BoursoBank",
    "spirica": "Spirica (Linxea)",
    "cmes": "CIC / Crédit Mutuel Épargne Salariale",
}
INTERACTIVE = "request_information"


class MemoryStorage:
    """Woob storage kept in memory for one call, seeded with the state the backend sent."""

    def __init__(self, state: dict | None):
        self.data: dict = {"backends": {}}
        self.initial = state or {}

    def load(self, what, name, default=None):
        self.data.setdefault(what, {})[name] = dict(default or {})
        if what == "backends" and self.initial:
            self.data[what][name]["browser_state"] = self.initial

    def save(self, what, name):
        pass

    def set(self, what, name, *args):
        d = self.data.setdefault(what, {}).setdefault(name, {})
        *path, key, value = args
        for p in path:
            d = d.setdefault(p, {})
        d[key] = value

    def delete(self, what, name, *args):
        d = self.data.get(what, {}).get(name, {})
        for p in args[:-1]:
            d = d.get(p, {})
        d.pop(args[-1], None)

    def get(self, what, name, *args, default=None):
        d = self.data.get(what, {}).get(name, {})
        for p in args:
            if not isinstance(d, dict) or p not in d:
                return default
            d = d[p]
        return d



def _woob():
    from woob.core.woob import WoobBase

    return WoobBase(modules_path=MODULES_PATH)


def _enum(v: Any, enum: Any = None) -> str | None:
    if v is None or type(v).__name__ == "NotAvailableType":
        return None
    if isinstance(v, int) and enum is not None:
        # Woob's enums are plain classes of int constants (AccountType.LIVRET_A == 28).
        names = {val: key for key, val in vars(enum).items() if key.isupper() and isinstance(val, int)}
        return names.get(v, str(v))
    return getattr(v, "name", None) or str(v)


def _num(v: Any) -> str | None:
    try:
        return None if v is None or isinstance(v, type(NotImplemented)) else str(Decimal(v))
    except Exception:
        return None


def _date(v: Any) -> str | None:
    if isinstance(v, datetime):
        return v.date().isoformat()
    if isinstance(v, date):
        return v.isoformat()
    return None


def _str(v: Any) -> str | None:
    return v if isinstance(v, str) and v else None


def _owner(a: Any) -> str | None:
    """Names of the holders the bank gives (account party), holders first, joined with " / "."""
    party = getattr(a, "party", None)
    identities = getattr(party, "party_identities", None) if party is not None else None
    if not isinstance(identities, list):
        return None
    names: list[str] = []
    for p in sorted(identities, key=lambda p: 0 if str(_enum(getattr(p, "role", None))).upper() == "HOLDER" else 1):
        n = _str(getattr(p, "full_name", None))
        if n and n not in names:
            names.append(n)
    return " / ".join(names) or None


def module_fields(name: str) -> list[dict]:
    """The login fields of a module (not the transient ones Woob uses for 2FA)."""
    from woob.tools.value import ValueBackendPassword, ValueTransient

    module = _woob().modules_loader.get_or_load_module(name)
    fields = []
    for key, value in module.config.items():
        if isinstance(value, ValueTransient) or key.startswith("_"):
            continue
        choices = None
        if value.choices:
            choices = [{"value": k, "label": str(v)} for k, v in value.choices.items()]
        fields.append({
            "name": key,
            "label": value.label or key,
            "secret": isinstance(value, ValueBackendPassword) and bool(getattr(value, "masked", True)),
            "required": bool(value.required),
            "default": value.default if isinstance(value.default, str) else None,
            "choices": choices,
            "regexp": value.regexp,
        })
    return fields


def fix_boursorama(backend: Any) -> None:
    """
    History of a PEA: the module reads the page's BRS_CONFIG for the user hash, but the page class of the PEA
    (SavingMarketPage) has no such method, so it raised AttributeError and the whole sync failed. The hash only
    serves to open the detail of transactions that have an id, which that page never gives: an empty one will do.
    Still in Woob's master on 2026-12-23; does nothing once the class has the method.
    """
    page = getattr(sys.modules.get(type(backend).BROWSER.__module__), "SavingMarketPage", None)
    if page is not None and not hasattr(page, "get_json_config"):
        page.get_json_config = lambda self: {"USER_HASH": ""}


FIXES = {"boursorama": fix_boursorama}


def _history(backend: Any, account: Any, since: date | None, transaction_type: Any, card: bool = False) -> list[dict]:
    txs = []
    lines = backend.iter_history(account)
    if card:
        # The purchases of the period not debited yet are "coming" ones.
        lines = chain(backend.iter_coming(account), lines)
    for t in lines:
        # A card line is dated at its debit by the bank: record it on the day of the purchase (rdate).
        d = getattr(t, "rdate", None) if card else None
        if not isinstance(d, (date, datetime)):
            d = t.date if isinstance(t.date, (date, datetime)) else t.rdate
        if not isinstance(d, (date, datetime)):
            continue
        if since and _date(d) < since.isoformat():
            if card:
                continue  # sorted by debit date, not by purchase date
            break  # Woob lists the history newest first
        txs.append({
            "id": _str(getattr(t, "id", None)),
            "date": _date(d),
            "valueDate": _date(getattr(t, "vdate", None)),
            "amount": _num(t.amount),
            "label": _str(t.label) or _str(getattr(t, "raw", None)),
            "raw": _str(getattr(t, "raw", None)),
            "type": _enum(getattr(t, "type", None), transaction_type),
        })
    return [t for t in txs if t["amount"] is not None]


def _shape(v: Any) -> Any:
    """Field names and types of a bank's answer, without any value: no amount, label, name or number."""
    if isinstance(v, dict):
        # A key may itself be an account or card number.
        return {re.sub(r"\d{4,}", "N", str(k)): _shape(x) for k, x in v.items()}
    if isinstance(v, list):
        kinds: list = []
        for x in v[:20]:
            s = _shape(x)
            if s not in kinds:
                kinds.append(s)
        return [len(v), *kinds]
    return type(v).__name__


def _log_cragr_coming(backend: Any, account: Any) -> None:
    """
    Crédit Agricole gives no card accounts. Its "coming operations" of a current account have a section for immediate
    debit cards; the Woob module skips any other one. Log how that answer is laid out, to read deferred cards from it.
    """
    list(backend.iter_coming(account))
    doc = getattr(backend.browser.page, "doc", None)
    log.info("CARTES cragr, layout of the coming operations: %s", json.dumps(_shape(doc), ensure_ascii=False))


def fetch(req: dict) -> dict:
    """Signs in and returns the accounts, with the history since `since` for the ids in `accounts`."""
    import requests
    from woob.capabilities.bank import AccountType, TransactionType
    from woob.exceptions import (
        ActionNeeded, AppValidation, AppValidationCancelled, AppValidationExpired, BrowserIncorrectPassword,
        BrowserPasswordExpired, BrowserQuestion, BrowserUnavailable, DecoupledValidation, NeedInteractive,
    )

    name = req["module"]
    if name not in MODULES:
        return {"status": "ERROR", "kind": "UNKNOWN_MODULE", "message": f"Module not offered: {name}"}
    params = {k: v for k, v in (req.get("params") or {}).items() if v is not None}
    if req.get("interactive"):
        params[INTERACTIVE] = "{}"
    for k, v in (req.get("answers") or {}).items():
        params[k] = v
    since = date.fromisoformat(req["since"]) if req.get("since") else None
    wanted = set(req.get("accounts") or [])

    storage = MemoryStorage(req.get("state"))
    storage.name = name
    backend = _woob().build_backend(name, params, storage=storage, name=name)
    if name in FIXES:
        FIXES[name](backend)
    # Errors about the sign-in or the bank's website as a whole: they stop the call, whatever the account.
    global_errors = (
        ActionNeeded, AppValidation, AppValidationCancelled, AppValidationExpired, BrowserIncorrectPassword, BrowserPasswordExpired,
        BrowserQuestion, BrowserUnavailable, DecoupledValidation, NeedInteractive,
        requests.exceptions.ConnectionError, requests.exceptions.Timeout,
    )
    result: dict
    try:
        accounts = []
        for a in backend.iter_accounts():
            acc = {
                "id": a.id,
                "label": _str(a.label) or a.id,
                "type": _enum(a.type, AccountType),
                "currency": _str(getattr(a, "currency", None)),
                "balance": _num(a.balance),
                "iban": _str(getattr(a, "iban", None)),
                "number": _str(getattr(a, "number", None)),
                # Who the account belongs to, to tell apart accounts with the same label (e.g. two "Compte chèque").
                "owner": _owner(a),
                "ownership": _str(getattr(a, "ownership", None)),
                "openingDate": _date(getattr(a, "opening_date", None)),
                "transactions": None,
                "error": None,
            }
            if a.id in wanted:
                try:
                    acc["transactions"] = _history(backend, a, since, TransactionType, card=acc["type"] == "CARD")
                    if name == "cragr" and acc["type"] == "CHECKING":
                        try:
                            _log_cragr_coming(backend, a)
                        except Exception as e:  # only a diagnostic: the sync goes on
                            log.warning("Layout of the coming operations not read: %s", type(e).__name__)
                except global_errors:
                    raise
                except Exception as e:  # the page of this account is not read well: the others still are
                    log.warning("Module %s, history of an account failed: %s", name, traceback.format_exc())
                    acc["error"] = f"{type(e).__name__}: {e}"[:300]
            accounts.append(acc)
        result = {"status": "OK", "accounts": accounts}
    except AppValidation as e:
        result = {"status": "NEED_INPUT", "kind": "APP", "message": str(e) or "Validate in the bank's app", "fields": ["resume"]}
    except DecoupledValidation as e:
        result = {"status": "NEED_INPUT", "kind": "APP", "message": str(e) or "Validate the access", "fields": ["resume"]}
    except BrowserQuestion as e:
        fields = [f.id for f in e.fields if getattr(f, "id", None)]
        msg = getattr(e, "message", None) or " ".join(filter(None, (getattr(f, "label", None) for f in e.fields))) or "Code"
        result = {"status": "NEED_INPUT", "kind": "CODE", "message": msg, "fields": fields}
    except NeedInteractive:
        result = {"status": "ERROR", "kind": "NEED_INTERACTIVE", "message": "The bank asks for a confirmation: synchronise from the app"}
    except (AppValidationCancelled, AppValidationExpired) as e:
        result = {"status": "ERROR", "kind": "APP_EXPIRED", "message": str(e) or "Validation cancelled or expired"}
    except BrowserPasswordExpired as e:
        result = {"status": "ERROR", "kind": "ACTION_NEEDED", "message": str(e) or "Password expired"}
    except BrowserIncorrectPassword as e:
        result = {"status": "ERROR", "kind": "BAD_LOGIN", "message": str(e) or "Wrong login or password"}
    except ActionNeeded as e:
        result = {"status": "ERROR", "kind": "ACTION_NEEDED", "message": str(e) or "Action needed on the bank's website"}
    except (BrowserUnavailable, requests.exceptions.ConnectionError, requests.exceptions.Timeout) as e:
        result = {"status": "ERROR", "kind": "UNAVAILABLE", "message": str(e) or "Bank website unavailable"}
    except Exception as e:  # a module broken by a website change, mostly
        log.warning("Module %s failed: %s", name, traceback.format_exc())
        result = {"status": "ERROR", "kind": "MODULE_ERROR", "message": f"{type(e).__name__}: {e}"[:500]}
    try:
        backend.dump_state()
    except Exception:
        pass
    finally:
        try:
            if backend._browser is not None and hasattr(backend.browser, "deinit"):
                backend.browser.deinit()
        except Exception:
            pass
    result["state"] = storage.get("backends", name, "browser_state")
    return result


class Handler(BaseHTTPRequestHandler):
    server_version = "woob-bridge"

    def _send(self, code: int, body: Any):
        data = json.dumps(body, default=str).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def _authorised(self) -> bool:
        if TOKEN and self.headers.get("Authorization") != f"Bearer {TOKEN}":
            self._send(401, {"error": "unauthorised"})
            return False
        return True

    def do_GET(self):
        if self.path == "/health":
            return self._send(200, {"status": "UP"})
        if not self._authorised():
            return
        if self.path == "/modules":
            out = []
            for name, label in MODULES.items():
                try:
                    out.append({"name": name, "label": label, "fields": module_fields(name)})
                except Exception as e:
                    out.append({"name": name, "label": label, "fields": [], "error": str(e)})
            return self._send(200, out)
        self._send(404, {"error": "not_found"})

    def do_POST(self):
        if not self._authorised():
            return
        if self.path != "/fetch":
            return self._send(404, {"error": "not_found"})
        try:
            req = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))) or b"{}")
            self._send(200, fetch(req))
        except Exception as e:
            log.error("Bad request: %s", e)
            self._send(400, {"error": str(e)[:500]})

    def log_message(self, fmt, *args):  # no URLs with data in the logs; only the path
        log.info("%s %s", self.command, self.path)


def main():
    logging.basicConfig(level=logging.INFO, stream=sys.stdout, format="%(asctime)s %(levelname)s %(name)s %(message)s")
    port = int(os.environ.get("PORT", "8090"))
    log.info("Woob bridge on port %d, modules in %s", port, MODULES_PATH)
    ThreadingHTTPServer(("0.0.0.0", port), Handler).serve_forever()


if __name__ == "__main__":
    main()
