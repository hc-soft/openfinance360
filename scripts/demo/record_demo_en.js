// Records the OpenFinance360 demo video (English UI, fictitious data), about 5 minutes. English twin of record_demo.js.
// Run against a freshly seeded stack (seed_demo.py --lang en), dev login enabled, frontend on localhost:5173:
//   node scripts/demo/record_demo_en.js [output-dir]   (Playwright must be resolvable, e.g. from frontend/)
const { chromium } = require('playwright');
const BASE = 'http://localhost:5173';
const OUT = process.argv[2] || 'demo-video';

(async () => {
  const browser = await chromium.launch({ args: ['--lang=en-GB'], env: { ...process.env, LANG: 'en_GB.UTF-8', LANGUAGE: 'en' } });
  const ctx = await browser.newContext({
    viewport: { width: 1440, height: 900 }, locale: 'en-GB', timezoneId: 'Europe/Paris',
    recordVideo: { dir: OUT, size: { width: 1440, height: 900 } },
  });
  // Caption bar + visible cursor, re-created on every document.
  await ctx.addInitScript(() => {
    const setup = () => {
      if (document.getElementById('__cap')) return;
      const st = document.createElement('style');
      st.textContent = `#__cap{position:fixed;left:50%;bottom:28px;transform:translateX(-50%);z-index:99999;max-width:1100px;
        background:rgba(11,37,69,.92);color:#fff;font:500 22px/1.35 Inter,system-ui,sans-serif;padding:14px 26px;border-radius:14px;
        box-shadow:0 8px 30px rgba(0,0,0,.25);transition:opacity .35s;opacity:0;pointer-events:none;text-align:center}
        #__cap small{display:block;font-size:16px;font-weight:400;opacity:.8;margin-top:4px}
        #__cur{position:fixed;z-index:100000;width:22px;height:22px;margin:-11px 0 0 -11px;border-radius:50%;
        background:rgba(29,95,216,.35);border:2px solid rgba(29,95,216,.9);pointer-events:none;transition:transform .12s;left:-50px;top:-50px}
        #__cur.down{transform:scale(.7);background:rgba(29,95,216,.6)}`;
      document.head.appendChild(st);
      const c = document.createElement('div'); c.id = '__cap'; document.body.appendChild(c);
      const k = document.createElement('div'); k.id = '__cur'; document.body.appendChild(k);
      document.addEventListener('mousemove', (e) => { k.style.left = e.clientX + 'px'; k.style.top = e.clientY + 'px' }, true);
      document.addEventListener('mousedown', () => k.classList.add('down'), true);
      document.addEventListener('mouseup', () => k.classList.remove('down'), true);
    };
    if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', setup); else setup();
  });
  const p = await ctx.newPage();
  const wait = (ms) => p.waitForTimeout(ms);
  let mouse = { x: 720, y: 450 };
  const cap = async (title, sub) => {
    await p.evaluate(([t, s]) => {
      const c = document.getElementById('__cap'); if (!c) return;
      if (!t) { c.style.opacity = 0; return }
      c.innerHTML = t + (s ? `<small>${s}</small>` : ''); c.style.opacity = 1;
    }, [title, sub]);
  };
  const moveTo = async (loc) => {
    await loc.scrollIntoViewIfNeeded();
    let b = await loc.boundingBox();
    if (b.y + b.height > 700) { await loc.evaluate((el) => el.scrollIntoView({ block: 'center', behavior: 'smooth' })); await wait(700); b = await loc.boundingBox() }
    const x = b.x + b.width / 2, y = b.y + b.height / 2;
    await p.mouse.move(x, y, { steps: 20 }); mouse = { x, y };
    await wait(250);
  };
  const click = async (loc, pause = 700) => { await moveTo(loc); await loc.click(); await wait(pause) };
  const type = async (loc, text) => { await click(loc, 200); await loc.pressSequentially(text, { delay: 70 }); await wait(300) };
  const select = async (loc, label) => { await moveTo(loc); await loc.selectOption({ label }); await wait(600) };
  const nav = (name) => p.getByRole('navigation').getByRole('link', { name, exact: true });
  const scroll = async (dy, steps = 12) => { for (let i = 0; i < steps; i++) { await p.mouse.wheel(0, dy / steps); await wait(60) } await wait(500) };
  const sweep = async (x1, x2, y, ms = 3000) => {
    await p.mouse.move(x1, y, { steps: 15 });
    const n = 40; for (let i = 0; i <= n; i++) { await p.mouse.move(x1 + (x2 - x1) * i / n, y); await wait(ms / n) }
  };
  const t0 = Date.now(); const mark = (s) => console.log(((Date.now() - t0) / 1000).toFixed(0).padStart(4), s);

  try {
  // 1. Login ------------------------------------------------------------------------------
  mark('login');
  await p.goto(BASE + '/login'); await wait(1200);
  await cap('OpenFinance360', 'Self-hosted personal finance tracker · demo with fictitious data');
  await wait(3500);
  await type(p.getByLabel('E-mail'), process.env.DEMO_EMAIL || 'demo@example.com');
  await click(p.getByRole('button', { name: 'Sign in' }), 2500);

  // 2. Dashboard --------------------------------------------------------------------------
  mark('dashboard');
  await cap('Dashboard', 'Total value, net deposits, gains and time-weighted return (TWR)');
  await moveTo(p.getByText('Total value').first()); await wait(2500);
  await moveTo(p.getByText('Total gain').first()); await wait(2500);
  await cap('Value over time', 'Value (solid line) and net deposits (dashed), point by point');
  await sweep(380, 1360, 520, 5000);
  await cap('Pick a period', '1 day, 1 month, year to date, 1 year, since inception…');
  for (const per of ['1Y', 'All']) await click(p.getByRole('button', { name: per, exact: true }), 2200);
  await sweep(380, 1360, 520, 3500);
  await cap('Gains by period', 'The gain over a period is the sum of the stored daily gains');
  await scroll(560); await wait(3500);
  await cap('Allocation by asset class and by position', 'Thick bar: value · thin bar: net deposits');
  await scroll(480); await wait(4500);
  await cap('Gain by asset class and allocation by account');
  await scroll(620); await wait(4500);
  await scroll(-2400, 10);

  // 3. Accounts ---------------------------------------------------------------------------
  mark('accounts');
  await click(nav('Accounts'), 1500);
  await cap('Accounts', '2 life insurance contracts, 1 PEA (French equity savings plan) and 1 Livret A, grouped by type');
  await wait(4000);
  await click(p.locator('tr', { hasText: 'Banque Horizon' }).filter({ hasText: 'PEA' }).filter({ hasNotText: 'Livret' }), 2000);
  await cap('The PEA', 'Funded in 3 deposits · 1 ETF and 3 stocks, with their buys and a dividend');
  await sweep(380, 1360, 420, 4000);
  await moveTo(p.getByRole('table').first()); await wait(3000);
  await click(p.getByRole('tab', { name: 'Operations' }), 3500);
  await click(p.getByRole('tab', { name: 'Positions' }), 1000);

  // 4. New asset in the PEA ---------------------------------------------------------------
  mark('new asset');
  await cap('Add an asset to the PEA', 'New position with a new asset: Danone');
  await click(p.getByRole('button', { name: /Add a position/ }));
  const d = p.getByRole('dialog');
  await click(d.getByRole('button', { name: 'New asset' }));
  await type(d.getByLabel('Name', { exact: true }), 'Danone');
  await type(d.getByLabel('Short label'), 'BN');
  await select(d.getByLabel('Asset class'), 'Stock');
  await select(d.getByLabel('Valuation'), 'Quantity × price');
  await select(d.getByLabel('Family'), 'French equity');
  await type(d.getByLabel('Tags'), 'CAC40');
  await wait(800);
  await click(d.getByRole('button', { name: 'Save' }), 2000);

  mark('buy');
  await cap('Buying 60 Danone shares', 'The amount is computed · the "PEA cash" position is debited automatically');
  await click(p.getByRole('button', { name: 'New operation' }));
  await select(d.getByLabel('Type'), 'Buy');
  await select(d.getByRole('combobox').nth(1), 'PEA › BN');
  await type(d.getByLabel('Quantity'), '60');
  await type(d.getByLabel('Unit price'), '74.50');
  await select(d.getByLabel(/Linked position/), 'PEA › CASH_PEA');
  await type(d.getByLabel('Comment'), 'Danone buy');
  await wait(1000);
  await click(d.getByRole('button', { name: 'Save' }), 3500);
  // 5. Add a price (value) ----------------------------------------------------------------
  mark('price');
  await click(nav('Assets and prices'), 1500);
  await cap('Assets and prices', 'Each asset is defined once and reused by every account');
  await wait(3500);
  await click(p.getByRole('main').getByText('ETF MSCI World').first(), 2000);
  await cap('Price history', 'Manual entry or daily update through a connector (Yahoo Finance)');
  await sweep(380, 1360, 330, 4500);
  await click(nav('Assets and prices'), 1200);
  await click(p.getByRole('main').getByText('Danone').first(), 1500);
  await cap('Add a value', 'New Danone price for today: €76.20');
  await click(p.getByRole('button', { name: 'Add a price' }));
  await type(d.getByLabel('Price'), '76.20');
  await type(d.getByLabel('Comment'), 'Closing price');
  await click(d.getByRole('button', { name: 'Save' }), 3000);
  await wait(2500);

    await click(nav('Accounts'), 1000);
  await click(p.locator('tr', { hasText: 'Banque Horizon' }).filter({ hasText: 'PEA' }).filter({ hasNotText: 'Livret' }), 2500);
  await cap('Danone now shows in the PEA', 'Valued at the new price (60 × €76.20) · cash reduced by the buy');
  await moveTo(p.getByRole('table').first().getByText('Danone')); await wait(3500);


  // 6. DCA -------------------------------------------------------------------------------
  mark('dca');
  await click(nav('Operations'), 2000);
  await cap('€500 monthly DCA for the last 12 months', '50% ETF World · 20% ETF Emerging markets · 30% euro fund, on both life insurance contracts');
  await wait(4000);
  await click(p.getByRole('button', { name: 'Recurring operations' }), 1500);
  await cap('The DCA plan = monthly recurring operations', 'One line per asset: amount, frequency, next date');
  await wait(6000);
  await p.keyboard.press('Escape'); await wait(1000);
  await cap('December occurrence to confirm', 'One click records the deposit and moves on to next month');
  const due = p.locator('.alloc-row', { hasText: 'FDS_EURO' });
  await moveTo(due.first()); await wait(2000);
  await click(due.first().getByRole('button', { name: 'Confirm' }), 2500);
  await click(p.locator('.alloc-row', { hasText: 'FDS_EURO' }).first().getByRole('button', { name: 'Confirm' }), 2500);
  await cap('DCA deposits month by month', 'Filter by account, position, type or dates · CSV / JSON export');
  await select(p.getByLabel('Accounts'), 'Horizon life insurance');
  await wait(1500);
  await scroll(900, 15); await wait(2500); await scroll(900, 15); await wait(2000);
  await scroll(-1800, 8);
  await click(nav('Accounts'), 1500);
  await click(p.locator('tr', { hasText: 'Horizon life insurance' }), 2000);
  await cap('Horizon life insurance', 'The monthly DCA steps on the net deposits line');
  await click(p.getByRole('button', { name: '1Y', exact: true }).first(), 1500).catch(() => {});
  await sweep(380, 1360, 420, 4500);
  await moveTo(p.getByText('Euro fund').first()); await wait(3000);

  // 7. Livret A ---------------------------------------------------------------------------
  mark('livret');
  await click(nav('Accounts'), 1200);
  await click(p.locator('tr', { hasText: 'Livret A' }).filter({ hasText: '8' }).last(), 2000);
  await cap('Livret A: €5,000 then €3,000', 'Interest estimated by fortnight, gross and net, until it is paid');
  await wait(4500);
  await click(p.getByRole('main').getByRole('link', { name: 'Livret A' }).last(), 2000);
  await cap('Rate history of the savings account', 'Interest follows every rate change');
  await scroll(500); await wait(4500); await scroll(-500, 6);

  // 8. Detailed + custom dashboards -------------------------------------------------------
  mark('detailed');
  await click(nav('Detailed view'), 2000);
  await cap('Detailed view', 'Value by asset family and gains of every asset over all periods');
  await sweep(380, 1360, 300, 4000);
  await scroll(500); await wait(4000); await scroll(-500, 6);

  mark('custom');
  await click(nav('Dashboard'), 1500);
  await cap('My dashboards', 'Build your own dashboards from widgets');
  await click(p.getByRole('button', { name: 'Manage · My dashboards' }));
  await click(p.getByRole('button', { name: /New dashboard/ }));
  await type(d.getByLabel('Name'), 'Monthly review');
  for (const w of ['Key figures', 'Allocation by account', 'Positions · gain']) {
    await select(d.getByLabel('Add a widget'), w); await wait(1500);
  }
  await click(d.getByRole('button', { name: 'Save' }), 1500);
  await scroll(500); await wait(3000); await scroll(-500, 6);

  // 9. Lists ------------------------------------------------------------------------------
  mark('lists');
  await click(nav('Lists'), 1500);
  await cap('Lists', 'Account types, asset classes, operation types, families… translated into 4 languages');
  await wait(3000);
  for (const tab of ['Asset classes', 'Operation types', 'Families']) await click(p.getByRole('tab', { name: tab }), 2500);

  // 10. Back to the dashboard -------------------------------------------------------------
  mark('end');
  await click(nav('Dashboard'), 2500);
  await cap('Everything is up to date', 'Danone, the new price and the December DCA deposit are already included');
  await moveTo(p.getByText('Total value').first()); await wait(3500);
  await scroll(560); await wait(3000); await scroll(-560, 6);
  await cap('OpenFinance360', 'Kotlin / Spring Boot · React · PostgreSQL · Docker');
  await wait(4000);
  mark('done');
  } catch (e) { console.error(e.message.split('\n').slice(0, 3).join('\n')); await p.screenshot({ path: '/tmp/err.png' }); process.exitCode = 1 }
  await ctx.close(); await browser.close();
})().catch((e) => { console.error(e); process.exit(1) });
