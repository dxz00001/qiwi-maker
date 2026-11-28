/*
 * QIWI Maker — estratégia de download do MakerWorld (makerworld.com/<idioma>/models/<designId>[-slug][#profileId-<id>]).
 * NÃO mapeado com automação (proteção anti-robô): baseado no que é público e nos prints do usuário (pt-BR).
 * Cada passo é defensivo; o que falhar cai no passo seguinte e, por fim, no fluxo genérico do download.js.
 *   (a) dados da página: __NEXT_DATA__ → props.pageProps.design (id, instances = perfis "Arquivos de Impressão",
 *       arquivos do modelo STL/OBJ/STEP quando houver). Só seguem para o Kotlin campos neutros e booleanos
 *       (nada de nomes de usuário, uid, e-mail ou token).
 *   (b) link pela API que a página usa, chamada daqui (fetch relativo, credentials:'include'):
 *       3MF do perfil:      GET /api/v1/design-service/instance/<instanceId>/f3mf?type=download
 *       arquivos do modelo:  GET /api/v1/design-service/design/<designId>/model?type=download (suposição)
 *       resposta lida com cuidado: url | downloadUrl | data.url | data.downloadUrl | result.url.
 *   (c) clique: seta do botão dividido ("Aberto em Bambu Handy"/"Open in Bambu Studio") → "Baixar 3MF" ou
 *       "Baixar arquivos STL/CAD"; aceita <div>/<span>; fecha avisos "abrir no app".
 *
 *   window.__qiwiDlAction = 'mw-list' | 'mw-link' (índice em __qiwiDlIndex) | 'mw-poll'
 *                         | 'mw-open-menu' | 'mw-pick-3mf' | 'mw-pick-stl'
 */
(function () {
  'use strict';
  var ACTION = String(window.__qiwiDlAction || 'mw-poll');
  var INDEX = parseInt(String(window.__qiwiDlIndex).replace(/[^0-9]/g, '') || '0', 10);
  var S = window.__qiwiMw;
  if (!S || S.href !== String(location.href).split('#')[0]) {
    S = window.__qiwiMw = { v: 1, href: String(location.href).split('#')[0], list: { status: 'idle' }, link: { status: 'idle' } };
  }
  var MODEL_EXT = /\.(3mf|stl|obj|step|stp|zip|igs|iges|f3d|scad|gcode)$/i;

  function clean(t, max) { return String(t == null ? '' : t).replace(/\s+/g, ' ').trim().slice(0, max || 120); }
  function num(o, keys) {
    for (var i = 0; i < keys.length; i++) { var v = o && o[keys[i]]; if (typeof v === 'number' && isFinite(v)) return v; if (typeof v === 'string' && /^\d+(\.\d+)?$/.test(v)) return parseFloat(v); }
    return null;
  }
  function str(o, keys) {
    for (var i = 0; i < keys.length; i++) { var v = o && o[keys[i]]; if (typeof v === 'string' && v.trim()) return v; if (typeof v === 'number') return String(v); }
    return null;
  }
  function designIdOfUrl() {
    var m = /\/models\/(\d+)/.exec(location.pathname);
    return m ? m[1] : null;
  }
  function wantedProfile() {
    var m = /profileId-(\d+)/.exec(location.hash || '');
    return m ? m[1] : null;
  }
  function nextFromDom() {
    var el = document.getElementById('__NEXT_DATA__');
    if (el) { try { return JSON.parse(el.textContent); } catch (e) {} }
    return null;
  }
  function nextFromHtml(html) {
    var m = /<script[^>]*id="__NEXT_DATA__"[^>]*>([\s\S]*?)<\/script>/.exec(html || '');
    if (!m) return null;
    try { return JSON.parse(m[1]); } catch (e) { return null; }
  }
  function designOf(nd) {
    var pp = nd && nd.props && nd.props.pageProps;
    if (!pp) return null;
    return pp.design || (pp.data && pp.data.design) || pp.designInfo || null;
  }
  function uidOf(o) { return o ? str(o, ['uid', 'id', 'userId']) : null; }

  // Arquivos do modelo: procura arrays cujos itens tenham nome com extensão de modelo (formato não documentado).
  function findModelFiles(design) {
    var out = [], seen = 0;
    function walk(o, depth) {
      if (!o || typeof o !== 'object' || depth > 5 || seen > 4000) return;
      seen++;
      if (Array.isArray(o)) {
        var hits = o.filter(function (it) { var n = it && typeof it === 'object' && str(it, ['name', 'fileName', 'modelName', 'file_name', 'filename']); return n && MODEL_EXT.test(n); });
        if (hits.length && hits.length >= o.length / 2) {
          hits.forEach(function (it) {
            var n = str(it, ['name', 'fileName', 'modelName', 'file_name', 'filename']);
            out.push({ name: clean(n, 120), size: num(it, ['size', 'fileSize', 'modelSize', 'file_size']), id: str(it, ['id', 'fileId', 'modelId']) });
          });
          return;
        }
        for (var i = 0; i < o.length && i < 200; i++) walk(o[i], depth + 1);
        return;
      }
      for (var k in o) {
        if (!Object.prototype.hasOwnProperty.call(o, k) || k === 'instances' || /comment|creator|user|author/i.test(k)) continue;
        walk(o[k], depth + 1);
      }
    }
    walk(design, 0);
    var uniq = {};
    return out.filter(function (f) { var key = f.name + '|' + f.size; if (uniq[key]) return false; uniq[key] = 1; return true; }).slice(0, 60);
  }

  function summarize(design) {
    var authorUid = uidOf(design.designCreator || design.creator || design.user);
    var wanted = wantedProfile();
    var inst = (design.instances || design.profiles || []).slice(0, 40).map(function (it) {
      var info = (it.extention && it.extention.modelInfo) || {};
      var compat = info.compatibility || it.compatibility || {};
      var plateEstimates = Array.isArray(info.plates) && info.plates.length <= 200 ? info.plates.map(function (plate) {
        if (!plate || typeof plate !== 'object') return null;
        return { prediction: num(plate, ['prediction']), weight: num(plate, ['weight']),
          filaments: Array.isArray(plate.filaments) && plate.filaments.length <= 64 ? plate.filaments.map(function (f) {
            return { usedG: num(f, ['usedG']) };
          }) : null };
      }) : null;
      var printers = [str(compat, ['devProductName', 'devModelName'])];
      ((it.extention && it.extention.modelInfo && it.extention.modelInfo.otherCompatibility) || []).forEach(function (c) { printers.push(str(c, ['devProductName', 'devModelName'])); });
      var creator = uidOf(it.instanceCreator || it.creator);
      return {
        id: str(it, ['id', 'instanceId']),
        profileId: str(it, ['profileId']),
        prediction: num(it, ['prediction']),
        weight: num(it, ['weight']),
        plateEstimates: plateEstimates,
        title: clean(str(it, ['title', 'name']), 100),
        printers: printers.filter(Boolean).slice(0, 8).map(function (p) { return clean(p, 40); }),
        rating: num(it, ['score', 'ratingScore', 'rating', 'averageScore', 'avgScore']),
        ratings: num(it, ['ratingCount', 'scoreCount', 'commentCount']),
        downloads: num(it, ['downloadCount', 'download_count', 'downloads']),
        prints: num(it, ['printCount', 'print_count']),
        byAuthor: !!(authorUid && creator && authorUid === creator),
        isDefault: it.isDefault === true || (wanted != null && String(it.profileId) === wanted),
        paid: !!(it.isPay || it.needPay || (typeof it.price === 'number' && it.price > 0))
      };
    }).filter(function (x) { return x.id; });
    return {
      status: 'done',
      designId: str(design, ['id', 'designId']),
      title: clean(str(design, ['title', 'name']), 120),
      paid: !!(design.isPay || design.needPay || design.isExclusive && design.isPay || (typeof design.price === 'number' && design.price > 0)),
      instances: inst,
      files: findModelFiles(design)
    };
  }

  function startList() {
    if (S.list.status === 'pending' || S.list.status === 'done') return;
    var want = designIdOfUrl();
    if (!want) { S.list = { status: 'error', reason: 'no-model' }; return; }
    var d = designOf(nextFromDom());
    if (d && String(str(d, ['id', 'designId'])) === want) { S.list = summarize(d); return; }
    // Navegação no cliente: o __NEXT_DATA__ é da primeira página. Busca o HTML desta URL.
    S.list = { status: 'pending' };
    fetch(location.pathname, { credentials: 'include' }).then(function (r) { return r.text(); }).then(function (h) {
      var d2 = designOf(nextFromHtml(h));
      S.list = d2 ? summarize(d2) : { status: 'error', reason: 'no-next-data' };
    }).catch(function (e) { S.list = { status: 'error', reason: clean(e && e.message || e, 80) }; });
  }

  function urlIn(j) {
    if (!j || typeof j !== 'object') return null;
    var c = [j.url, j.downloadUrl, j.download_url, j.data && j.data.url, j.data && j.data.downloadUrl, j.result && j.result.url, j.result && j.result.downloadUrl];
    for (var i = 0; i < c.length; i++) if (typeof c[i] === 'string' && /^https:\/\//i.test(c[i])) return c[i];
    return null;
  }
  function nameIn(j) { return j && typeof j === 'object' ? clean(j.name || j.fileName || (j.data && j.data.name) || '', 120) : ''; }

  // Alvos na ordem do Kotlin: perfis (instances) e depois o pacote de arquivos do modelo (índice = instances.length).
  function startLink(k) {
    var L = S.list;
    if (L.status !== 'done') { S.link = { status: 'error', k: k, reason: 'no-list' }; return; }
    if (S.link.k === k && (S.link.status === 'pending' || S.link.status === 'done')) return;
    var path;
    if (k < L.instances.length) path = '/api/v1/design-service/instance/' + encodeURIComponent(L.instances[k].id) + '/f3mf?type=download';
    else path = '/api/v1/design-service/design/' + encodeURIComponent(L.designId) + '/model?type=download';
    S.link = { status: 'pending', k: k };
    fetch(path, { credentials: 'include', headers: { accept: 'application/json' } }).then(function (r) {
      return r.text().then(function (t) {
        var j = null; try { j = JSON.parse(t); } catch (e) {}
        var code = j && (j.code !== undefined ? j.code : j.errorCode);
        S.link = {
          status: 'done', k: k, http: r.status, code: code == null ? null : String(code).slice(0, 20),
          msg: clean(j && (j.error || j.message || j.msg), 120), url: urlIn(j), name: nameIn(j)
        };
      });
    }).catch(function (e) { S.link = { status: 'error', k: k, reason: clean(e && e.message || e, 80) }; });
  }

  // ---- clique (plano c)
  function visible(el) { try { var r = el.getBoundingClientRect(); return r.width > 2 && r.height > 2; } catch (e) { return false; } }
  function label(el) { return clean((el.getAttribute('aria-label') || '') + ' ' + (el.innerText || el.textContent || ''), 80); }
  function closePromos() {
    var nodes = document.querySelectorAll('[role="dialog"], [class*="modal"], [class*="Modal"], [class*="drawer"], [class*="Drawer"]');
    for (var i = 0; i < nodes.length && i < 30; i++) {
      var n = nodes[i];
      if (!visible(n)) continue;
      var t = clean(n.innerText, 300);
      if (!/(abrir no app|abra no app|open in app|get the app|baixe o app|download the app|bambu handy app|usar o app|continuar no navegador|continue in browser)/i.test(t)) continue;
      var btns = n.querySelectorAll('button, a, [role="button"], div, span');
      for (var b = 0; b < btns.length; b++) {
        var l = label(btns[b]);
        if (/^(cancelar|cancel|agora não|not now|fechar|close|continuar no navegador|continue in browser|×|x)$/i.test(l) || /close/i.test(String(btns[b].getAttribute('class') || '') + (btns[b].getAttribute('aria-label') || ''))) {
          try { btns[b].click(); } catch (e) {}
          break;
        }
      }
    }
  }
  function clickables() {
    var all = document.querySelectorAll('button, a, [role="button"], [role="menuitem"], [role="option"], li, div, span');
    var out = [];
    for (var i = 0; i < all.length && i < 8000; i++) {
      var el = all[i];
      if (!visible(el)) continue;
      var tag = el.tagName;
      if ((tag === 'DIV' || tag === 'SPAN') && el.children.length > 3) continue;
      if ((tag === 'DIV' || tag === 'SPAN') && !(el.onclick || /pointer/.test(getComputedStyle(el).cursor))) continue;
      out.push(el);
    }
    return out;
  }
  // O menor elemento clicável cujo texto bate (evita clicar no contêiner inteiro).
  function find(re) {
    var best = null, len = 1e9, c = clickables();
    for (var i = 0; i < c.length; i++) {
      var l = label(c[i]);
      if (re.test(l) && l.length <= len) { best = c[i]; len = l.length; } // empate: o mais interno (vem depois)
    }
    return best;
  }
  var SPLIT = /(aberto em bambu|abrir no bambu|open in bambu|abrir en bambu|bambu handy|bambu studio)/i;
  function openMenu() {
    closePromos();
    var main = find(SPLIT);
    if (!main) return { ok: false, why: 'no-split' };
    var box = main.parentElement, arrow = null;
    for (var up = 0; up < 3 && box && !arrow; up++, box = box.parentElement) {
      var kids = box.querySelectorAll('button, [role="button"], div, span, i, svg');
      for (var i = 0; i < kids.length; i++) {
        var k = kids[i];
        if (k === main || main.contains(k) || k.contains(main) || !visible(k)) continue;
        var cl = String(k.getAttribute('class') || '') + ' ' + (k.getAttribute('aria-label') || '') + ' ' + (k.getAttribute('aria-haspopup') || '');
        if (/arrow|drop|caret|more|expand|menu|true/i.test(cl) || (k.tagName === 'BUTTON' && clean(k.innerText).length === 0)) { arrow = k.closest('button, [role="button"]') || k; break; }
      }
    }
    if (!arrow) return { ok: false, why: 'no-arrow' };
    try { arrow.scrollIntoView({ block: 'center' }); } catch (e) {}
    arrow.click();
    return { ok: true };
  }
  function pick(re) {
    closePromos();
    var el = find(re);
    if (!el) return { ok: false, why: 'no-item' };
    try { el.scrollIntoView({ block: 'center' }); } catch (e) {}
    el.click();
    return { ok: true, label: label(el) };
  }

  var clicked = null;
  if (ACTION === 'mw-list') startList();
  else if (ACTION === 'mw-link') startLink(INDEX);
  else if (ACTION === 'mw-open-menu') clicked = openMenu();
  else if (ACTION === 'mw-pick-3mf') clicked = pick(/^(baixar|download|descargar) 3mf$/i);
  else if (ACTION === 'mw-pick-stl') clicked = pick(/^(baixar|download|descargar) (arquivos |files |archivos )?(stl|stl\/cad|cad)/i);

  var loginVisible = false;
  var heads = document.querySelectorAll('header button, header a, header [role="button"], nav button, nav a');
  for (var h = 0; h < heads.length && h < 300 && !loginVisible; h++) {
    if (visible(heads[h]) && /^(conecte-se|entrar|log ?in|sign ?in|iniciar sesión)$/i.test(label(heads[h]))) loginVisible = true;
  }
  return {
    v: 1, site: 'makerworld', url: String(location.href).split('#')[0], ua: String(navigator.userAgent || ''),
    loginVisible: loginVisible, list: S.list, link: S.link, clicked: clicked
  };
})();
