// QIWI Maker — ponte do fatiador local (Kiri:Moto, MIT) para o app Android.
//
// Canal: o app entrega UM MessagePort via window.postMessage("qiwi-port", [port]); quem o recebe
// é qiwi-boot.js (script clássico, síncrono), que expõe window.qiwiBridge. Todo o resto é JSON. Não há JavascriptInterface nem acesso à rede: o modelo é lido
// de uma URL servida pelo próprio app (/job/<token>/model.stl), e o G-code volta em pedaços.
//
// Mensagens recebidas:
//   { type: "slice", jobId, input, settings: { device, process }, maxGcodeBytes }
//   { type: "cancel", jobId }
// Mensagens enviadas:
//   { type: "boot", module, ua }            (qiwi-boot.js, a cada handshake)
//   { type: "log", level, message }          (erros de JS e avisos)
//   { type: "heartbeat", jobId, stage }      (a cada 5 s durante um trabalho)
//   { type: "ready", engine, version }
//   { type: "progress", jobId, percent, stage }
//   { type: "chunk", jobId, seq, data }
//   { type: "done", jobId, stats: { timeSec, filamentMm, layers, bytes, lines, bounds }, warnings }
//   { type: "error", jobId, code, message }
//   { type: "cancelled", jobId }

import { Engine, client, version } from './kiri/kiri-eng.js';

const ENGINE_ID = 'kiri-moto';
const CHUNK_CHARS = 256 * 1024;
const BED = { x: 270, y: 270, z: 256 };

const bridge = window.qiwiBridge;
let engine = null;
let current = null; // { jobId, cancelled }

function send(msg) {
    bridge.send(msg);
}

function progress(jobId, percent, stage) {
    if (current) current.stage = stage;
    send({ type: 'progress', jobId, percent: Math.max(0, Math.min(99, Math.round(percent))), stage });
}

function fail(jobId, code, message) {
    send({ type: 'error', jobId, code, message: String(message || code) });
}

// Os workers nascem de URLs blob com o código lido pela própria página: assim não dependem de o
// WebView interceptar requisições feitas de dentro de workers.
let workerUrls = null;
async function loadWorkerUrls() {
    if (!workerUrls) {
        const blobUrl = async rel => {
            const res = await fetch(new URL(rel, import.meta.url));
            if (!res.ok) throw new Error(`asset ${rel} indisponível (${res.status})`);
            return URL.createObjectURL(new Blob([await res.text()], { type: 'text/javascript' }));
        };
        workerUrls = { work: await blobUrl('./kiri/kiri-work.js'), pool: await blobUrl('./kiri/kiri-pool.js') };
    }
    return workerUrls;
}

async function newEngine(threaded) {
    const urls = await loadWorkerUrls();
    // Um Engine por trabalho (reinicia o worker e cria um widget novo).
    engine = new Engine({ workURL: urls.work, poolURL: urls.pool });
    // Pool de minions (vários workers, ≥ 4): suportes automáticos e desempenho dependem dele.
    engine.setController({ threaded });
    return engine;
}

/** Cópia profunda via JSON: os padrões do Kiri são objetos compartilhados e não podem vazar entre trabalhos. */
function clone(o) {
    return JSON.parse(JSON.stringify(o || {}));
}

function checkSettings(settings) {
    if (!settings || typeof settings !== 'object') throw new Error('settings ausente');
    const { device, process } = settings;
    if (!device || !process) throw new Error('device/process ausentes');
    if (!(device.bedWidth > 0 && device.bedWidth <= BED.x && device.bedDepth > 0 && device.bedDepth <= BED.y)) {
        throw new Error('mesa fora do volume da Q2');
    }
    if (!(device.maxHeight > 0 && device.maxHeight <= BED.z)) throw new Error('altura fora do volume da Q2');
    if (!Array.isArray(device.gcodePre) || !Array.isArray(device.gcodePost)) throw new Error('G-code inicial/final ausente');
}

function parseFooterStats(text, stats) {
    // Linhas que o exportador do Kiri escreve no fim: "; --- filament used: X mm ---" e "; --- print time: Ns ---".
    let m = /; --- filament used: ([0-9.]+) mm ---/.exec(text);
    if (m) stats.filamentMm = parseFloat(m[1]);
    m = /; --- print time: ([0-9]+)s ---/.exec(text);
    if (m) stats.timeSec = parseInt(m[1], 10);
}

async function slice(msg) {
    const { jobId, input, settings } = msg;
    const maxBytes = Math.max(1024, Number(msg.maxGcodeBytes) || 256 * 1024 * 1024);
    if (current) {
        fail(jobId, 'busy', 'já existe um fatiamento em andamento');
        return;
    }
    const job = current = { jobId, cancelled: false, stage: 'Lendo o modelo' };
    const warnings = [];
    // Batimento: o app derruba o trabalho se ficar muito tempo sem notícias.
    const beat = setInterval(() => send({ type: 'heartbeat', jobId, stage: job.stage }), 5000);
    try {
        checkSettings(settings);
        if (typeof input !== 'string' || !input.startsWith('/job/')) throw new Error('entrada inválida');
        progress(jobId, 1, 'Lendo o modelo');
        const res = await fetch(input);
        if (!res.ok) throw new Error(`modelo indisponível (${res.status})`);
        const buf = await res.arrayBuffer();
        if (job.cancelled) return;

        // Pool de minions SEMPRE: além de exigido pelos suportes automáticos, o caminho de worker
        // único do Kiri é patológico com vários objetos (cube_gears do 3MF Consortium: >500 s sem
        // pool, 16 s com pool, no mesmo desktop).
        const threaded = true;
        const eng = await newEngine(threaded);
        eng.setMode('FDM');
        eng.setDevice(clone(settings.device));
        eng.setProcess(clone(settings.process));
        eng.setController({ threaded });
        eng.setListener(ev => onEngineEvent(jobId, ev));
        await eng.parse(buf);
        if (job.cancelled) return;

        // Apoia o modelo na mesa (z mínimo = 0) e confere o volume.
        const bb = eng.widget.getBoundingBox();
        const size = { x: bb.max.x - bb.min.x, y: bb.max.y - bb.min.y, z: bb.max.z - bb.min.z };
        if (!(size.x > 0 && size.y > 0 && size.z > 0)) throw Object.assign(new Error('modelo vazio ou plano'), { code: 'empty_model' });
        const margin = 2 * ((settings.process.outputBrimCount || 0) * 0.45 + (settings.process.outputBrimOffset || 0)) + 4;
        if (size.x + margin > settings.device.bedWidth || size.y + margin > settings.device.bedDepth || size.z > settings.device.maxHeight) {
            throw Object.assign(new Error(`modelo (${size.x.toFixed(1)} × ${size.y.toFixed(1)} × ${size.z.toFixed(1)} mm) não cabe na mesa da Q2`), { code: 'too_big' });
        }
        eng.setTopOffset(0);

        progress(jobId, 5, 'Fatiando camadas');
        await eng.slice();
        if (job.cancelled) return;
        progress(jobId, 60, 'Gerando caminhos');
        await eng.prepare();
        if (job.cancelled) return;
        progress(jobId, 85, 'Escrevendo G-code');
        const stats = await exportStreaming(eng, job, maxBytes);
        if (job.cancelled) return;
        stats.bounds = { x: size.x, y: size.y, z: size.z };
        if (stats.layers === 0) throw Object.assign(new Error('nenhuma camada gerada'), { code: 'no_layers' });
        send({ type: 'done', jobId, stats, warnings });
    } catch (e) {
        if (!job.cancelled) {
            bridge.log('error', `slice: ${e && (e.stack || e.message) || e}`);
            fail(jobId, e && e.code || 'slice_failed', e && e.message || e);
        }
    } finally {
        clearInterval(beat);
        if (job.cancelled) send({ type: 'cancelled', jobId });
        if (current === job) current = null;
    }
}

function onEngineEvent(jobId, ev) {
    if (!ev) return;
    if (ev.slice && typeof ev.slice.update === 'number') progress(jobId, 5 + ev.slice.update * 55, 'Fatiando camadas');
    if (ev.prepare && ev.prepare.update !== undefined && typeof ev.prepare.update === 'number') {
        progress(jobId, 60 + ev.prepare.update * 25, 'Gerando caminhos');
    }
}

function exportStreaming(eng, job, maxBytes) {
    return new Promise((resolve, reject) => {
        const stats = { timeSec: null, filamentMm: null, layers: 0, bytes: 0, lines: 0 };
        let pending = [];
        let pendingChars = 0;
        let seq = 0;
        let tail = '';
        let aborted = false;
        const flush = () => {
            if (!pendingChars) return;
            send({ type: 'chunk', jobId: job.jobId, seq: seq++, data: pending.join('') });
            pending = [];
            pendingChars = 0;
        };
        client.export(eng.settings, segment => {
            if (aborted || job.cancelled || typeof segment !== 'string') return;
            const text = segment + '\n';
            stats.bytes += text.length;
            if (stats.bytes > maxBytes) {
                aborted = true;
                client.restart();
                reject(Object.assign(new Error('G-code maior que o limite do aparelho'), { code: 'too_large' }));
                return;
            }
            for (let i = text.indexOf('\n'); i >= 0; i = text.indexOf('\n', i + 1)) stats.lines++;
            const layerHits = text.match(/^;LAYER_CHANGE$/gm);
            if (layerHits) stats.layers += layerHits.length;
            tail = (tail + text).slice(-512);
            if (text.includes('; --- ')) parseFooterStats(text, stats);
            pending.push(text);
            pendingChars += text.length;
            if (pendingChars >= CHUNK_CHARS) flush();
        }, (output, error) => {
            if (aborted) return;
            if (error) { reject(new Error(String(error))); return; }
            parseFooterStats(tail, stats);
            flush();
            resolve(stats);
        });
    });
}

function onPortMessage(ev) {
    let msg;
    try {
        msg = JSON.parse(ev.data);
    } catch (e) {
        return;
    }
    if (!msg || typeof msg.type !== 'string') return;
    if (msg.type === 'slice') {
        slice(msg);
    } else if (msg.type === 'cancel') {
        if (current && current.jobId === msg.jobId) {
            current.cancelled = true;
            // Reinicia o worker: interrompe slice/prepare/export em andamento.
            try { client.restart(); } catch (e) { /* worker já parado */ }
        }
    }
}

bridge.setHandler(onPortMessage);
send({ type: 'ready', engine: ENGINE_ID, version });
