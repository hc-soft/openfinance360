# OpenFinance360 design (v1, approved)

The approved v1 visual design lives on the Claude design canvas:
https://claude.ai/artifact/KX5Pmzz27WYYGrAoXoACUC

`mockup/` holds the source of each screen as exported from that canvas (Design Component `.dc.html` files, readable HTML with inline styles). They are the visual reference for the React implementation, not production code.

| File | Screen |
| --- | --- |
| `mockup/Main.dc.html` | Global dashboard: period selector, key figures, value vs net deposits chart, gains by period, allocation by class, positions value and gain |
| `mockup/Compte.dc.html` | Account detail: key figures, positions table, latest operations, new operation form (amount + In/Out toggle, operation and value dates) |
| `mockup/Logo.dc.html` | The four logo concepts explored; concept B was chosen |
| `mockup/Mark.dc.html` | Logo symbol component (concept B = `kind="b"`) |

Design rules (see also `INITIAL-PROMPT.md` §6.1 and `docs/brand/`):
- Off-white ground `#F6F6F3`, white surfaces, thin `#E4E4DF` dividers, 12 px radii, no heavy shadows or gradients.
- One accent (cobalt `#1D5FD8`); green `#13724A` / orange-red `#B4410F` only for gains and losses, always with ▲ / ▼ and a sign.
- Inter for the UI with tabular figures; Space Grotesk only for the wordmark.
- Amounts in the mock-up are fictitious.
