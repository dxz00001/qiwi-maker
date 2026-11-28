#!/usr/bin/env node
/*
 * Sonda reproduzível do download da Creality Cloud (QIWI Maker).
 *
 * Abre N modelos GRATUITOS num Chromium (perfil Pixel 7, como o WebView do app), executa o MESMO
 * android/app/src/main/assets/catalog/sites/creality.js na página real e informa: arquivos encontrados
 * (nome, formato, tamanho), o escolhido (mesmas regras de CrealityDownload.kt) e o resultado do pedido de link.
 *
 * Sem login o link NÃO é gerado (a API responde code 4 "Invalid Token") — a sonda registra isso. Com
 * --storage <arquivo> (storageState do Playwright da SUA sessão, nunca versionado) ela pede o link e testa:
 * GET com Range 0-63 (não baixa o arquivo) e, com --full-small, no máximo 1 download completo < 5 MB, só
 * para conferir o conteúdo (assinatura ZIP/3MF ou STL), em memória — nada é gravado.
 *
 * Uso: node scripts/site-probe/creality-probe.mjs [--n 6] [--keyword vase] [--models slug1,slug2]
 *                                                 [--desktop] [--storage state.json] [--full-small]
 * Precisa do pacote "playwright" (NODE_PATH ou instalado globalmente). Pausa de 4 s entre páginas.
 */
import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';

const require = createRequire(import.meta.url);
let pw;
try { pw = require('playwright'); } catch { pw = require('/opt/node-tools/node_modules/playwright'); }
const { chromium, devices } = pw;

const here = path.dirname(fileURLToPath(import.meta.url));
const SCRIPT = fs.readFileSync(path.join(here, '../../android/app/src/main/assets/catalog/sites/creality.js'), 'utf8');
const args = process.argv.slice(2);
const opt = (k, d) => { const i = args.indexOf('--' + k); return i >= 0 ? (args[i + 1] && !args[i + 1].startsWith('--') ? args[i + 1] : true) : d; };
const N = Number(opt('n', 6));
const BASE = 'https://www.crealitycloud.com';
const sleep = ms => new Promise(r => setTimeout(r, ms));

// --- mesmas regras de CrealityDownload.targets/plan (3MF > STL > OBJ > ZIP; STEP só avisa; pagos fora)
const KIND = { '3mf': ['3MF', 6], stl: ['STL', 5], obj: ['OBJ', 4], zip: ['ZIP', 3] };
const STEP = new Set(['step', 'stp', 'igs', 'iges', 'f3d', 'scad']);
const fmt = f => String(f.fileFormat || '').replace(/^\./, '').toLowerCase() || String(f.fileName || '').split('.').pop().toLowerCase();
const nameOf = f => { const e = fmt(f) || 'bin'; const b = f.fileName || 'modelo'; return b.toLowerCase().endsWith('.' + e) ? b : `${b}.${e}`; };
function choose(list) {
  const g = list.group || {};
  if (g.isPay && Number(g.totalPrice || 0) > 0 && !g.isPurchased) return { plan: 'PAGO' };
  const out = [];
  list.files.forEach((f, i) => {
    const k = KIND[fmt(f)];
    const paid = f.isPay && Number(f.price || 0) > 0 && !f.isPurchased;
    if (k && !paid && !f.isBroken) out.push({ i, label: nameOf(f), kind: k[0], pr: k[1], size: f.fileSize, profile: false });
  });
  list.profiles.map((p, j) => ({ p, j }))
    .sort((a, b) => (b.p.isAuth === true) - (a.p.isAuth === true) || (b.p.score || 0) - (a.p.score || 0) || (b.p.downloadCount || 0) - (a.p.downloadCount || 0))
    .slice(0, 5)
    .forEach(({ p, j }) => out.push({ i: list.files.length + j, label: `Perfil 3MF: ${p.secondName || p.name}${p.isAuth ? ' (autor)' : ''}`, kind: '3MF', pr: 6, size: p.size, profile: true }));
  out.sort((a, b) => b.pr - a.pr);
  if (!out.length) {
    const st = list.files.filter(f => STEP.has(fmt(f)));
    return { plan: st.length ? 'SÓ STEP (precisa do PC)' : 'VAZIO', targets: [] };
  }
  const same = out.filter(t => t.kind === out[0].kind);
  return { plan: same.length > 1 ? `PERGUNTA (${same.length} ${out[0].kind})` : 'DIRETO', chosen: out[0], targets: out };
}

const mb = b => (b ? (b / 1048576).toFixed(1) + ' MB' : '?');
function sniff(buf, kind) {
  const head = Buffer.from(buf.slice(0, 64));
  if (/^\s*<(!doctype|html)/i.test(head.toString('latin1'))) return 'HTML (login/erro)';
  if (head[0] === 0x50 && head[1] === 0x4b) return kind === 'ZIP' ? 'ZIP ok' : 'ZIP/3MF ok';
  if (kind === 'STL') return /^solid/i.test(head.toString('latin1')) ? 'STL ASCII' : 'STL binário?';
  if (kind === 'OBJ') return /^(#|v |o |mtllib)/m.test(head.toString('latin1')) ? 'OBJ ok' : 'OBJ?';
  return 'desconhecido';
}

async function api(page, p, body) {
  return page.evaluate(async ([p, body]) => {
    const r = await fetch('/api/cxy/' + p, { method: 'POST', headers: { 'content-type': 'application/json', __CXY_APP_ID_: 'cxy-gen2', __CXY_PLATFORM_: '2' }, body: JSON.stringify(body) });
    return r.json();
  }, [p, body]);
}
async function run(page, action, index = 0) {
  return page.evaluate(([s, a, i]) => { window.__qiwiDlAction = a; window.__qiwiDlIndex = i; return (0, eval)(s); }, [SCRIPT, action, index]);
}

const browser = await chromium.launch();
const ctxOpts = opt('desktop', false) ? { viewport: { width: 1366, height: 900 } } : { ...devices['Pixel 7'] };
if (typeof opt('storage') === 'string') ctxOpts.storageState = opt('storage');
const ctx = await browser.newContext({ ...ctxOpts, locale: 'pt-BR' });
const page = await ctx.newPage();
await page.goto(BASE + '/', { waitUntil: 'domcontentloaded', timeout: 45000 });

let slugs = typeof opt('models') === 'string' ? opt('models').split(',') : null;
if (!slugs) {
  const kw = typeof opt('keyword') === 'string' ? opt('keyword') : 'vase';
  const res = await api(page, 'smart_search/v1/model', { page: 1, pageSize: N * 2, keyword: kw, isPay: 2 });
  slugs = (res.result?.list || []).filter(m => !m.isPay && !m.isVip && !m.isExclusive && m.urlAlias).map(m => m.urlAlias).slice(0, N);
}

const rows = [];
for (const slug of slugs.slice(0, N)) {
  await sleep(4000);
  const url = `${BASE}/model-detail/${slug}`;
  const row = { slug, files: '', chosen: '', plan: '', link: '', check: '' };
  try {
    await page.goto(url, { waitUntil: 'domcontentloaded', timeout: 45000 });
    await sleep(2500);
    let st = await run(page, 'cr-list');
    for (let t = 0; t < 40 && (st.list.status === 'pending' || st.list.status === 'idle'); t++) { await sleep(250); st = await run(page, 'cr-poll'); }
    if (st.list.status !== 'done') { row.plan = 'LISTA FALHOU: ' + (st.list.reason || st.list.status); rows.push(row); continue; }
    const L = st.list;
    row.files = L.files.map(f => `${nameOf(f)} (${mb(f.fileSize)})`).join('; ') + (L.profiles.length ? ` + ${L.profiles.length} perfis 3MF` : '');
    const c = choose(L);
    row.plan = c.plan;
    row.chosen = c.chosen ? `${c.chosen.label} [${c.chosen.kind}, ${mb(c.chosen.size)}]` : '-';
    if (c.chosen) {
      st = await run(page, 'cr-link', c.chosen.i);
      for (let t = 0; t < 40 && st.link.status === 'pending'; t++) { await sleep(250); st = await run(page, 'cr-poll'); }
      if (st.link.code === 4 && !st.loggedIn) {
        // Confirma na API o que o site responde sem login (sem token, sem dados pessoais).
        const real = c.chosen.profile
          ? await api(page, 'v3/model/3mfDownload', { id: L.profiles[c.chosen.i - L.files.length].id })
          : await api(page, 'v3/model/memberDownload', { modelId: L.modelId, trailType: 2, fileIds: [L.files[c.chosen.i].id] });
        row.link = `sem login → API code ${real.code} "${real.msg}"`;
      } else if (st.link.url) {
        const u = new URL(st.link.url);
        row.link = `code ${st.link.code} → ${u.host}${u.pathname.replace(/[^/]{12,}/g, '…')} (${u.search ? 'assinado/temporário' : 'sem query'})`;
        try {
          const r = await fetch(st.link.url, { headers: { Range: 'bytes=0-63' } });
          const buf = new Uint8Array(await r.arrayBuffer());
          row.check = `HTTP ${r.status}, ${sniff(buf, c.chosen.kind)}`;
          if (opt('full-small', false) && !globalThis.__fullDone && (c.chosen.size || 0) < 5 * 1048576) {
            globalThis.__fullDone = true;
            const all = new Uint8Array(await (await fetch(st.link.url)).arrayBuffer());
            row.check += `; completo ${all.length} B: ${sniff(all, c.chosen.kind)}`;
          }
        } catch (e) { row.check = 'CDN: ' + String(e.cause?.code || e.message).slice(0, 60); }
      } else row.link = `code ${st.link.code} ${st.link.msg || st.link.reason || ''}`;
    }
  } catch (e) { row.plan = 'ERRO: ' + String(e.message).slice(0, 80); }
  rows.push(row);
}
await browser.close();

console.log('| modelo | arquivos encontrados | plano | escolhido | link | verificação |');
console.log('|---|---|---|---|---|---|');
for (const r of rows) console.log(`| ${r.slug} | ${r.files || '-'} | ${r.plan} | ${r.chosen || '-'} | ${r.link || '-'} | ${r.check || '-'} |`);
