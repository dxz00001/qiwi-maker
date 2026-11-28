#!/usr/bin/env node
/*
 * Roda assets/catalog/consent.js em páginas SINTÉTICAS de banner de cookies (android/app/src/test/resources/consent/*.synthetic.html),
 * sem rede. Nenhum site real é acessado. Uso: node scripts/site-probe/consent-synthetic-check.mjs
 */
import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
const require = createRequire(import.meta.url);
let pw;
try { pw = require('playwright'); } catch { pw = require('/opt/node-tools/node_modules/playwright'); }
const root = path.join(path.dirname(fileURLToPath(import.meta.url)), '../..');
const JS = fs.readFileSync(path.join(root, 'android/app/src/main/assets/catalog/consent.js'), 'utf8');
const DIR = path.join(root, 'android/app/src/test/resources/consent');
const EXPECT = {
  'onetrust': ['clicked-reject', 'clicked-accept'],
  'cookiebot': ['clicked-reject', 'clicked-accept'],
  'generic-pt': ['clicked-accept', 'clicked-accept'],
  'accept-only': ['clicked-accept', 'clicked-accept'],
  'es': ['clicked-reject', 'clicked-accept'],
  'overlay-empty': ['overlay-no-button', 'overlay-no-button'],
  'captcha-trap': ['overlay-no-button', 'overlay-no-button'] // o "Accept" está dentro de um formulário de login: NÃO é clicado,
};
const browser = await pw.chromium.launch();
let bad = 0;
for (const [name, [wantReject, wantAccept]] of Object.entries(EXPECT)) {
  for (const [mode, want] of [['reject_first', wantReject], ['accept', wantAccept]]) {
    const ctx = await browser.newContext({ ...pw.devices['Pixel 7'] });
    const page = await ctx.newPage();
    await page.setContent(fs.readFileSync(path.join(DIR, name + '.synthetic.html'), 'utf8'));
    const out = JSON.parse(await page.evaluate(`window.__qiwiConsentMode=${JSON.stringify(mode)};${JS}`));
    await page.waitForTimeout(500);
    const overflow = await page.evaluate('getComputedStyle(document.body).overflow');
    const detect = JSON.parse(await page.evaluate(`window.__qiwiConsentMode='detect';${JS}`));
    const ok = out.r === want;
    if (!ok) bad++;
    console.log(`${ok ? 'OK ' : 'ERRO'} ${name} [${mode}] -> ${out.r} (${out.id}) esperado=${want} bodyOverflow=${overflow} detectDepois=${detect.r}`);
    await ctx.close();
  }
}
await browser.close();
process.exit(bad ? 1 : 0);
