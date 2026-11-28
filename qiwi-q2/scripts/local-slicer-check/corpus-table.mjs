// Junta manifest.json (MeshInput) + results.json (Kiri no Chromium) + saída do pré-voo real
// (RealGcodeCorpusTest -i) numa tabela Markdown, e confere que nada do perfil de origem vazou
// para o G-code (Bambu/Prusa/Creality/Voron: start G-code, comandos, nome de impressora).
// Uso: node corpus-table.mjs <manifest.json> <gcode-dir> <preflight.log>

import fs from 'node:fs';
import path from 'node:path';

const [manifestPath, gcodeDir, preflightLog] = process.argv.slice(2);
const manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8'));
const results = Object.fromEntries(JSON.parse(fs.readFileSync(path.join(gcodeDir, 'results.json'), 'utf8')).map(r => [r.case.split(':')[1], r]));
const preflight = {};
for (const line of (preflightLog ? fs.readFileSync(preflightLog, 'utf8') : '').split('\n')) {
    const m = /^\s*PLA-balanced-nosup_(.+)\.gcode: passed=(true|false)/.exec(line);
    if (m) preflight[m[1]] = m[2] === 'true' ? 'APROVADO' : 'BLOQUEADO';
}
// Rastros que NÃO podem aparecer: comandos/macros de outras marcas e nomes das impressoras de origem.
const LEAKS = /M620|M621|M1002|G29\.1|M862|M115 U|Bambu Lab|X1 Carbon|MK4|K1 Max|Voron|nozzle_temperature|machine_start_gcode/;

const rows = [];
let leaks = 0;
for (const r of manifest) {
    const plates = r.plateResults || [null];
    for (const p of plates) {
        const id = p?.case;
        const res = id ? results[id] : undefined;
        let leak = '';
        const g = id && path.join(gcodeDir, `PLA-balanced-nosup_${id}.gcode`);
        if (g && fs.existsSync(g)) {
            const m = LEAKS.exec(fs.readFileSync(g, 'utf8'));
            if (m) { leak = ` VAZOU: ${m[0]}`; leaks++; }
        }
        const size = p?.size ? p.size.map(v => String(v).replace('.', ',')).join(' × ') : '—';
        const excl = p?.excluded?.length ? p.excluded.map(e => e.split(':')[0]).join(', ') : '—';
        const result = r.error || p?.error ? `recusado: ${(r.error || p.error).slice(0, 70)}`
            : p && !p.fits ? 'recusado: não cabe na mesa (mensagem clara)'
            : res ? `${res.result}${res.stats ? `, ${res.stats.layers} camadas` : ''}` : '—';
        const time = res ? `${(res.ms / 1000).toFixed(1)} s` : '—';
        const pf = id && preflight[id] ? preflight[id] : '—';
        const notes = [...(p?.warnings || []).map(w => w.split(/[;.(]/)[0]), r.suggestion ? `sugestão: ${r.suggestion}` : ''].filter(Boolean).join('; ').slice(0, 160);
        rows.push(`| ${r.file} | ${r.site} · ${r.producer || '—'} | ${p ? `${p.plate}/${r.plates}` : '—'} | ${p?.objects ?? '—'} | ${excl} | ${size} | ${time} | ${result} | ${pf}${leak} | ${notes} |`);
    }
}
console.log('| Arquivo | Site · produtor | Placa | Obj. | Partes excluídas | Dimensões finais (mm) | Tempo | Resultado | Pré-voo | Observações |');
console.log('|---|---|---|---|---|---|---|---|---|---|');
console.log(rows.join('\n'));
const approved = Object.values(preflight).filter(v => v === 'APROVADO').length;
console.error(`\nresumo: ${rows.length} linhas, ${Object.keys(results).length} fatiados, pré-voo ${approved}/${Object.keys(preflight).length} aprovados, vazamentos: ${leaks}`);
