/*
 * QIWI Maker — "Capturar mapa de download": descreve a ESTRUTURA da página de modelo aberta (qualquer site) para
 * ajustar as estratégias de download sem automação. Coleta SÓ estrutura: nada de cookies, storage, valores dos
 * dados da página (só nomes de chaves e tipos), nem query de URLs. O Kotlin (DownloadMap.sanitize) limpa de novo
 * e o usuário vê tudo antes de copiar.
 */
(function () {
  'use strict';
  function clean(t, max) { return String(t == null ? '' : t).replace(/\s+/g, ' ').trim().slice(0, max || 80); }
  function visible(el) { try { var r = el.getBoundingClientRect(); return r.width > 2 && r.height > 2; } catch (e) { return false; } }
  function cls(el) { return clean(typeof el.className === 'string' ? el.className : (el.getAttribute && el.getAttribute('class')) || '', 160); }
  var DL = /(download|baixar|descargar|3mf|\bstl\b|\bobj\b|step|\bcad\b|zip|g-?code|bambu|orca|studio|handy|slice|fatiar|imprimir|print|arquivo|archivo|files?\b|perfi|profile|abrir|open in)/i;

  // 1) Clicáveis da área de download (inclui <div>/<span> com cursor:pointer e a "seta" vizinha).
  var nodes = document.querySelectorAll('button, a, [role="button"], [role="menuitem"], [role="option"], [role="tab"], li, div, span');
  var anchors = [], out = [], seen = [];
  for (var i = 0; i < nodes.length && i < 8000; i++) {
    var el = nodes[i];
    if (!visible(el)) continue;
    var tag = el.tagName;
    var pointer = false;
    if (tag === 'DIV' || tag === 'SPAN') {
      if (el.children.length > 4) continue;
      try { pointer = getComputedStyle(el).cursor === 'pointer'; } catch (e) {}
      if (!pointer) continue;
    }
    var label = clean((el.getAttribute('aria-label') || '') + ' ' + (el.innerText || ''), 80);
    if (DL.test(label) || DL.test(el.getAttribute('title') || '')) anchors.push(el);
  }
  function add(el, why) {
    if (seen.indexOf(el) >= 0 || out.length >= 80) return;
    seen.push(el);
    out.push({
      tag: el.tagName.toLowerCase(), text: clean(el.innerText, 60), cls: cls(el), aria: clean(el.getAttribute('aria-label'), 60),
      role: clean(el.getAttribute('role'), 20), haspopup: clean(el.getAttribute('aria-haspopup'), 10), why: why,
      parentCls: el.parentElement ? cls(el.parentElement) : ''
    });
  }
  anchors.forEach(function (a) {
    add(a, 'label');
    var p = a.parentElement;
    if (p) for (var s = 0; s < p.children.length && s < 6; s++) if (p.children[s] !== a && visible(p.children[s])) add(p.children[s], 'sibling');
  });

  // 2) Links com extensão de arquivo: só host + extensão.
  var links = [], lk = {};
  var as = document.querySelectorAll('a[href]');
  for (var j = 0; j < as.length && j < 3000; j++) {
    try {
      var u = new URL(as[j].getAttribute('href'), location.href);
      var m = /\.(3mf|stl|obj|step|stp|zip|gcode|7z|rar)$/i.exec(u.pathname);
      if (m) { var key = u.host + '|' + m[1].toLowerCase(); if (!lk[key]) { lk[key] = 1; links.push({ host: u.host, ext: m[1].toLowerCase() }); } }
    } catch (e) {}
  }

  // 3) Esquema dos dados da página (só chaves e tipos, até 4 níveis).
  function schema(v, depth) {
    if (v === null || v === undefined) return 'null';
    if (Array.isArray(v)) return depth >= 4 ? 'array' : (v.length ? [schema(v[0], depth + 1)] : []);
    if (typeof v === 'object') {
      if (depth >= 4) return 'object';
      var o = {}, n = 0;
      for (var k in v) { if (!Object.prototype.hasOwnProperty.call(v, k)) continue; if (n++ >= 60) { o['…'] = 'more'; break; } o[k] = schema(v[k], depth + 1); }
      return o;
    }
    return typeof v;
  }
  function devalue(text) {
    var arr = JSON.parse(text), memo = {};
    var W = { Reactive: 1, ShallowReactive: 1, Ref: 1, ShallowRef: 1, EmptyRef: 1, EmptyShallowRef: 1, NuxtError: 1, Object: 1 };
    function rv(i, d) {
      if (typeof i !== 'number') return i;
      if (Object.prototype.hasOwnProperty.call(memo, i)) return memo[i];
      if (d > 12) return null;
      var v = arr[i], out = v;
      if (Array.isArray(v)) {
        if (typeof v[0] === 'string' && W[v[0]]) out = v.length > 1 ? rv(v[1], d + 1) : null;
        else if (v[0] === 'Set' || v[0] === 'Date') out = v[0] === 'Date' ? 'date' : [];
        else out = v.slice(0, 3).map(function (x) { return rv(x, d + 1); });
      } else if (v && typeof v === 'object') {
        out = {}; memo[i] = out;
        for (var k in v) if (Object.prototype.hasOwnProperty.call(v, k)) out[k] = rv(v[k], d + 1);
      }
      memo[i] = out;
      return out;
    }
    return rv(0, 0);
  }
  var data = {};
  try { var nx = document.getElementById('__NEXT_DATA__'); if (nx) data.next = schema(JSON.parse(nx.textContent), 0); } catch (e) { data.nextError = true; }
  try { var nu = document.getElementById('__NUXT_DATA__'); if (nu) data.nuxt = schema(devalue(nu.textContent), 0); } catch (e) { data.nuxtError = true; }

  // 4) Endpoints chamados pela página (fetch/XHR): só host + caminho.
  var eps = [], ek = {};
  try {
    var res = performance.getEntriesByType('resource');
    for (var r = 0; r < res.length && r < 2000; r++) {
      var t = res[r].initiatorType;
      if (t !== 'fetch' && t !== 'xmlhttprequest') continue;
      try { var uu = new URL(res[r].name); var p = uu.host + uu.pathname; if (!ek[p]) { ek[p] = 1; eps.push(p); } } catch (e) {}
    }
  } catch (e) {}

  return { v: 1, url: String(location.origin + location.pathname), clickables: out, fileLinks: links, data: data, endpoints: eps.slice(0, 120) };
})();
