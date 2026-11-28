// Renderiza camadas de um G-code (vista de cima, mesa 270 × 270 da Q2) em PNG, num Chromium
// headless, para conferência visual. Uso:
//   node render-layers.mjs <arquivo.gcode> <saida.png> [camadas: first,mid,last | 1,5,…]
// Extrusões em cor (paredes/preenchimento/suporte), viagens omitidas, linha de purga em cinza.

import fs from 'node:fs';
import { createRequire } from 'node:module';

const require = createRequire(import.meta.url);
const [file, outPng, which = 'first,last'] = process.argv.slice(2);
const text = fs.readFileSync(file, 'utf8');

const layers = [[]]; // camada 0 = antes da 1ª ;LAYER_CHANGE (purga)
let x = 0, y = 0, z = 0, feature = 'start', abs = true;
for (const raw of text.split('\n')) {
    const line = raw.trim();
    if (line === ';LAYER_CHANGE') { layers.push([]); continue; }
    if (line.startsWith('; feature ')) { feature = line.slice(10); continue; }
    const code = line.split(';')[0].trim();
    if (code === 'G90') abs = true;
    if (code === 'G91') abs = false;
    const m = /^G[01]\b(.*)$/.exec(code);
    if (!m) continue;
    const p = {};
    for (const t of m[1].trim().split(/\s+/)) if (t) p[t[0]] = parseFloat(t.slice(1));
    const nx = p.X !== undefined ? (abs ? p.X : x + p.X) : x;
    const ny = p.Y !== undefined ? (abs ? p.Y : y + p.Y) : y;
    if (p.Z !== undefined) z = abs ? p.Z : z + p.Z;
    if (p.E > 0 && (nx !== x || ny !== y)) layers[layers.length - 1].push([x, y, nx, ny, feature, z]);
    x = nx; y = ny;
}
const n = layers.length - 1;
const pick = which.split(',').map(w => w === 'first' ? 1 : w === 'last' ? n : w === 'mid' ? Math.max(1, Math.round(n / 2)) : parseInt(w, 10))
    .filter(i => i >= 1 && i <= n);

const { chromium } = require('playwright');
const browser = await chromium.launch();
const page = await browser.newPage({ viewport: { width: 560 * pick.length, height: 640 } });
await page.setContent('<html><body style="margin:0;background:#fff"><canvas id="c"></canvas></body></html>');
await page.evaluate(({ layers, pick, purge, title }) => {
    const S = 2, W = 270 * S + 20, H = 270 * S + 100;
    const c = document.getElementById('c');
    c.width = W * pick.length; c.height = H;
    const g = c.getContext('2d');
    g.fillStyle = '#fff'; g.fillRect(0, 0, c.width, c.height);
    const color = f => f.includes('support') ? '#d62728' : f.includes('shell') ? '#1f77b4' : f.includes('solid') ? '#2ca02c' : f.includes('sparse') ? '#ff7f0e' : '#9467bd';
    pick.forEach((li, k) => {
        const ox = k * W + 10, oy = 60;
        const tx = X => ox + X * S, ty = Y => oy + (270 - Y) * S;
        g.strokeStyle = '#000'; g.lineWidth = 1; g.strokeRect(ox, oy, 270 * S, 270 * S);
        g.strokeStyle = '#ccc'; g.beginPath(); g.moveTo(tx(135), oy); g.lineTo(tx(135), oy + 270 * S); g.moveTo(ox, ty(135)); g.lineTo(ox + 270 * S, ty(135)); g.stroke();
        g.lineWidth = 1.2; g.strokeStyle = '#aaa';
        for (const [a, b, c2, d] of purge) { g.beginPath(); g.moveTo(tx(a), ty(b)); g.lineTo(tx(c2), ty(d)); g.stroke(); }
        const segs = layers[li];
        let zz = 0, minx = 1e9, maxx = -1e9, miny = 1e9, maxy = -1e9;
        for (const [a, b, c2, d, f, z] of segs) {
            g.strokeStyle = color(f); g.beginPath(); g.moveTo(tx(a), ty(b)); g.lineTo(tx(c2), ty(d)); g.stroke();
            zz = z; minx = Math.min(minx, a, c2); maxx = Math.max(maxx, a, c2); miny = Math.min(miny, b, d); maxy = Math.max(maxy, b, d);
        }
        g.fillStyle = '#000'; g.font = '14px sans-serif';
        g.fillText(`${title} — camada ${li}/${layers.length - 1} (Z ${zz.toFixed(2)} mm)`, ox, 20);
        g.fillText(`extrusão X ${minx.toFixed(1)}–${maxx.toFixed(1)}  Y ${miny.toFixed(1)}–${maxy.toFixed(1)} mm  · mesa 270×270`, ox, 40);
        g.font = '12px sans-serif';
        [['paredes', '#1f77b4'], ['sólido', '#2ca02c'], ['preench.', '#ff7f0e'], ['suporte', '#d62728'], ['purga', '#aaa']].forEach(([t, col], i) => {
            g.fillStyle = col; g.fillRect(ox + i * 90, H - 28, 12, 12); g.fillStyle = '#000'; g.fillText(t, ox + i * 90 + 16, H - 18);
        });
    });
}, { layers, pick, purge: layers[0], title: file.split('/').pop().replace(/\.gcode$/, '').slice(0, 40) });
await page.locator('#c').screenshot({ path: outPng });
await browser.close();
console.log(`${outPng}: camadas ${pick.join(', ')} de ${n}`);
