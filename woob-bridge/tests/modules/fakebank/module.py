"""A bank for the bridge's tests: asks for an SMS code once, then remembers it in the browser state."""

from datetime import date
from decimal import Decimal

from woob.browser.browsers import LoginBrowser, StatesMixin
from woob.capabilities.bank import Account, AccountType, CapBank, Transaction
from woob.capabilities.bank.base import AccountParty, PartyIdentity, PartyRole
from woob.exceptions import BrowserIncorrectPassword, BrowserQuestion, NeedInteractiveFor2FA
from woob.tools.backend import BackendConfig, Module
from woob.tools.value import Value, ValueBackendPassword, ValueTransient


class FakeBrowser(LoginBrowser, StatesMixin):
    BASEURL = "https://bank.invalid"
    __states__ = ("trusted",)

    def __init__(self, config, *args, **kwargs):
        self.config = config
        self.trusted = False
        super().__init__(config["login"].get(), config["password"].get(), *args, **kwargs)

    def do_login(self):
        if self.password != "123456":
            raise BrowserIncorrectPassword("Bad password")
        if self.trusted:
            return
        if self.config["request_information"].get() is None:
            raise NeedInteractiveFor2FA()
        if self.config["code"].get() != "4242":
            raise BrowserQuestion(Value("code", label="Code reçu par SMS"))
        self.trusted = True

    def accounts(self):
        self.do_login()
        a = Account()
        a.id, a.label, a.type, a.currency, a.balance = "LA1", "Livret A", AccountType.LIVRET_A, "EUR", Decimal("1162.34")
        a.number, a.iban, a.opening_date = "12345678901", "FR7630004000031234567890143", date(2015, 3, 2)
        a.party = AccountParty()
        a.party.party_identities = []
        for name, role in (("M. JEAN DUPONT", PartyRole.CO_HOLDER), ("MME MARIE DUPONT", PartyRole.HOLDER)):
            p = PartyIdentity()
            p.full_name, p.role = name, role
            a.party.party_identities.append(p)
        broken = Account()
        broken.id, broken.label, broken.type, broken.currency, broken.balance = "PEA1", "PEA", AccountType.PEA, "EUR", Decimal("2100")
        return [broken, a]

    def history(self, account):
        if account.id == "PEA1":
            raise AttributeError("page not read")
        for d, amount, label in ((date(2026, 12, 10), "150", "VIR SEPA"), (date(2026, 11, 2), "1000", "VIR"), (date(2026, 1, 1), "5", "OLD")):
            t = Transaction()
            t.id, t.date, t.rdate, t.vdate, t.amount, t.label, t.raw = None, d, d, d, Decimal(amount), label, label
            yield t


class FakeBankModule(Module, CapBank):
    NAME = "fakebank"
    MAINTAINER = "tests"
    EMAIL = "tests@example.invalid"
    VERSION = "3.7"
    DESCRIPTION = "Fake bank"
    LICENSE = "LGPLv3+"
    CONFIG = BackendConfig(
        ValueBackendPassword("login", label="Identifiant", masked=False),
        ValueBackendPassword("password", label="Mot de passe"),
        ValueTransient("code"),
        ValueTransient("request_information"),
    )
    BROWSER = FakeBrowser

    def create_default_browser(self):
        return self.create_browser(self.config)

    def iter_accounts(self):
        return self.browser.accounts()

    def iter_history(self, account):
        return self.browser.history(account)
