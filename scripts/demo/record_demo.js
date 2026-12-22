// Records the OpenFinance360 demo video (French UI, fictitious data), about 5 minutes.
// Run against a freshly seeded stack (seed_demo.py), dev login enabled, frontend on localhost:5173:
//   node scripts/demo/record_demo.js [output-dir]   (Playwright must be resolvable, e.g. from frontend/)
const { chromium } = require('playwright');
const BASE = 'http://localhost:5173';
const OUT = process.argv[2] || 'demo-video';

(async () => {
  const browser = await chromium.launch({ args: ['--lang=fr-FR'], env: { ...process.env, LANG: 'fr_FR.UTF-8', LANGUAGE: 'fr' } });
  const ctx = await browser.newContext({
    viewport: { width: 1440, height: 900 }, locale: 'fr-FR', timezoneId: 'Europe/Paris',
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
  await cap('OpenFinance360', 'Suivi de patrimoine auto-hébergé · démo avec des données fictives');
  await wait(3500);
  await type(p.getByLabel('E-mail'), process.env.DEMO_EMAIL || 'demo@example.com');
  await click(p.getByRole('button', { name: 'Se connecter' }), 2500);

  // 2. Dashboard --------------------------------------------------------------------------
  mark('dashboard');
  await cap('Tableau de bord', 'Valeur totale, versements nets, gains et performance pondérée (TWR)');
  await moveTo(p.getByText('Valeur totale').first()); await wait(2500);
  await moveTo(p.getByText('Gain total').first()); await wait(2500);
  await cap('Évolution de la valeur', 'Valeur (trait plein) et versements nets (pointillés), point par point');
  await sweep(380, 1360, 520, 5000);
  await cap('Choix de la période', '1 jour, 1 mois, depuis le 1er janvier, 1 an, depuis l\'origine…');
  for (const per of ['1A', 'Tout']) await click(p.getByRole('button', { name: per, exact: true }), 2200);
  await sweep(380, 1360, 520, 3500);
  await cap('Gains par période', 'Le gain d\'une période est la somme des gains quotidiens enregistrés');
  await scroll(560); await wait(3500);
  await cap('Répartition par classe et par ligne', 'Barre épaisse : valeur · barre fine : versements nets');
  await scroll(480); await wait(4500);
  await cap('Gain par classe d\'actifs et répartition par compte');
  await scroll(620); await wait(4500);
  await scroll(-2400, 10);

  // 3. Accounts ---------------------------------------------------------------------------
  mark('accounts');
  await click(nav('Comptes'), 1500);
  await cap('Comptes', '2 assurances vie, 1 PEA et 1 Livret A, regroupés par type');
  await wait(4000);
  await click(p.locator('tr', { hasText: 'Banque Horizon' }).filter({ hasText: 'PEA' }).filter({ hasNotText: 'Livret' }), 2000);
  await cap('Le PEA', 'Alimenté en 3 versements · 1 ETF et 3 actions, avec leurs achats et un dividende');
  await sweep(380, 1360, 420, 4000);
  await moveTo(p.getByRole('table').first()); await wait(3000);
  await click(p.getByRole('tab', { name: 'Opérations' }), 3500);
  await click(p.getByRole('tab', { name: 'Lignes' }), 1000);

  // 4. New asset in the PEA ---------------------------------------------------------------
  mark('new asset');
  await cap('Ajouter un actif au PEA', 'Nouvelle ligne avec un nouveau support : Danone');
  await click(p.getByRole('button', { name: /Ajouter une ligne/ }));
  const d = p.getByRole('dialog');
  await click(d.getByRole('button', { name: 'Nouveau support' }));
  await type(d.getByLabel('Nom', { exact: true }), 'Danone');
  await type(d.getByLabel('Libellé court'), 'BN');
  await select(d.getByLabel('Classe d\'actifs'), 'Action');
  await select(d.getByLabel('Valorisation'), 'Quantité × cours');
  await select(d.getByLabel('Famille'), 'Actions françaises');
  await type(d.getByLabel('Étiquettes'), 'CAC40');
  await wait(800);
  await click(d.getByRole('button', { name: 'Enregistrer' }), 2000);

  mark('buy');
  await cap('Achat de 60 actions Danone', 'Le montant est calculé · la ligne « Espèces PEA » est débitée automatiquement');
  await click(p.getByRole('button', { name: 'Nouvelle opération' }));
  await select(d.getByLabel('Type'), 'Achat');
  await select(d.getByRole('combobox').nth(1), 'PEA › BN');
  await type(d.getByLabel('Quantité'), '60');
  await type(d.getByLabel('Prix unitaire'), '74.50');
  await select(d.getByLabel(/Ligne liée/), 'PEA › CASH_PEA');
  await type(d.getByLabel('Commentaire'), 'Achat Danone');
  await wait(1000);
  await click(d.getByRole('button', { name: 'Enregistrer' }), 3500);
  // 5. Add a price (value) ----------------------------------------------------------------
  mark('price');
  await click(nav('Supports et cours'), 1500);
  await cap('Supports et cours', 'Chaque support est défini une fois et réutilisé dans tous les comptes');
  await wait(3500);
  await click(p.getByRole('main').getByText('ETF MSCI World').first(), 2000);
  await cap('Historique des cours', 'Saisie manuelle ou mise à jour quotidienne via un connecteur (Yahoo Finance)');
  await sweep(380, 1360, 330, 4500);
  await click(nav('Supports et cours'), 1200);
  await click(p.getByRole('main').getByText('Danone').first(), 1500);
  await cap('Ajouter une valeur', 'Nouveau cours de Danone pour aujourd\'hui : 76,20 €');
  await click(p.getByRole('button', { name: 'Ajouter un cours' }));
  await type(d.getByLabel('Cours'), '76.20');
  await type(d.getByLabel('Commentaire'), 'Clôture du jour');
  await click(d.getByRole('button', { name: 'Enregistrer' }), 3000);
  await wait(2500);

    await click(nav('Comptes'), 1000);
  await click(p.locator('tr', { hasText: 'Banque Horizon' }).filter({ hasText: 'PEA' }).filter({ hasNotText: 'Livret' }), 2500);
  await cap('La ligne Danone apparaît dans le PEA', 'Valorisée au nouveau cours (60 × 76,20 €) · espèces diminuées de l\'achat');
  await moveTo(p.getByRole('table').first().getByText('Danone')); await wait(3500);


  // 6. DCA -------------------------------------------------------------------------------
  mark('dca');
  await click(nav('Opérations'), 2000);
  await cap('DCA de 500 € par mois depuis 12 mois', '50 % ETF Monde · 20 % ETF Émergents · 30 % fonds euro, sur les deux assurances vie');
  await wait(4000);
  await click(p.getByRole('button', { name: 'Opérations récurrentes' }), 1500);
  await cap('Le plan DCA = des opérations récurrentes mensuelles', 'Une ligne par support : montant, fréquence, prochaine échéance');
  await wait(6000);
  await p.keyboard.press('Escape'); await wait(1000);
  await cap('Échéance de décembre à confirmer', 'Un clic enregistre le versement et passe au mois suivant');
  const due = p.locator('.alloc-row', { hasText: 'FDS_EURO' });
  await moveTo(due.first()); await wait(2000);
  await click(due.first().getByRole('button', { name: 'Confirmer' }), 2500);
  await click(p.locator('.alloc-row', { hasText: 'FDS_EURO' }).first().getByRole('button', { name: 'Confirmer' }), 2500);
  await cap('Les versements DCA mois par mois', 'Filtre par compte, ligne, type ou dates · export CSV / JSON');
  await select(p.getByLabel('Comptes'), 'Assurance vie Horizon');
  await wait(1500);
  await scroll(900, 15); await wait(2500); await scroll(900, 15); await wait(2000);
  await scroll(-1800, 8);
  await click(nav('Comptes'), 1500);
  await click(p.locator('tr', { hasText: 'Assurance vie Horizon' }), 2000);
  await cap('Assurance vie Horizon', 'Les marches mensuelles du DCA sur la courbe des versements nets');
  await click(p.getByRole('button', { name: '1A', exact: true }).first(), 1500).catch(() => {});
  await sweep(380, 1360, 420, 4500);
  await moveTo(p.getByText('Fonds euro').first()); await wait(3000);

  // 7. Livret A ---------------------------------------------------------------------------
  mark('livret');
  await click(nav('Comptes'), 1200);
  await click(p.locator('tr', { hasText: 'Livret A' }).filter({ hasText: '8' }).last(), 2000);
  await cap('Livret A : 5 000 € puis 3 000 €', 'Intérêts estimés par quinzaine, bruts et nets, jusqu\'à leur versement');
  await wait(4500);
  await click(p.getByRole('main').getByRole('link', { name: 'Livret A' }).last(), 2000);
  await cap('Historique des taux du livret', 'Le calcul des intérêts suit chaque changement de taux');
  await scroll(500); await wait(4500); await scroll(-500, 6);

  // 8. Detailed + custom dashboards -------------------------------------------------------
  mark('detailed');
  await click(nav('Vue détaillée'), 2000);
  await cap('Vue détaillée', 'Valeur par famille de supports et gains de chaque support sur toutes les périodes');
  await sweep(380, 1360, 300, 4000);
  await scroll(500); await wait(4000); await scroll(-500, 6);

  mark('custom');
  await click(nav('Tableau de bord'), 1500);
  await cap('Mes tableaux', 'Composez vos propres tableaux de bord à partir de blocs');
  await click(p.getByRole('button', { name: 'Gérer · Mes tableaux' }));
  await click(p.getByRole('button', { name: /Nouveau tableau/ }));
  await type(d.getByLabel('Nom'), 'Suivi mensuel');
  for (const w of ['Chiffres clés', 'Répartition par compte', 'Lignes · gain']) {
    await select(d.getByLabel('Ajouter un bloc'), w); await wait(1500);
  }
  await click(d.getByRole('button', { name: 'Enregistrer' }), 1500);
  await scroll(500); await wait(3000); await scroll(-500, 6);

  // 9. Lists ------------------------------------------------------------------------------
  mark('lists');
  await click(nav('Listes'), 1500);
  await cap('Listes', 'Types de compte, classes d\'actifs, types d\'opération, familles… traduits en 4 langues');
  await wait(3000);
  for (const tab of ['Classes d\'actifs', 'Types d\'opération', 'Familles']) await click(p.getByRole('tab', { name: tab }), 2500);

  // 10. Back to the dashboard -------------------------------------------------------------
  mark('end');
  await click(nav('Tableau de bord'), 2500);
  await cap('Tout est à jour', 'Danone, le nouveau cours et le versement DCA de décembre sont déjà pris en compte');
  await moveTo(p.getByText('Valeur totale').first()); await wait(3500);
  await scroll(560); await wait(3000); await scroll(-560, 6);
  await cap('OpenFinance360', 'Kotlin / Spring Boot · React · PostgreSQL · Docker');
  await wait(4000);
  mark('done');
  } catch (e) { console.error(e.message.split('\n').slice(0, 3).join('\n')); await p.screenshot({ path: '/tmp/err.png' }); process.exitCode = 1 }
  await ctx.close(); await browser.close();
})().catch((e) => { console.error(e); process.exit(1) });
