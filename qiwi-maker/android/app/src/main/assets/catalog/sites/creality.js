/*
 * QIWI Maker — estratégia de download da Creality Cloud (www.crealitycloud.com/model-detail/<slug|id>).
 * Mapa completo: docs/integration/creality-cloud-download-map.md. Resumo:
 *   - a página é Nuxt 3; o id do modelo (24 hex) está no __NUXT_DATA__ (chaves "model-info_<slug>" e
 *     "3mf-list_<id>"); a URL pode trazer o slug (urlAlias) ou o próprio id;
 *   - LISTAR é público: POST /api/cxy/v3/model/fileListPage {modelId,page,pageSize} (arquivos do modelo:
 *     .stl/.3mf/.obj/.step...) e POST /api/cxy/v3/model/3mfList {modelGroupId,page,pageSize,filterType:0}
 *     (perfis de impressão = projetos 3MF do Creality Print);
 *   - GERAR O LINK exige login (sem token a API responde {"code":4,"msg":"Invalid Token"}):
 *     arquivo do modelo → POST /api/cxy/v3/model/memberDownload {modelId,trailType:2,fileIds:[id]}
 *       → result.downloadUrls[{fileId,url}];  perfil 3MF → POST /api/cxy/v3/model/3mfDownload {id}
 *       → result.downloadUrl. O site baixa os arquivos do modelo com fetch() num Web Worker e salva um
 *       blob: (o DownloadListener do WebView não recebe URL https), por isso chamamos a MESMA API.
 *   - o token é o cookie "model_token" (+ "model_user_id") que o próprio site manda nos cabeçalhos
 *     __CXY_TOKEN_/__CXY_UID_. Ele nunca sai desta página: só vai para a API do mesmo site.
 *
 *   window.__qiwiDlAction = 'cr-list'  → começa (uma vez) a coletar a lista; devolve o estado
 *                           'cr-link'  → começa a pedir o link do alvo __qiwiDlIndex (índice de targets)
 *                           'cr-poll'  → só devolve o estado
 *                           'cr-click' → plano B: fecha o aviso "abrir no app" e toca "Download 3MF"
 * Devolve sempre um objeto pequeno (sem token). Não preenche formulários, não compra nada.
 */
(function () {
  'use strict';
  var ACTION = String(window.__qiwiDlAction || 'cr-poll');
  var INDEX = parseInt(String(window.__qiwiDlIndex).replace(/[^0-9]/g, '') || '0', 10);
  var API = '/api/cxy/v3/model/';
  var S = window.__qiwiCr;
  if (!S || S.href !== String(location.href)) {
    S = window.__qiwiCr = { v: 1, href: String(location.href), list: { status: 'idle' }, link: { status: 'idle' } };
  }

  function cookie(name) {
    var parts = String(document.cookie || '').split(';');
    for (var i = 0; i < parts.length; i++) {
      var kv = parts[i].split('=');
      if (kv[0].trim() === name) return decodeURIComponent(kv.slice(1).join('=').trim());
    }
    return '';
  }
  function loggedIn() { return cookie('model_token').length > 0; }
  function headers() {
    var h = { 'content-type': 'application/json', '__CXY_APP_ID_': 'cxy-gen2', '__CXY_PLATFORM_': '2', '__CXY_OS_LANG_': '0' };
    var tok = cookie('model_token');
    if (tok) { h['__CXY_TOKEN_'] = tok; h['__CXY_UID_'] = cookie('model_user_id'); }
    return h;
  }
  function api(path, body) {
    return fetch(API + path, { method: 'POST', credentials: 'include', headers: headers(), body: JSON.stringify(body) })
      .then(function (r) { return r.json(); });
  }

  // --- id do modelo e flags (preço) a partir do __NUXT_DATA__ (formato "devalue": array de referências)
  function devalue(text) {
    var arr = JSON.parse(text), memo = {};
    var WRAP = { Reactive: 1, ShallowReactive: 1, Ref: 1, ShallowRef: 1, EmptyRef: 1, EmptyShallowRef: 1, NuxtError: 1, Object: 1 };
    function rv(i, depth) {
      if (typeof i !== 'number') return i;
      if (Object.prototype.hasOwnProperty.call(memo, i)) return memo[i];
      if (depth > 80) return null;
      var v = arr[i], out = v;
      if (Array.isArray(v)) {
        if (typeof v[0] === 'string' && WRAP[v[0]]) out = v.length > 1 ? rv(v[1], depth + 1) : null;
        else if (v[0] === 'Set') out = v.slice(1).map(function (x) { return rv(x, depth + 1); });
        else if (v[0] === 'Date') out = v[1];
        else out = v.map(function (x) { return rv(x, depth + 1); });
      } else if (v && typeof v === 'object') {
        out = {};
        memo[i] = out;
        for (var k in v) if (Object.prototype.hasOwnProperty.call(v, k)) out[k] = rv(v[k], depth + 1);
      }
      memo[i] = out;
      return out;
    }
    return rv(0, 0);
  }
  function slugOfUrl() {
    var m = /\/model-detail\/([^/?#]+)/.exec(location.pathname);
    return m ? decodeURIComponent(m[1]) : null;
  }
  function fromNuxtText(text, slug) {
    var res = { id: null, group: null };
    if (!text) return res;
    try {
      var root = devalue(text), data = (root && root.data) || {};
      var info = slug ? data['model-info_' + slug] : null;
      var g = info && info.result && info.result.groupItem;
      if (g && /^[0-9a-f]{24}$/.test(String(g.id))) { res.id = String(g.id); res.group = g; return res; }
      // Página aberta pelo id: a chave "3mf-list_<id>" confirma.
      for (var k in data) {
        var m = /^3mf-list_([0-9a-f]{24})$/.exec(k);
        if (m && (!slug || slug === m[1])) res.id = m[1];
      }
    } catch (e) {}
    return res;
  }
  function nuxtFromDom() {
    var el = document.getElementById('__NUXT_DATA__');
    return el ? el.textContent : '';
  }
  function nuxtFromHtml(html) {
    var m = /<script[^>]*id="__NUXT_DATA__"[^>]*>([\s\S]*?)<\/script>/.exec(html || '');
    return m ? m[1] : '';
  }
  function pick(o, keys) {
    var out = {};
    if (!o) return out;
    keys.forEach(function (k) { if (o[k] !== undefined && o[k] !== null && typeof o[k] !== 'object') out[k] = o[k]; });
    return out;
  }
  function modelRef() {
    var slug = slugOfUrl();
    if (!slug) return Promise.resolve(null);
    var hexInUrl = /^[0-9a-f]{24}$/.test(slug) ? slug : null;
    var r = fromNuxtText(nuxtFromDom(), slug);
    if (r.id && (r.group || hexInUrl === null || r.id === hexInUrl)) return Promise.resolve({ id: r.id, group: r.group, slug: slug });
    if (hexInUrl && !r.group) {
      // Pelo id na URL já dá para listar; as flags de preço vêm do HTML do servidor quando possível.
      return fetch(location.href, { credentials: 'include' }).then(function (x) { return x.text(); })
        .then(function (h) { var q = fromNuxtText(nuxtFromHtml(h), slug); return { id: hexInUrl, group: q.group, slug: slug }; })
        .catch(function () { return { id: hexInUrl, group: null, slug: slug }; });
    }
    // Navegação SPA (dados do servidor de outra página): busca o HTML desta URL.
    return fetch(location.href, { credentials: 'include' }).then(function (x) { return x.text(); })
      .then(function (h) { var q = fromNuxtText(nuxtFromHtml(h), slug); return q.id ? { id: q.id, group: q.group, slug: slug } : null; });
  }

  function startList() {
    if (S.list.status === 'pending' || S.list.status === 'done') return;
    S.list = { status: 'pending', t: Date.now() };
    modelRef().then(function (ref) {
      if (!ref) { S.list = { status: 'error', reason: 'no-model' }; return; }
      return Promise.all([
        api('fileListPage', { modelId: ref.id, page: 1, pageSize: 100 }).catch(function () { return null; }),
        api('3mfList', { modelGroupId: ref.id, page: 1, pageSize: 30, filterType: 0 }).catch(function () { return null; })
      ]).then(function (res) {
        var files = (res[0] && res[0].code === 0 && res[0].result && res[0].result.list) || [];
        var profs = (res[1] && res[1].code === 0 && res[1].result && res[1].result.list) || [];
        S.list = {
          status: 'done',
          modelId: ref.id,
          group: pick(ref.group, ['groupName', 'isPay', 'totalPrice', 'promoPrice', 'isPurchased', 'isVip', 'isExclusive', 'isCommercial', 'pricingMethod', 'license', 'downloadZip']),
          files: files.slice(0, 100).map(function (f) {
            return pick(f, ['id', 'fileName', 'fileFormat', 'fileSize', 'isPay', 'price', 'isPurchased', 'folderName', 'isBroken']);
          }),
          profiles: profs.slice(0, 30).map(function (p) {
            var o = pick(p, ['id', 'secondName', 'name', 'size', 'printerName', 'isAuth', 'score', 'downloadCount', 'plateCount', 'isModelBasedPrice']);
            return o;
          }),
          listCodes: [res[0] && res[0].code, res[1] && res[1].code]
        };
      });
    }).catch(function (e) { S.list = { status: 'error', reason: String(e && e.message || e).slice(0, 120) }; });
  }

  // Alvos na MESMA ordem em que o Kotlin os numera: arquivos do modelo e depois perfis 3MF.
  function target(k) {
    var L = S.list;
    if (L.status !== 'done') return null;
    if (k < L.files.length) return { type: 'file', id: L.files[k].id };
    var p = L.profiles[k - L.files.length];
    return p ? { type: 'profile', id: p.id } : null;
  }

  function startLink(k) {
    var t = target(k);
    if (!t) { S.link = { status: 'error', k: k, reason: 'no-target' }; return; }
    if (S.link.k === k && (S.link.status === 'pending' || S.link.status === 'done')) return;
    if (!loggedIn()) { S.link = { status: 'done', k: k, code: 4, msg: 'login' }; return; }
    S.link = { status: 'pending', k: k };
    var call = t.type === 'profile'
      ? api('3mfDownload', { id: t.id }).then(function (r) {
          return { code: r.code, msg: r.msg, url: r.result && r.result.downloadUrl };
        })
      : api('memberDownload', { modelId: S.list.modelId, trailType: 2, fileIds: [t.id] }).then(function (r) {
          var urls = (r.result && r.result.downloadUrls) || [], url = null;
          for (var i = 0; i < urls.length; i++) if (urls[i] && urls[i].fileId === t.id) url = urls[i].url;
          if (!url && urls.length === 1) url = urls[0].url;
          return { code: r.code, msg: r.msg, url: url };
        });
    call.then(function (x) {
      S.link = { status: 'done', k: k, code: x.code, msg: String(x.msg || '').slice(0, 160), url: typeof x.url === 'string' ? x.url : null };
    }).catch(function (e) { S.link = { status: 'error', k: k, reason: String(e && e.message || e).slice(0, 120) }; });
  }

  function clickDownload() {
    // Aviso de celular "Get the full experience / Open in Creality Cloud": fecha pelo "Cancel".
    var close = document.querySelector('.open-app .close');
    if (close) { try { close.click(); } catch (e) {} }
    var btn = document.querySelector('.action-btn-box .operate-box') || document.querySelector('.all-operate-btn .operate-box');
    if (!btn) return { ok: false };
    try { btn.scrollIntoView({ block: 'center' }); } catch (e) {}
    btn.click();
    return { ok: true, label: String(btn.innerText || '').trim().slice(0, 60) };
  }

  var clicked = null;
  if (ACTION === 'cr-list') startList();
  else if (ACTION === 'cr-link') startLink(INDEX);
  else if (ACTION === 'cr-click') clicked = clickDownload();

  return {
    v: 1, site: 'creality', url: String(location.href), title: String(document.title || ''),
    loggedIn: loggedIn(), ua: String(navigator.userAgent || ''), list: S.list, link: S.link, clicked: clicked
  };
})();
