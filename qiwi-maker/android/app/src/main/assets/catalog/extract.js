/*
 * QIWI Maker — extração de candidatos BRUTOS de uma página pública de catálogo.
 * Roda via evaluateJavascript num WebView oculto (sem JavascriptInterface). Não clica, não envia
 * formulários, não lê campos de senha: só observa o que o usuário veria. A validação, a deduplicação
 * e a escolha de imagem acontecem em Kotlin (CatalogExtraction.normalize).
 * Modo: window.__qiwiMode = 'feed' | 'detail'.
 */
(function () {
  'use strict';
  var MODE = window.__qiwiMode || 'feed';
  var MAX_EMBED = 1500000;
  var MAX_ANCHORS = 300;
  var out = {
    v: 1, mode: MODE, url: String(location.href), title: String(document.title || ''),
    markers: [], loginForm: false, embedded: [], anchors: [], meta: {}, gallery: [], files: [], license: null
  };
  function mark(m) { if (out.markers.indexOf(m) < 0) out.markers.push(m); }
  function visible(el) {
    try { var r = el.getBoundingClientRect(); return r.width > 2 && r.height > 2; } catch (e) { return false; }
  }
  function clean(t, max) { return String(t || '').replace(/\s+/g, ' ').trim().slice(0, max || 200); }

  // --- verificação anti-robô / login (só sinalização; o QIWI nunca tenta resolver)
  try {
    if (document.querySelector('#challenge-form, #cf-challenge-running, script[src*="/cdn-cgi/challenge-platform/"]')) mark('cf-chl');
    var frames = document.querySelectorAll('iframe[src*="recaptcha"], iframe[src*="hcaptcha"], iframe[src*="challenges.cloudflare"]');
    for (var f = 0; f < frames.length; f++) {
      var r = frames[f].getBoundingClientRect();
      if (r.width > 60 && r.height > 60) { mark('captcha-visible'); break; }
    }
    var pw = document.querySelectorAll('input[type="password"]');
    for (var p = 0; p < pw.length; p++) { if (visible(pw[p])) { out.loginForm = true; break; } }
  } catch (e) {}

  // --- JSON embutido (Next.js, Nuxt, JSON-LD)
  var embedBudget = MAX_EMBED;
  function embed(text) {
    if (!text || typeof text !== 'string') return;
    if (text.length > embedBudget) return;
    embedBudget -= text.length;
    out.embedded.push(text);
  }
  function nextContent(text) {
    // Localised MakerWorld pages can exceed MAX_EMBED with translations alone. Preserve the
    // model list/detail before applying that budget; never send session/config to the parser.
    if (!/(^|\.)makerworld\.com(?:\.cn)?$/i.test(location.hostname || '') || !text || text.length > 3 * 1024 * 1024) return text;
    try {
      var state = JSON.parse(text), pp = state && state.props && state.props.pageProps;
      if (!pp || typeof pp !== 'object' || Array.isArray(pp)) return text;
      var content = {}, omit = ['_nextI18Next', 'session', 'config', 'userAgent', 'x-nonce', 'pathname', 'abTestInfo', 'forceDisableTranslated'];
      Object.keys(pp).forEach(function (key) { if (omit.indexOf(key) < 0) content[key] = pp[key]; });
      return JSON.stringify({props: {pageProps: content}});
    } catch (e) { return text; }
  }
  try {
    var nd = document.getElementById('__NEXT_DATA__');
    if (nd) embed(nextContent(nd.textContent));
    var ld = document.querySelectorAll('script[type="application/ld+json"]');
    for (var i = 0; i < ld.length && i < 20; i++) embed(ld[i].textContent);
    var nx = document.getElementById('__NUXT_DATA__');
    if (nx) embed(nx.textContent);
    if (window.__NUXT__) { try { embed(JSON.stringify(window.__NUXT__)); } catch (e) {} }
    // Compact only the current model; large Nuxt state can exceed the global extraction budget.
    if (MODE === 'detail' && window.__NUXT__ && window.__NUXT__.data) {
      try {
        var alias = location.pathname.split('/model-detail/')[1];
        if (alias) {
          var modelInfo = window.__NUXT__.data['model-info_' + alias.split('/')[0]];
          var group = modelInfo && modelInfo.result && modelInfo.result.groupItem;
          if (group) out.embedded.unshift(JSON.stringify({qiwiModel: {id: group.id, urlAlias: group.urlAlias,
            covers: group.covers, pcCovers: group.pcCovers, model3mfList: ((group.model3mfList && group.model3mfList.length ? group.model3mfList : null) ||
              ((window.__NUXT__.data['3mf-list_' + group.id] || {}).list) || []).map(function(p) {
              return {id:p.id,name:p.name,thumbnail:p.thumbnail,plateCount:p.plateCount,printerName:p.printerName,layerHeight:p.layerHeight};
            })}}));
        }
      } catch (e) {}
    }
    ['__INITIAL_STATE__', '__APOLLO_STATE__', '__PRELOADED_STATE__'].forEach(function (k) {
      if (window[k]) { try { embed(JSON.stringify(window[k])); } catch (e) {} }
    });
  } catch (e) {}

  // --- imagens de um elemento. Carregamento preguiçoso: a URL real costuma estar em data-src,
  // data-original, srcset/data-srcset, <source> de <picture> ou background-image; src/currentSrc
  // muitas vezes é um "data:" de espera. Coleta TODAS as candidatas; o Kotlin escolhe.
  var LAZY_ATTRS = ['data-src', 'data-original', 'data-lazy-src', 'data-lazy', 'data-url', 'data-image', 'lazy-src'];
  function pushSrc(list, src, w) {
    if (!src || typeof src !== 'string') return;
    src = src.trim();
    if (!src || src.indexOf('data:') === 0 || src.indexOf('blob:') === 0) return;
    list.push({ src: src, w: w || 0 });
  }
  function pushSrcset(list, srcset) {
    if (!srcset) return;
    srcset.split(',').forEach(function (part) {
      var bits = part.trim().split(/\s+/);
      if (bits[0]) pushSrc(list, bits[0], parseInt((bits[1] || '').replace(/[wx]/, ''), 10) || 0);
    });
  }
  function bgOf(el) {
    try {
      var st = (el.getAttribute && el.getAttribute('style')) || '';
      var m = /url\(["']?([^"')]+)/.exec(st);
      if (!m) { var cs = window.getComputedStyle(el); m = /url\(["']?([^"')]+)/.exec(cs.backgroundImage || ''); }
      return m ? m[1] : null;
    } catch (e) { return null; }
  }
  function relatedModelImage(im) {
    if (MODE !== 'detail' || !im.closest) return false;
    var link = im.closest('a[href]');
    if (!link) return false;
    var destination;
    try { destination = new URL(link.getAttribute('href') || '', location.href); } catch (e) { return false; }
    // Full-size gallery photos can also have /model/ in their CDN path.
    if (destination.hostname.replace(/^www\./i, '').toLowerCase() !== location.hostname.replace(/^www\./i, '').toLowerCase()) return false;
    var pattern = /\/models\/\d+|\/model\/\d+|\/model-detail\/[A-Za-z0-9_-]+|\/thing:\d+/;
    var linked = pattern.exec(destination.pathname);
    var current = pattern.exec(location.pathname);
    return !!(linked && current && linked[0] !== current[0]);
  }
  function imgsOf(root) {
    var list = [];
    if (!root || !root.querySelectorAll) return list;
    var imgs = root.querySelectorAll('img, source');
    for (var k = 0; k < imgs.length && k < 10; k++) {
      var im = imgs[k];
      if (relatedModelImage(im)) continue;
      pushSrcset(list, im.getAttribute('srcset'));
      pushSrcset(list, im.getAttribute('data-srcset'));
      for (var a = 0; a < LAZY_ATTRS.length; a++) pushSrc(list, im.getAttribute(LAZY_ATTRS[a]), 0);
      var nat = im.naturalWidth || parseInt(im.getAttribute('width') || '0', 10) || 0;
      pushSrc(list, im.currentSrc, nat);
      pushSrc(list, im.getAttribute('src'), nat);
    }
    var bgs = root.querySelectorAll('[style*="background"], [data-bg], [data-background]');
    for (var b = 0; b < bgs.length && b < 6; b++) {
      pushSrc(list, bgOf(bgs[b]), 0);
      pushSrc(list, bgs[b].getAttribute('data-bg') || bgs[b].getAttribute('data-background'), 0);
    }
    pushSrc(list, bgOf(root), 0);
    return list;
  }

  function hintOf(el) {
    var h = '';
    for (var d = 0, n = el; n && d < 3; d++, n = n.parentElement) {
      h += ' ' + (n.getAttribute && (n.getAttribute('aria-label') || '')) + ' ' + (n.getAttribute && (n.getAttribute('title') || '')) + ' ' + (typeof n.className === 'string' ? n.className : '');
      var use = n.querySelector && n.querySelector('use');
      if (use) h += ' ' + (use.getAttribute('href') || use.getAttribute('xlink:href') || '');
      var prev = n.previousElementSibling;
      if (prev) h += ' ' + (typeof prev.className === 'string' ? prev.className : '') + ' ' + (prev.getAttribute('aria-label') || '');
    }
    return clean(h, 160).toLowerCase();
  }

  // --- feed: âncoras com padrão de URL de modelo
  var MODEL = /\/models\/\d+|\/model\/\d+|\/model-detail\/[A-Za-z0-9_-]+|\/thing:\d+/;
  if (MODE === 'feed') {
    var seen = {};
    var as = document.querySelectorAll('a[href]');
    for (var a = 0; a < as.length && a < 3000 && out.anchors.length < MAX_ANCHORS; a++) {
      var el = as[a];
      var href = el.getAttribute('href') || '';
      if (!MODEL.test(href)) continue;
      // contêiner do card: sobe até achar uma imagem
      var card = el;
      for (var up = 0; up < 4 && card.parentElement; up++) {
        if (card.querySelector && card.querySelector('img, picture, [style*="background"]')) break;
        card = card.parentElement;
      }
      var key = href + '|' + (card === el ? 'a' : 'c');
      if (seen[key]) continue;
      seen[key] = 1;
      var head = card.querySelector && card.querySelector('h1,h2,h3,h4,[class*="title"],[class*="name"]');
      var img0 = card.querySelector && card.querySelector('img[alt]');
      var title = el.getAttribute('title') || el.getAttribute('aria-label') || (head && head.textContent) || clean(el.innerText, 160) || (img0 && img0.getAttribute('alt')) || '';
      // Counter-only links (e.g. "642") must not beat the image's actual model title.
      if (!/[A-Za-z\u00c0-\uffff]/.test(title) && img0 && img0.getAttribute('alt')) title = img0.getAttribute('alt');
      var authorEl = card.querySelector && card.querySelector('a[href*="/@"], a[href*="/user/"], a[href*="/u/"], [class*="author"], [class*="creator"], [class*="user-name"], [class*="nickname"]');
      var nums = [];
      var cand = card.querySelectorAll ? card.querySelectorAll('span, div, p, em, b') : [];
      for (var c = 0; c < cand.length && c < 80 && nums.length < 6; c++) {
        var t = clean(cand[c].textContent, 20);
        if (cand[c].children.length > 2) continue;
        if (/^[\d.,\s]+[kKmM]?\+?$/.test(t) && /\d/.test(t)) nums.push({ n: t, hint: hintOf(cand[c]) });
      }
      out.anchors.push({
        href: href, title: clean(title, 200), imgs: imgsOf(card),
        author: authorEl ? clean(authorEl.textContent, 80) : null, nums: nums
      });
    }
  }

  // --- detalhe: metadados, galeria, licença, arquivos visíveis
  if (MODE === 'detail') {
    var metas = document.querySelectorAll('meta[property], meta[name]');
    for (var mi = 0; mi < metas.length && mi < 200; mi++) {
      var name = metas[mi].getAttribute('property') || metas[mi].getAttribute('name');
      if (/^(og:title|og:image|og:description|author|description)$/i.test(name)) {
        if (!out.meta[name]) out.meta[name] = clean(metas[mi].getAttribute('content'), 1000);
      }
    }
    var main = document.querySelector('main, article, [role="main"]') || document.body;
    // Public microdata reviews, scoped to the current model's Product/CreativeWork. Do not
    // promote a recommendation's review, author score or arbitrary page text to model feedback.
    try {
      var publicReviews = [];
      var reviewNodes = main.querySelectorAll('[itemprop="review"]');
      function property(root, key) {
        var element = root.querySelector('[itemprop="' + key + '"]');
        return element && (element.getAttribute('content') || element.getAttribute('datetime') || element.getAttribute('href') || element.textContent);
      }
      for (var ri = 0; ri < reviewNodes.length && publicReviews.length < 30; ri++) {
        var review = reviewNodes[ri];
        var product = review.parentElement && review.parentElement.closest('[itemscope][itemtype*="Product"], [itemscope][itemtype*="CreativeWork"], [itemscope][itemtype*="3DModel"]');
        if (!product) continue;
        var productUrl = product.getAttribute('itemid') || property(product, 'url');
        var productMatch = productUrl && MODEL.exec(String(productUrl));
        var currentMatch = MODEL.exec(location.pathname);
        if (!productMatch || !currentMatch || productMatch[0] !== currentMatch[0]) continue;
        var reviewBody = clean(property(review, 'reviewBody') || property(review, 'description'), 4000);
        var reviewPhotos = [];
        var photoNodes = review.querySelectorAll('[itemprop="image"]');
        for (var rp = 0; rp < photoNodes.length && rp < 8; rp++) {
          var photo = photoNodes[rp];
          var photoUrl = photo.getAttribute('content') || photo.getAttribute('src') || photo.getAttribute('href');
          if (photoUrl) reviewPhotos.push(photoUrl);
        }
        if (!reviewBody && !reviewPhotos.length) continue;
        var reviewAuthor = review.querySelector('[itemprop="author"]');
        publicReviews.push({reviewBody: reviewBody, image: reviewPhotos,
          author: reviewAuthor && (property(reviewAuthor, 'name') || clean(reviewAuthor.textContent, 80)),
          datePublished: property(review, 'datePublished'),
          reviewRating: {ratingValue: property(review, 'ratingValue'), bestRating: property(review, 'bestRating')}});
      }
      if (publicReviews.length) out.embedded.unshift(JSON.stringify({'@type':'CreativeWork',url:String(location.href),review:publicReviews}));
    } catch (e) {}
    var gal = imgsOf(main);
    var imgsAll = main.querySelectorAll('img');
    for (var gi = 0; gi < imgsAll.length && gi < 60; gi++) {
      var g = imgsAll[gi];
      if (relatedModelImage(g)) continue;
      var w = g.naturalWidth || parseInt(g.getAttribute('width') || '0', 10) || 0;
      pushSrc(gal, g.getAttribute('data-src') || g.getAttribute('data-original'), w);
      pushSrc(gal, g.currentSrc || g.getAttribute('src'), w);
    }
    out.gallery = gal.slice(0, 60);
    var body = clean(main.innerText, 20000);
    var lic = /(CC[- ]BY[A-Z\- ]*\s?\d?\.?\d?|CC0[^\s]*|Creative Commons[^.\n]{0,60}|Standard Digital File License|GNU [A-Z]+[^.\n]{0,20}|Public Domain)/.exec(body);
    if (lic) out.license = clean(lic[1], 80);
    var btns = document.querySelectorAll('button, a, [role="button"], li, option');
    for (var bi = 0; bi < btns.length && bi < 3000 && out.files.length < 30; bi++) {
      var lbl = clean(btns[bi].getAttribute('aria-label') || btns[bi].textContent, 120);
      if (/\.(3mf|stl)\b|download|baixar|profile|perfil|plate/i.test(lbl) && lbl.length > 2) out.files.push(lbl);
    }
  }
  return out;
})();
