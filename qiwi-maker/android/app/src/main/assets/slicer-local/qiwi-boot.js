// QIWI — inicialização síncrona da ponte (script clássico, roda antes de qualquer módulo).
// Guarda o MessagePort assim que o app o entrega, informa o app que a página está viva
// ("boot"), repassa erros de JS e só então carrega o módulo qiwi-slice.js. Se o app reenviar o
// handshake (ele tenta de novo até receber "boot"), o porto mais novo passa a valer.
(function () {
    'use strict';
    var port = null;
    var queue = [];
    var pending = [];
    var handler = null;
    var readyMsg = null;
    var moduleState = 'loading';

    function post(obj) {
        var s = JSON.stringify(obj);
        if (port) port.postMessage(s); else if (queue.length < 200) queue.push(s);
    }
    function log(level, message) {
        post({ type: 'log', level: level, message: String(message).slice(0, 500) });
    }

    window.qiwiBridge = {
        send: function (obj) {
            if (obj && obj.type === 'ready') readyMsg = obj;
            post(obj);
        },
        log: log,
        setHandler: function (h) {
            handler = h;
            moduleState = 'loaded';
            while (pending.length) h(pending.shift());
        },
    };

    window.addEventListener('message', function (ev) {
        if (ev.data !== 'qiwi-port' || !ev.ports || !ev.ports[0]) return;
        port = ev.ports[0];
        port.onmessage = function (m) { if (handler) handler(m); else pending.push(m); };
        if (port.start) port.start();
        post({ type: 'boot', module: moduleState, ua: navigator.userAgent });
        while (queue.length) port.postMessage(queue.shift());
        if (readyMsg) post(readyMsg); // reconexão: o app pode ter perdido o "ready"
    });

    window.addEventListener('error', function (e) {
        log('error', (e.message || 'erro') + ' @ ' + (e.filename || '?') + ':' + (e.lineno || 0));
    });
    window.addEventListener('unhandledrejection', function (e) {
        var r = e.reason;
        log('error', 'promessa rejeitada: ' + (r && (r.stack || r.message) || r));
    });

    var s = document.createElement('script');
    s.type = 'module';
    s.src = './qiwi-slice.js';
    s.onerror = function () {
        moduleState = 'failed';
        post({ type: 'error', jobId: null, code: 'boot_failed', message: 'não carregou qiwi-slice.js (MIME, CSP ou import inválido)' });
    };
    document.head.appendChild(s);
})();
