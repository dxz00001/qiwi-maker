// Gera o bundle mínimo do Kiri:Moto (GridSpace grid-apps, MIT) para android/app/src/main/assets/slicer-local.
//
// Pré-requisitos (código de terceiros, sem rodar scripts de instalação):
//   git clone https://github.com/GridSpace/grid-apps <kiri>   # commit em LICENSE-NOTICE.txt
//   (cd scripts/local-slicer-check/bundle && npm ci --ignore-scripts)
// Uso:
//   node build-kiri.mjs --kiri <kiri> --esbuild <tools>/node_modules/esbuild/lib/main.js --out <assets/slicer-local>
//
// O que muda em relação ao build oficial (bin/esbuild.config.mjs):
//   - só o modo FDM é usado, mas os bundles são os oficiais (engine/worker/minion);
//   - lista de dispositivos vazia (src/pack/kiri-devs.js) — o perfil da Q2 vem do app;
//   - three/jszip pré-empacotados com esbuild (o oficial usa webpack, mesmo conteúdo);
//   - QuickJS só na variante RELEASE_SYNC (wasm embutido), em vez das quatro.

import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { fileURLToPath, pathToFileURL } from 'node:url';

const args = Object.fromEntries(process.argv.slice(2).reduce((acc, a, i, all) => {
    if (a.startsWith('--')) acc.push([a.slice(2), all[i + 1]]);
    return acc;
}, []));
for (const k of ['kiri', 'esbuild', 'out']) if (!args[k]) { console.error(`faltou --${k}`); process.exit(2); }
const root = path.resolve(args.kiri);
const out = path.resolve(args.out);
const local = path.dirname(fileURLToPath(import.meta.url));
const modules = fs.realpathSync(path.resolve(args.modules || path.join(local, 'node_modules')));
const { build, version: esbuildVersion } = await import(pathToFileURL(path.resolve(args.esbuild)).href);
if (esbuildVersion !== '0.25.5') throw new Error(`esbuild must be 0.25.5, received ${esbuildVersion}`);
const nm = p => path.join(modules, p);
const tmp = path.join(root, '.qiwi-build');
fs.mkdirSync(tmp, { recursive: true });
const metadata = args.metadata ? path.resolve(args.metadata) : path.join(tmp, 'metadata');
fs.mkdirSync(metadata, { recursive: true });
const record = (name, result) => fs.writeFileSync(path.join(metadata, `${name}.json`), JSON.stringify(result.metafile, null, 2) + '\n');

// 1) Entradas geradas (caminhos absolutos para o clone).
fs.mkdirSync(path.join(root, 'src/pack'), { recursive: true });
fs.writeFileSync(path.join(root, 'src/pack/kiri-devs.js'),
    'export const devices = { fdm: {}, cam: {}, laser: {}, sla: {}, drag: {}, wjet: {}, wedm: {} };\n');
fs.writeFileSync(path.join(tmp, 'qiwi-kiri-entry.js'), [
    '// Entrada do bundle QIWI: só o que a ponte usa (Engine + cliente do worker + versão).',
    `export { Engine } from ${JSON.stringify(path.join(root, 'src/kiri/run/engine.js'))};`,
    `export { client } from ${JSON.stringify(path.join(root, 'src/kiri/app/workers.js'))};`,
    `export { version } from ${JSON.stringify(path.join(root, 'src/moto/license.js'))};`,
].join('\n'));
const q = nm('quickjs-emscripten/dist');
fs.writeFileSync(path.join(tmp, 'quickjs-release-sync.js'), `
// Substitui src/ext/quickjs.js: só a variante RELEASE_SYNC (wasm embutido) do quickjs-emscripten.
import * as FFI from ${JSON.stringify(path.join(q, 'generated/ffi.WASM_RELEASE_SYNC.js'))};
import * as Loader from ${JSON.stringify(path.join(q, 'generated/emscripten-module.WASM_RELEASE_SYNC.js'))};
import * as Mod from ${JSON.stringify(path.join(q, 'module.js'))};
let singleton = null;
export async function getQuickJS() {
    if (!singleton) singleton = (async () => {
        const load = Loader.default || Loader;
        const wasmModule = await load();
        wasmModule.type = 'sync';
        return new Mod.QuickJSWASMModule(wasmModule, new FFI.QuickJSFFI(wasmModule));
    })();
    return singleton;
}
export default { getQuickJS };
`);

// 2) Opções do build (as do bin/esbuild.config.mjs oficial + shims de módulos do Node).
const emptyNode = {
    name: 'empty-node',
    setup(b) {
        b.onResolve({ filter: /^(fs|path|crypto|url|worker_threads|perf_hooks)$/ }, a => ({ path: a.path, namespace: 'empty' }));
        b.onLoad({ filter: /.*/, namespace: 'empty' }, () => ({ contents: 'export default {};' }));
    },
};
const licensedMd5 = {
    name: 'licensed-md5',
    setup(b) {
        b.onResolve({ filter: /(^|\/)ext\/md5\.js$/ }, () => ({ path: path.join(local, 'md5.mjs') }));
        // Upstream's prebundle entries also contain relative node_modules paths.
        b.onResolve({ filter: /^(\.\.\/)+node_modules\// }, a => ({ path: nm(a.path.replace(/^(\.\.\/)+node_modules\//, '')) }));
    },
};
const rec = {
    plugins: [licensedMd5, emptyNode],
    nodePaths: [modules],
    bundle: true, format: 'esm', platform: 'browser', target: 'es2022', sourcemap: false,
    absWorkingDir: root, metafile: true, logLevel: 'error',
    define: { 'process.env.NODE_ENV': '"prod"', 'process.env.QTS_DEBUG': 'false' },
    logOverride: { 'duplicate-class-member': 'silent', 'duplicate-object-key': 'silent', 'direct-eval': 'silent' },
    external: ['module', 'node:module', './constants', './voronoi_structures', './voronoi_ctypes', '../thirdparty/jsbn',
        './collections', './voronoi_predicates', './voronoi_builder', './point_data', './segment_data', './cppgen',
        './voronoi_diagram', './voronoi'],
};
const prebundles = [];
for (const [entry, output, name] of [
    [path.join(root, 'bin/webpack-three-bundle.js'), 'three.js', 'three'],
    [path.join(root, 'bin/webpack-jszip-bundle.js'), 'jszip-esm.js', 'jszip'],
    [path.join(tmp, 'quickjs-release-sync.js'), 'quickjs.js', 'quickjs'],
]) {
    const result = await build({ ...rec, entryPoints: [entry], outfile: path.join(root, 'src/ext', output) });
    prebundles.push(result);
    record(`prebundle-${name}`, result);
}

fs.mkdirSync(path.join(out, 'kiri'), { recursive: true });
const inputs = new Set();
for (const [entry, name] of [
    [path.join(tmp, 'qiwi-kiri-entry.js'), 'kiri-eng.js'],
    [path.join(root, 'src/kiri/run/worker.js'), 'kiri-work.js'],
    [path.join(root, 'src/kiri/run/minion.js'), 'kiri-pool.js'],
]) {
    const r = await build({ ...rec, minify: true, entryPoints: [entry], outfile: path.join(out, 'kiri', name) });
    record(name, r);
    for (const k of Object.keys(Object.values(r.metafile.outputs)[0].inputs)) inputs.add(k);
    console.log(`${name}: ${(fs.statSync(path.join(out, 'kiri', name)).size / 1024).toFixed(0)} KiB`);
}
fs.mkdirSync(path.join(out, 'wasm'), { recursive: true });
fs.copyFileSync(nm('manifold-3d/manifold.wasm'), path.join(out, 'wasm/manifold.wasm'));

// 3) LICENSE-NOTICE.txt: versão/commit do Kiri e licenças de tudo o que entrou no bundle.
const pkg = JSON.parse(fs.readFileSync(path.join(root, 'package.json'), 'utf8'));
let commit = args.commit;
try { commit = execFileSync('git', ['-C', root, 'rev-parse', 'HEAD'], { stdio: ['ignore', 'pipe', 'ignore'] }).toString().trim(); } catch { /* archive source requires --commit */ }
if (!/^[0-9a-f]{40}$/.test(commit || '')) throw new Error('Source archive requires its pinned --commit SHA');
const npmPkgs = new Set(['three', 'three-mesh-bvh', 'quickjs-emscripten', 'jszip']); // pré-empacotados em src/ext
for (const result of prebundles) for (const input of Object.keys(result.metafile.inputs)) inputs.add(input);
for (const i of inputs) {
    const m = /node_modules\/((@[^/]+\/)?[^/]+)/.exec(i);
    if (m) npmPkgs.add(m[1]);
}
const licenseText = dir => {
    const f = fs.readdirSync(dir).find(n => /^(licen[cs]e|copying)/i.test(n));
    return f ? fs.readFileSync(path.join(dir, f), 'utf8').trim() : '(arquivo de licença não encontrado no pacote)';
};
const parts = [
    'QIWI Maker — fatiador local (assets/slicer-local)',
    '=============================================',
    '',
    `Motor: Kiri:Moto (GridSpace grid-apps) versão ${pkg.version}, commit ${commit}`,
    'Fonte: https://github.com/GridSpace/grid-apps — licença MIT (license.md do repositório, abaixo).',
    'Bundle gerado por scripts/local-slicer-check/bundle/build-kiri.mjs (esbuild, minificado).',
    'A ponte qiwi-slice.html/qiwi-slice.js e o perfil da Q2 são código do QIWI; nenhum perfil',
    'AGPL (QIDIStudio/OrcaSlicer) foi copiado.',
    '',
    '--- Kiri:Moto / grid-apps (MIT) ---',
    fs.readFileSync(path.join(root, 'license.md'), 'utf8').trim(),
    '',
    '--- Clipper 6.4.2, Angus Johnson (src/ext/clip2.js) — Boost Software License 1.0 ---',
    '--- JSPoly (tradução da Boost.Polygon; src/ext/jspoly.js) — Boost Software License 1.0; inclui JSBN (c) 2003-2005 Tom Wu, licença BSD ---',
    '--- pngjs (src/ext/pngjs.js) — MIT ---',
    '--- blueimp-md5 2.19.0 — MIT; substitui src/ext/md5.js (adaptador QIWI preserva o contrato de hash) ---',
    'Fonte: https://github.com/blueimp/JavaScript-MD5/tree/v2.19.0; fonte fixada em scripts/local-slicer-check/bundle/vendor/blueimp-md5.',
    fs.readFileSync(path.join(local, 'vendor/blueimp-md5/LICENSE.txt'), 'utf8').trim(),
    '',
];
for (const p of [...npmPkgs].sort()) {
    const dir = nm(p);
    const pj = JSON.parse(fs.readFileSync(path.join(dir, 'package.json'), 'utf8'));
    parts.push(`--- ${p} ${pj.version} — ${pj.license} ---`, licenseText(dir), '');
}
parts.push('Observação: jszip é "MIT OR GPL-3.0-or-later"; o QIWI usa a opção MIT.');
fs.writeFileSync(path.join(out, 'LICENSE-NOTICE.txt'), parts.join('\n') + '\n');
console.log(`LICENSE-NOTICE.txt: ${[...npmPkgs].join(', ')}`);
