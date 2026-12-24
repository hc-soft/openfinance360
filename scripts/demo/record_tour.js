// Records the ~10 minute tour of OpenFinance360 (fictitious data), chapter by chapter.
// French UI by default; DEMO_LANG=en for the English one, on data seeded with --lang en.
// Run against a stack seeded with seed_demo.py then seed_budget.py, frontend on localhost:5173:
//   NODE_PATH=frontend/node_modules node scripts/demo/record_tour.js OUT_DIR [chapter ...]
// Each chapter gives OUT_DIR/<n>.mp4 (page only) and OUT_DIR/<n>.json (caption times); build_tour.py assembles them.
// SPEED=0.1 shortens the pauses, to test the scenario. RECORD=0 records nothing.
const { chromium } = require('playwright');
const fs = require('fs'), path = require('path');
const { spawn } = require('child_process');

const BASE = process.env.BASE || 'http://localhost:5173';
const [OUT = 'tour', ...only] = process.argv.slice(2);
const SPEED = Number(process.env.SPEED || 1), RECORD = process.env.RECORD !== '0';
const EMAIL = process.env.DEMO_EMAIL || 'demo@example.com';
const EN = process.env.DEMO_LANG === 'en', LOCALE = EN ? 'en-GB' : 'fr-FR';
const W = 1600, H = 806; // build_tour.py adds the caption strip below: 1600 x 900
fs.mkdirSync(OUT, { recursive: true });
const STATE = path.join(OUT, 'state.json');

function cursor() { // visible mouse, kept above the dialogs (top layer)
  const setup = () => {
    if (document.getElementById('__cur')) return;
    const st = document.createElement('style');
    st.textContent = `#__cur{position:fixed;inset:auto;overflow:visible;padding:0;width:22px;height:22px;margin:-11px 0 0 -11px;border-radius:50%;box-sizing:border-box;
      background:rgba(29,95,216,.35);border:2px solid rgba(29,95,216,.9);pointer-events:none;left:-50px;top:-50px}
      #__cur.down{transform:scale(.7);background:rgba(29,95,216,.7)}`;
    document.head.appendChild(st);
    const k = document.createElement('div'); k.id = '__cur'; k.popover = 'manual'; document.body.appendChild(k); k.showPopover();
    const at = JSON.parse(sessionStorage.getItem('__cur') || 'null');
    const put = (x, y) => { k.style.left = x + 'px'; k.style.top = y + 'px' };
    if (at) put(...at);
    document.addEventListener('mousemove', (e) => { put(e.clientX, e.clientY); sessionStorage.setItem('__cur', JSON.stringify([e.clientX, e.clientY])) }, true);
    document.addEventListener('mousedown', () => k.classList.add('down'), true);
    document.addEventListener('mouseup', () => k.classList.remove('down'), true);
    new MutationObserver((ms) => { if (ms.some((m) => m.target.tagName === 'DIALOG' && m.target.open)) { k.hidePopover(); k.showPopover() } })
      .observe(document.body, { subtree: true, attributes: true, attributeFilter: ['open'] });
  };
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', setup); else setup();
}

/** Writes the page's frames, at the times they were painted, to a constant 30 fps video. */
async function recorder(ctx, p, file) {
  if (!RECORD) return { t0: Date.now(), stop: async () => {} };
  const ff = spawn('ffmpeg', ['-v', 'error', '-y', '-f', 'image2pipe', '-c:v', 'mjpeg', '-framerate', '30', '-i', '-', '-c:v', 'libx264', '-preset', 'veryfast', '-crf', '14', '-pix_fmt', 'yuv420p', file], { stdio: ['pipe', 'inherit', 'inherit'] });
  const cdp = await ctx.newCDPSession(p);
  let last = null, n = 0;
  cdp.on('Page.screencastFrame', (f) => { last = Buffer.from(f.data, 'base64'); cdp.send('Page.screencastFrameAck', { sessionId: f.sessionId }).catch(() => {}) });
  await cdp.send('Page.startScreencast', { format: 'jpeg', quality: 92, maxWidth: W, maxHeight: H });
  while (!last) { await p.mouse.move(W / 2, H / 2 + (n++ % 2)); await p.waitForTimeout(50) }
  n = 0;
  const t0 = Date.now();
  const tick = () => { const due = Math.floor((Date.now() - t0) * 30 / 1000); while (n <= due) { ff.stdin.write(last); n++ } };
  const timer = setInterval(tick, 15);
  return { t0, stop: async () => { tick(); clearInterval(timer); ff.stdin.end(); await new Promise((r) => ff.on('close', r)) } };
}

async function chapter(browser, id, run) {
  const ctx = await browser.newContext({
    viewport: { width: W, height: H }, locale: LOCALE, timezoneId: 'Europe/Paris', permissions: ['clipboard-read', 'clipboard-write'],
    ...(fs.existsSync(STATE) && id !== '1' ? { storageState: STATE } : {}),
  });
  await ctx.addInitScript(cursor);
  const p = await ctx.newPage();
  const log = [];
  p.on('pageerror', (e) => log.push(`page error: ${e.message}`));
  p.on('console', (m) => { if (['error', 'warning'].includes(m.type()) && !/401/.test(m.text())) log.push(`${m.type()}: ${m.text().slice(0, 300)}`) });
  p.on('response', (r) => { if (r.status() >= 400 && !r.url().endsWith('/auth/token')) log.push(`${r.status()} ${r.request().method()} ${r.url()}`) });
  const wait = (ms) => p.waitForTimeout(ms * SPEED);
  const captions = [];
  let rec = { t0: Date.now() };
  const u = {
    p, wait,
    cap: (title, sub) => { captions.push({ t: (Date.now() - rec.t0) / 1000, title, sub }) },
    async moveTo(loc) {
      await loc.waitFor({ timeout: 8000 });
      const box = async () => { const b = await loc.boundingBox(); if (!b) throw new Error('not visible: ' + loc); return b };
      let b = await box();
      if (b.y < 70 || b.y + Math.min(b.height, 300) > H - 40) { await loc.evaluate((el) => el.scrollIntoView({ block: 'center', behavior: 'smooth' })); await p.waitForTimeout(650); b = await box() }
      await p.mouse.move(b.x + b.width / 2, b.y + Math.min(b.height / 2, 200), { steps: SPEED < 0.5 ? 3 : 22 });
      await wait(200);
    },
    async click(loc, pause = 700) { await u.moveTo(loc); await loc.click({ timeout: 8000, delay: 60 * SPEED }); await wait(pause) },
    async type(loc, text, pause = 300) { await u.click(loc, 150); await loc.press('Control+a'); await loc.pressSequentially(text, { delay: 65 * SPEED }); await wait(pause) },
    async keys(text, pause = 300) { await p.keyboard.type(text, { delay: 85 * SPEED }); await wait(pause) },
    async press(key, pause = 400) { await p.keyboard.press(key); await wait(pause) },
    async select(loc, label, pause = 600) { await u.moveTo(loc); await loc.selectOption({ label }); await wait(pause) },
    nav: (name) => p.getByRole('navigation').getByRole('link', { name, exact: true }),
    btn: (name, root = p) => root.getByRole('button', { name, exact: true }),
    async scroll(dy, ms = 900) { const n = SPEED < 0.5 ? 4 : 24; for (let i = 0; i < n; i++) { await p.mouse.wheel(0, dy / n); await wait(ms / n) } await wait(300) },
    async sweep(loc, ms = 3000, from = 0.15, to = 0.95) { // reads a chart from left to right
      const b = await (await u.moveTo(loc), loc.boundingBox()), n = SPEED < 0.5 ? 5 : 45;
      for (let i = 0; i <= n; i++) { await p.mouse.move(b.x + b.width * (from + (to - from) * i / n), b.y + b.height * 0.45); await wait(ms / n) }
    },
    async drag(loc, from, to) { // selects dates on a chart
      await u.moveTo(loc);
      const b = await loc.boundingBox(), y = b.y + b.height * 0.5;
      await p.mouse.move(b.x + b.width * from, y, { steps: 12 }); await p.mouse.down();
      for (let i = 1; i <= 25; i++) { await p.mouse.move(b.x + b.width * (from + (to - from) * i / 25), y); await wait(30) }
      await wait(300); await p.mouse.up(); await wait(1200);
    },
    card: (title) => p.locator('section.card').filter({ has: p.getByRole('heading', { name: title, exact: true }) }),
    dialog: () => p.getByRole('dialog').last(),
    today: new Date(),
  };
  // Load the app before recording, so that a chapter does not start on a blank page.
  await p.goto(BASE + (id === '1' ? '/login' : '/'));
  if (id !== '1' && !fs.existsSync(STATE)) { await p.getByLabel('E-mail').fill(EMAIL); await p.getByRole('button', { name: EN ? 'Sign in' : 'Se connecter' }).click() }
  await p.getByRole(id === '1' ? 'button' : 'navigation').first().waitFor();
  await p.waitForTimeout(1500);
  rec = await recorder(ctx, p, path.join(OUT, `${id}.mp4`));
  let ok = true;
  try { await run(u) } catch (e) { ok = false; console.error(`chapter ${id}:`, e.message.split('\n').slice(0, 6).join('\n'), (e.stack.match(/record_tour\.js:\d+/g) || []).join(' ')); await p.screenshot({ path: path.join(OUT, `error-${id}.png`) }) }
  const duration = (Date.now() - rec.t0) / 1000;
  if (rec.stop) await rec.stop();
  if (RECORD) fs.writeFileSync(path.join(OUT, `${id}.json`), JSON.stringify({ duration, captions }, null, 1));
  await ctx.storageState({ path: STATE });
  console.log(`chapter ${id}: ${duration.toFixed(1)} s${ok ? '' : ' FAILED'}`); [...new Set(log)].forEach((l) => console.log('   ', l));
  await ctx.close();
  return ok;
}

const chapters = require(EN ? './tour_chapters_en.js' : './tour_chapters.js');
(async () => {
  const browser = await chromium.launch({ args: [`--lang=${LOCALE}`], env: { ...process.env, LANG: `${LOCALE.replace('-', '_')}.UTF-8`, LANGUAGE: LOCALE.slice(0, 2), DEMO_EMAIL: EMAIL } });
  for (const id of only.length ? only : Object.keys(chapters)) if (!(await chapter(browser, id, chapters[id]))) { process.exitCode = 1; break }
  await browser.close();
})();
