# Demo data and video

Fictitious data and a scripted walkthrough, used to record a ~5 minute demo of OpenFinance360.
The resulting videos are on YouTube: [English](https://youtu.be/Xm6M1ugZ3SA), [French](https://youtu.be/jDemi0ABl4g) (files in [docs/demo/](../../docs/demo/)).

## 1. Start an empty stack

Backend with `DEV_LOGIN_ENABLED=true`, `COOKIE_SECURE=false`, `PRICE_JOB_ENABLED=false` (prices are fictitious,
the Yahoo job must not overwrite them) and the demo e-mail in `SERVER_ADMIN_EMAILS`. Start from an empty database:
the seed refuses a workspace that already has accounts.

## 2. Seed the data (REST API only)

```bash
pip install requests
python3 scripts/demo/seed_demo.py --url http://localhost:8080 --email demo@example.com            # French data
python3 scripts/demo/seed_demo.py --url http://localhost:8080 --email demo@example.com --lang en  # English data
```

About 200,000 EUR in total:

| Account | Content |
| --- | --- |
| PEA | 3 deposits (55,000 / 40,000 / 25,000), ETF MSCI World + Air Liquide, Schneider Electric, TotalEnergies (2 or 3 buys each), one dividend |
| Assurance vie Horizon | 30,000 initial, DCA 300 EUR / month |
| Assurance vie Sérénité | 15,000 initial, DCA 200 EUR / month |
| Livret A | 5,000 then 3,000, rate history, 2025 interest |

The DCA (500 EUR / month in total, 12 months) is split 50 % ETF MSCI World, 20 % ETF MSCI Emerging Markets,
30 % euro fund. Monthly recurring templates are created too, so the current month's occurrence shows as due.
Prices are a deterministic random walk (daily, since January 2025). Names of institutions are made up.

## 3. Record the video

```bash
cd frontend && npm ci
DEMO_EMAIL=demo@example.com node ../scripts/demo/record_demo.js ../demo-video      # French UI
DEMO_EMAIL=demo@example.com node ../scripts/demo/record_demo_en.js ../demo-video   # English UI (seed with --lang en)
ffmpeg -i ../demo-video/*.webm -c:v libx264 -crf 22 -pix_fmt yuv420p -movflags +faststart openfinance360-demo.mp4
```

The script logs in, tours the dashboards, adds a new asset (Danone) to the PEA with a buy, adds a price,
confirms the euro-fund DCA occurrences, and shows the detailed view, a custom dashboard and the lists,
with captions (French or English) and a visible cursor.

## 4. Record the 10-minute tour

A longer tour in 7 chapters, in French or in English: dashboards, PEA and DCA, current account and budget, real estate and loans,
projections, detailed view and settings. It starts from the seed above, plus a made-up current account:

```bash
python3 scripts/demo/seed_budget.py                       # current account, categories, payees, split, bank details
SPEED=1.3 node scripts/demo/record_tour.js /tmp/tour      # one MP4 per chapter, in real time
python3 scripts/demo/build_tour.py /tmp/tour tour.mp4     # captions under the page, chapter marks
```

The English version needs its own database, seeded with `--lang en`:

```bash
python3 scripts/demo/seed_demo.py --lang en && python3 scripts/demo/seed_budget.py --lang en
DEMO_LANG=en SPEED=1.3 node scripts/demo/record_tour.js /tmp/tour-en
python3 scripts/demo/build_tour.py /tmp/tour-en tour-en.mp4 en
```

The scenario is in `tour_chapters.js`, and its English twin in `tour_chapters_en.js`: change both. The tour changes the data (purchase, DCA, import, loan), so dump the database
before a take and restore it before the next one. `SPEED=0.1 RECORD=0` checks the scenario in about two minutes.
