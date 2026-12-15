# Privacy policy

OpenFinance360 is open-source software (see [LICENSE](LICENSE)) that each user installs and runs on their own computer or server. This page describes how an OpenFinance360 instance handles personal data. It also serves as the privacy policy referred to when an instance registers with a bank data provider such as Enable Banking.

## Who is responsible

The person or household that installs and runs an instance is responsible for the data stored in it. The authors of OpenFinance360 do not operate any shared service and receive no data from instances.

## What data is stored, and where

An instance stores, in its own database on the machine where it runs:

- the users' e-mail addresses and names, as given by the sign-in provider (Google, Microsoft, etc.);
- accounts, assets, positions, operations, prices and settings entered or imported by the users;
- when bank synchronisation is used: the list of bank accounts the user chose to share, their balances and booked transactions, and the encrypted session or login needed to fetch them.

Nothing is sent to the authors of OpenFinance360. There is no analytics, tracking or advertising.

## Third parties an instance talks to

Only those the person running the instance enables:

- **Sign-in providers** (Google, Microsoft, Facebook, LinkedIn or an OpenID Connect server), to sign users in.
- **Enable Banking** (licensed account-information service provider), to read the bank accounts a user explicitly consents to share, under PSD2. The bank password is entered on the bank's own site and never reaches the instance. The consent can be withdrawn at any time from the instance (Bank connections › Remove) or from the bank.
- **Yahoo Finance**, to fetch market prices (no personal data is sent).
- **The SMTP server** configured by the administrator, to send summary e-mails.

## Security

Secrets (bank sessions and logins, SMTP passwords) are encrypted in the database with a key kept outside it. Access to the application requires signing in, and each account can be restricted per user.

## Your rights

Data stays under the control of the person running the instance: users can view, export (CSV, JSON) and delete their data from the application, or ask that person to do it.

## Contact

Questions about the software: [GitHub issues](https://github.com/hc-soft/openfinance360/issues). Questions about the data held in a given instance: the person who runs it.
