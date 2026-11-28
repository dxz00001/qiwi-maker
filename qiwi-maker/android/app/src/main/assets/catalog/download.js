/*
 * QIWI Maker: localiza botões de download na página do modelo e, quando pedido, aciona UM deles com
 * clique sintético, sempre depois que o usuário tocou "Imprimir na Q2".
 *   window.__qiwiDlAction = 'list' | 'click' | 'menu' | 'profile'
 *   window.__qiwiDlIndex  = índice devolvido por 'list' (botão, gatilho de menu ou perfil)
 * Não preenche formulários, não lê senhas, não toca em compra (filtrada em Kotlin).
 */
(function () {
  'use strict';
  var ACTION = window.__qiwiDlAction || 'list';
  var TARGET = String(window.__qiwiDlIndex).replace(/[^0-9]/g, '');
  function clean(t, max) { return String(t || '').replace(/\s+/g, ' ').trim().slice(0, max || 160); }
  function visible(el) {
    try { var r = el.getBoundingClientRect(); return r.width > 2 && r.height > 2; } catch (e) { return false; }
  }
  function cls(el) { return typeof el.className === 'string' ? el.className : (el.getAttribute && el.getAttribute('class')) || ''; }
  function hit(attr) {
    var t = document.querySelector('[' + attr + '="' + TARGET + '"]');
    if (!t) return { ok: false };
    try { t.scrollIntoView({ block: 'center' }); } catch (e) {}
    t.click();
    return { ok: true };
  }
  if (ACTION === 'click') return hit('data-qiwi-dl');
  if (ACTION === 'menu') return hit('data-qiwi-menu');
  if (ACTION === 'profile') return hit('data-qiwi-pf');

  var out = {
    v: 1, url: String(location.href), title: String(document.title || ''), markers: [], loginForm: false,
    loginVisible: false, loginHref: null, buttons: [], menus: [], profiles: []
  };
  try {
    var pw = document.querySelectorAll('input[type="password"]');
    for (var p = 0; p < pw.length; p++) { if (visible(pw[p])) { out.loginForm = true; break; } }
    var frames = document.querySelectorAll('iframe[src*="recaptcha"], iframe[src*="hcaptcha"], iframe[src*="challenges.cloudflare"]');
    for (var f = 0; f < frames.length; f++) { var r = frames[f].getBoundingClientRect(); if (r.width > 60 && r.height > 60) { out.markers.push('captcha-visible'); break; } }
    // Modal de login aberto (comum depois de clicar em baixar deslogado)
    var dlg = document.querySelectorAll('[role="dialog"], [class*="modal"], [class*="login"], [class*="Login"]');
    for (var d = 0; d < dlg.length && d < 40; d++) {
      if (visible(dlg[d]) && /(entrar|conecte-se|log ?in|sign ?in|iniciar sesi)/i.test(clean(dlg[d].innerText, 400)) && dlg[d].querySelector('input, button')) { out.markers.push('login-modal'); break; }
    }
  } catch (e) {}

  var DL = /(download|baixar|descargar|open in bambu studio|abrir no bambu studio|abrir en bambu studio|open in orca|\.3mf|\.stl|\.obj|\.zip)/i;
  var nodes = document.querySelectorAll('button, a, [role="button"], [role="menuitem"], [role="option"], li');
  var mainBtns = [];
  for (var i = 0; i < nodes.length && i < 5000 && out.buttons.length < 200; i++) {
    var el = nodes[i];
    if (!visible(el)) continue;
    var label = clean((el.getAttribute('aria-label') || '') + ' ' + (el.innerText || el.textContent || '') + ' ' + (el.getAttribute('title') || ''));
    var href = el.getAttribute('href') || '';
    // Link/botão de login visível (deslogado)
    if (!out.loginVisible && /^(conecte-se|entrar|log ?in|sign ?in|iniciar sesión)$/i.test(label)) {
      out.loginVisible = true;
      if (href && href.indexOf('javascript:') !== 0) out.loginHref = el.href || href;
    }
    if (/aberto em|open in|abrir no|abrir en|baixar|download/i.test(label) && el.tagName === 'BUTTON') mainBtns.push(el);
    if (!DL.test(label) && !/\.(3mf|stl|obj|zip)(\?|$)/i.test(href)) continue;
    if (el.tagName === 'LI' && el.querySelector && el.querySelector('button, a')) continue;
    var idx = out.buttons.length;
    el.setAttribute('data-qiwi-dl', String(idx));
    out.buttons.push({ i: idx, label: label, href: href, disabled: !!el.disabled || el.getAttribute('aria-disabled') === 'true' });
  }

  // Gatilhos de menu: seta do botão dividido (irmão/filho), aria-haspopup, classes dropdown/arrow/more/caret.
  var seen = [];
  function addMenu(el, why) {
    if (!el || seen.indexOf(el) >= 0 || !visible(el) || out.menus.length >= 12) return;
    seen.push(el);
    var mi = out.menus.length;
    el.setAttribute('data-qiwi-menu', String(mi));
    out.menus.push({ i: mi, label: clean(el.getAttribute('aria-label') || el.innerText || cls(el), 80), why: why });
  }
  mainBtns.forEach(function (b) {
    var parent = b.parentElement;
    if (!parent) return;
    var sibs = parent.children;
    for (var s = 0; s < sibs.length; s++) {
      if (sibs[s] !== b && (sibs[s].tagName === 'BUTTON' || sibs[s].getAttribute('role') === 'button' || /arrow|drop|more|caret|split|expand/i.test(cls(sibs[s])))) addMenu(sibs[s], 'split');
    }
    var inner = b.querySelector('[class*="arrow"], [class*="drop"], [class*="caret"], svg:last-child');
    if (inner && inner !== b) addMenu(inner.closest('span, div, i') || inner, 'inner');
  });
  var pops = document.querySelectorAll('[aria-haspopup="true"], [aria-haspopup="menu"], [aria-expanded="false"]');
  for (var q = 0; q < pops.length && q < 60; q++) {
    var near = clean((pops[q].innerText || '') + ' ' + cls(pops[q]) + ' ' + (pops[q].getAttribute('aria-label') || ''), 120);
    if (/download|baixar|descargar|bambu|arrow|drop|more|caret/i.test(near) || (pops[q].parentElement && DL.test(clean(pops[q].parentElement.innerText, 200)))) addMenu(pops[q], 'popup');
  }

  // Perfis de impressão (MakerWorld "Arquivos de Impressão" / "Print Profile"): cartões clicáveis.
  var heads = document.querySelectorAll('h1, h2, h3, h4, [class*="title"]');
  var section = null;
  for (var h = 0; h < heads.length && h < 400; h++) {
    if (/arquivos de impress|print (profile|files)|perfis de impress|archivos de impresi/i.test(clean(heads[h].textContent, 80))) { section = heads[h].parentElement; break; }
  }
  if (section) {
    for (var up = 0; up < 3 && section.parentElement && section.querySelectorAll('[class*="profile"], [class*="Profile"], li, a').length < 2; up++) section = section.parentElement;
    var cards = section.querySelectorAll('[class*="profile-item"], [class*="profileItem"], [class*="ProfileItem"], [class*="profile_card"], [class*="profile"] > div, li');
    for (var c = 0; c < cards.length && out.profiles.length < 20; c++) {
      var card = cards[c];
      if (!visible(card)) continue;
      var txt = clean(card.innerText, 240);
      if (txt.length < 4 || /^(todos|all|ver mais|see more)$/i.test(txt)) continue;
      var rating = /(\d\.\d)\s*\((\d[\d.,]*)\)/.exec(txt);
      var pi = out.profiles.length;
      card.setAttribute('data-qiwi-pf', String(pi));
      out.profiles.push({ i: pi, title: clean(txt.split(/\n| {2,}/)[0], 120), text: txt, rating: rating ? rating[1] : null, count: rating ? rating[2] : null });
    }
  }
  return out;
})();
