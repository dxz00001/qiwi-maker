#!/usr/bin/env node
/*
 * Confere o makerworld.js e o capture-map.js numa página SINTÉTICA (sem rede: tudo é servido por page.route a partir
 * de android/app/src/test/resources/sites/makerworld/model-page.synthetic.html, no host fictício qiwi.test).
 * O MakerWorld real NÃO é acessado (proteção anti-robô). Com --write, grava as saídas usadas pelos testes JVM
 * (state-*.synthetic.json e capture-raw.synthetic.json).
 *
 * Uso: node scripts/site-probe/makerworld-synthetic-check.mjs [--write]
 */
import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';

const require = createRequire(import.meta.url);
let pw;
try { pw = require('playwright'); } catch { pw = require('/opt/node-tools/node_modules/playwright'); }
const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.join(here, '../..');
const RES = path.join(root, 'android/app/src/test/resources/sites/makerworld');
const MW = fs.readFileSync(path.join(root, 'android/app/src/main/assets/catalog/sites/makerworld.js'), 'utf8');
const CAP = fs.readFileSync(path.join(root, 'android/app/src/main/assets/catalog/capture-map.js'), 'utf8');
const HTML = fs.readFileSync(path.join(RES, 'model-page.synthetic.html'), 'utf8');
const write = process.argv.includes('--write');
const PAGE = 'https://qiwi.test/pt/models/1554321-cubo-de-teste#profileId-1600002';

let loggedIn = false;
const browser = await pw.chromium.launch();
const ctx = await browser.newContext({ ...pw.devices['Pixel 7'] });
await ctx.route('**/*', route => {
  const u = new URL(route.request().url());
  if (u.host !== 'qiwi.test') return route.abort();
  if (u.pathname.startsWith('/api/v1/design-service/instance/')) {
    return loggedIn
      ? route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ name: 'Perfil QIDI Q2 0.2mm.3mf', url: 'https://cdn.qiwi.test/makerworld/model/abc/f.3mf?exp=1767225600&key=sig' }) })
      : route.fulfill({ status: 401, contentType: 'application/json', body: JSON.stringify({ code: 1, error: 'Please log in first' }) });
  }
  if (u.pathname.startsWith('/api/')) return route.fulfill({ status: 404, body: '{}' });
  return route.fulfill({ status: 200, contentType: 'text/html', body: HTML });
});
const page = await ctx.newPage();
await page.goto(PAGE);
const run = (a, i = 0) => page.evaluate(([s, a, i]) => { window.__qiwiDlAction = a; window.__qiwiDlIndex = i; return (0, eval)(s); }, [MW, a, i]);
const strip = o => { const c = JSON.parse(JSON.stringify(o)); c.ua = 'UA-sintetico'; return c; };

const list = await run('mw-list');
const ok = [];
const check = (name, cond) => { ok.push([name, !!cond]); };
check('lista: designId', list.list.designId === '1554321');
check('lista: 4 perfis', list.list.instances.length === 4);
check('lista: autor marcado', list.list.instances[0].byAuthor === true && list.list.instances[1].byAuthor === false);
check('lista: perfil do #profileId', list.list.instances[1].isDefault === true);
check('lista: pago marcado', list.list.instances[3].paid === true);
check('lista: arquivos do modelo', list.list.files.map(f => f.name).join(',') === 'cubo.stl,cubo.step,cubo_plate_1.gcode.3mf');
check('lista: sem nomes de usuário', !JSON.stringify(list).includes('autor-ficticio') && !JSON.stringify(list).includes('1001'));
check('login visível', list.loginVisible === true);

await run('mw-link', 1);
await page.waitForTimeout(300);
const link401 = await run('mw-poll');
check('link deslogado: 401', link401.link.http === 401);

loggedIn = true;
await page.evaluate(() => { window.__qiwiMw.link = { status: 'idle' }; });
await run('mw-link', 1);
await page.waitForTimeout(300);
const linkOk = await run('mw-poll');
check('link logado: url', /^https:\/\/cdn\.qiwi\.test\//.test(linkOk.link.url || ''));

const opened = await run('mw-open-menu');
check('menu: seta aberta (e aviso do app fechado)', opened.clicked && opened.clicked.ok && await page.evaluate(() => document.querySelector('.app-modal').style.display === 'none'));
await page.waitForTimeout(200);
const picked = await run('mw-pick-3mf');
check('menu: Baixar 3MF (div)', picked.clicked && picked.clicked.ok && await page.evaluate(() => window.__picked === '3mf'));

// Mapa de download: injeta dados pessoais falsos para provar que o Kotlin os remove (o JS já não lê valores).
await page.evaluate(() => {
  const a = document.createElement('a'); a.href = 'https://files.qiwi.test/u/9988776655/cubo.stl?token=SEGREDO'; a.textContent = 'Baixar cubo.stl'; document.querySelector('main').appendChild(a);
  const b = document.createElement('button'); b.textContent = 'Baixar para fulano@example.com'; document.querySelector('main').appendChild(b);
  return fetch('/api/v1/design-service/instance/1700001/f3mf?type=preview&token=SEGREDO').catch(() => null);
});
const cap = await page.evaluate(s => (0, eval)(s), CAP);
check('mapa: sem query', !JSON.stringify(cap).includes('SEGREDO'));
check('mapa: clicáveis com o botão dividido', cap.clickables.some(c => /Aberto em Bambu Handy/.test(c.text)));
check('mapa: esquema do __NEXT_DATA__ sem valores', cap.data.next && !JSON.stringify(cap.data).includes('Cubo de teste'));
check('mapa: endpoint de API', cap.endpoints.some(e => e.includes('/api/v1/design-service/instance/')));
await browser.close();

if (write) {
  fs.writeFileSync(path.join(RES, 'state-list.synthetic.json'), JSON.stringify(strip(list), null, 1));
  fs.writeFileSync(path.join(RES, 'state-link-401.synthetic.json'), JSON.stringify(strip(link401), null, 1));
  fs.writeFileSync(path.join(RES, 'state-link-ok.synthetic.json'), JSON.stringify(strip(linkOk), null, 1));
  fs.writeFileSync(path.join(RES, 'capture-raw.synthetic.json'), JSON.stringify(cap, null, 1));
}
for (const [n, v] of ok) console.log(`${v ? 'OK  ' : 'FALHA'} ${n}`);
process.exit(ok.every(([, v]) => v) ? 0 : 1);
