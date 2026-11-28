// Validação real do fatiador local: roda a MESMA ponte (assets/slicer-local/qiwi-slice.html) num
// Chromium headless, com o MESMO perfil gerado pelo Q2LocalProfile (JSON exportado pelo projeto
// jvm/ deste diretório), fatia modelos gerados por código e grava o G-code para o pré-voo.
//
// Uso: node run-check.mjs --profiles <dir-json> --out <dir-gcode> [--cases PLA-balanced-nosup:cube,...]
//
// Como no app: a página é servida de uma origem própria, o modelo vem de /job/<token>/model.stl,
// e a conversa acontece por um MessagePort (sem JavascriptInterface).

import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { fileURLToPath } from 'node:url';
import { createRequire } from 'node:module';
import { cube20, overhangT, cubeOffset, tooBig, sphere } from './models.mjs';

const require = createRequire(import.meta.url);
const here = path.dirname(fileURLToPath(import.meta.url));
const assets = path.resolve(here, '../../android/app/src/main/assets/slicer-local');

const args = Object.fromEntries(process.argv.slice(2).reduce((acc, a, i, all) => {
    if (a.startsWith('--')) acc.push([a.slice(2), all[i + 1]]);
    return acc;
}, []));
const profilesDir = path.resolve(args.profiles || path.join(here, 'build/profiles'));
const outDir = path.resolve(args.out || path.join(here, 'build/gcode'));
const timeoutMs = Number(args.timeout || 300000);
const defaultCases = [
    'PLA-balanced-nosup:cube',
    'PLA-balanced-nosup:offset',
    'PLA-balanced-nosup:toobig',
    'PLA-balanced-sup:overhang',
    'PLA-balanced-nosup:overhang',
    'PETG-fast-nosup:cube',
    'ABS-strong-nosup:cube',
    'ASA-detailed-sup:overhang',
    'TPU-balanced-nosup:cube',
    'PLA-balanced-sup:t3mf',
    'ASA-detailed-sup:cancel',
];
let cases = (args.cases ? args.cases.split(',') : defaultCases).map(c => {
    const [profile, model] = c.split(':');
    return { profile, model };
});
// --manifest <manifest.json> (gerado por `gradlew -p jvm dumpCorpus`): fatia cada placa convertida
// pelo MeshInput do app, com o perfil --profile (padrão PLA-balanced-nosup).
if (args.manifest) {
    const rows = JSON.parse(fs.readFileSync(args.manifest, 'utf8'));
    cases = rows.flatMap(r => (r.plateResults || []).filter(p => p.stl).map(p => ({
        profile: args.profile || 'PLA-balanced-nosup', model: p.case, stl: p.stl,
    })));
}
const models = { cube: cube20(), overhang: overhangT(), offset: cubeOffset(), toobig: tooBig(), cancel: overhangT(), sphere: sphere() };
// STL convertido de um 3MF pelo MeshInput do app (gerado por `gradlew -p jvm dumpProfiles`).
const t3mf = path.join(here, 'jvm/build/models/t-rotated-3mf.stl');
if (fs.existsSync(t3mf)) models.t3mf = fs.readFileSync(t3mf);
// Casos que DEVEM falhar (resultado esperado = erro com este código).
const expectError = { toobig: 'too_big' };
// Casos cancelados logo após o pedido (resultado esperado = cancelled).
const expectCancel = new Set(['cancel']);

const TYPES = { '.html': 'text/html', '.js': 'text/javascript', '.wasm': 'application/wasm', '.txt': 'text/plain' };
let currentJob = null; // { token, bytes }

const server = http.createServer((req, res) => {
    const url = new URL(req.url, 'http://x');
    if (currentJob && url.pathname === `/job/${currentJob.token}/model.stl`) {
        res.writeHead(200, { 'content-type': 'application/octet-stream' });
        res.end(currentJob.bytes);
        return;
    }
    const rel = path.normalize(decodeURIComponent(url.pathname)).replace(/^([/\\])+/, '');
    const file = path.join(assets, rel);
    if (!file.startsWith(assets + path.sep) || !fs.existsSync(file) || !fs.statSync(file).isFile()) {
        res.writeHead(404); res.end(); return;
    }
    res.writeHead(200, { 'content-type': TYPES[path.extname(file)] || 'application/octet-stream' });
    fs.createReadStream(file).pipe(res);
});
await new Promise(r => server.listen(0, '127.0.0.1', r));
const origin = `http://127.0.0.1:${server.address().port}`;

const { chromium } = require('playwright');
const browser = await chromium.launch();
const results = [];
fs.mkdirSync(outDir, { recursive: true });
try {
    for (const c of cases) {
        const settings = JSON.parse(fs.readFileSync(path.join(profilesDir, `${c.profile}.json`), 'utf8'));
        const token = crypto.randomBytes(16).toString('hex');
        currentJob = { token, bytes: c.stl ? fs.readFileSync(c.stl) : models[c.model] };
        const page = await browser.newPage();
        const blocked = [];
        page.on('request', r => { if (!r.url().startsWith(origin) && !r.url().startsWith('blob:') && !r.url().startsWith('data:')) blocked.push(r.url()); });
        page.on('pageerror', e => console.log('  [pageerror]', e.message));
        const outFile = path.join(outDir, `${c.profile}_${c.model}.gcode`);
        const fd = fs.openSync(outFile, 'w');
        const progress = [];
        let resolveDone;
        const done = new Promise(r => { resolveDone = r; });
        await page.exposeFunction('qiwiHost', raw => {
            const msg = JSON.parse(raw);
            if (msg.type === 'chunk') fs.writeSync(fd, msg.data);
            else if (msg.type === 'progress') { progress.push(msg.percent); if (args.verbose) console.log(`  progresso ${msg.percent}% ${msg.stage}`); }
            else if (msg.type === 'ready') console.log(`  ponte pronta: ${msg.engine} ${msg.version}`);
            else if (msg.type === 'log' && msg.level === 'error') console.log(`  [js] ${msg.message}`);
            if (['done', 'error', 'cancelled'].includes(msg.type)) resolveDone(msg);
        });
        await page.goto(`${origin}/qiwi-slice.html`);
        const t0 = Date.now();
        // Mesmo protocolo do app: entrega um MessagePort e manda o pedido em JSON.
        await page.evaluate(({ msg, cancelAfterMs }) => {
            const ch = new MessageChannel();
            ch.port1.onmessage = ev => window.qiwiHost(ev.data);
            window.postMessage('qiwi-port', '*', [ch.port2]);
            ch.port1.postMessage(JSON.stringify(msg));
            if (cancelAfterMs != null) setTimeout(() => ch.port1.postMessage(JSON.stringify({ type: 'cancel', jobId: msg.jobId })), cancelAfterMs);
        }, { cancelAfterMs: expectCancel.has(c.model) ? 150 : null, msg: { type: 'slice', jobId: `${c.profile}-${c.model}`, input: `/job/${token}/model.stl`, settings, maxGcodeBytes: 256 * 1024 * 1024 } });
        const res = await Promise.race([done, new Promise(r => setTimeout(() => r({ type: 'timeout' }), timeoutMs))]);
        const ms = Date.now() - t0;
        fs.closeSync(fd);
        await page.close();
        const size = fs.statSync(outFile).size;
        const expected = expectError[c.model];
        const ok = expectCancel.has(c.model) ? res.type === 'cancelled'
            : expected ? (res.type === 'error' && res.code === expected) : res.type === 'done';
        const r = { case: `${c.profile}:${c.model}`, result: res.type, ok, expected: expectCancel.has(c.model) ? 'cancelled' : (expected || 'done'), ms, bytes: size, stats: res.stats, error: res.message, externalRequests: blocked };
        results.push(r);
        console.log(`${r.ok ? 'OK ' : 'FALHOU '}${r.case}: ${r.result} em ${(ms / 1000).toFixed(1)} s, G-code ${(size / 1024).toFixed(0)} KiB` +
            (res.stats ? `, camadas ${res.stats.layers}, tempo estimado ${res.stats.timeSec}s, filamento ${res.stats.filamentMm} mm` : '') +
            (res.message ? `, erro: ${res.message}` : '') + (blocked.length ? `, REQUISIÇÕES EXTERNAS: ${blocked.join(' ')}` : ''));
        if (res.type !== 'done') fs.rmSync(outFile, { force: true });
    }
} finally {
    await browser.close();
    server.close();
}
fs.writeFileSync(path.join(outDir, 'results.json'), JSON.stringify(results, null, 2));
process.exit(results.every(r => r.ok && r.externalRequests.length === 0) ? 0 : 1);
