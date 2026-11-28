/*
 * QIWI Maker — auxiliar de consentimento de cookies. Roda no WebView oculto e no visível.
 * Modo: window.__qiwiConsentMode = 'reject_first' (padrão: "somente necessários/rejeitar" se existir, senão aceitar)
 *                                 | 'accept' (aceita) | 'detect' (só detecta, não clica: "Eu decido").
 * Só toca em banners de cookies conhecidos. NUNCA mexe em desafio anti-robô, CAPTCHA, login ou formulários.
 * Devolve JSON: {"r":"clicked-reject|clicked-accept|overlay-no-button|overlay|none","id":"..."}.
 */
(function () {
  'use strict';
  var MODE = window.__qiwiConsentMode || 'reject_first';
  var REJECT_SEL = [
    '#onetrust-reject-all-handler', '#CybotCookiebotDialogBodyButtonDecline', '#CybotCookiebotDialogBodyLevelButtonLevelOptinDeclineAll',
    '#didomi-notice-disagree-button', '.didomi-continue-without-agreeing', '.qc-cmp2-summary-buttons button[mode="secondary"]',
    '.cky-btn-reject', '[data-testid="uc-deny-all-button"]', '#truste-consent-required', '.cc-deny', '.cmp-reject', 'button[data-cookiefirst-action="reject"]'
  ];
  var ACCEPT_SEL = [
    '#onetrust-accept-btn-handler', '#CybotCookiebotDialogBodyLevelButtonLevelOptinAllowAll', '#CybotCookiebotDialogBodyButtonAccept',
    '#didomi-notice-agree-button', '.qc-cmp2-summary-buttons button[mode="primary"]', '.cky-btn-accept',
    '[data-testid="uc-accept-all-button"]', '#truste-consent-button', '.cc-allow', '.cc-dismiss', '.cmp-accept', 'button[data-cookiefirst-action="accept"]'
  ];
  var ROOTS = '#onetrust-banner-sdk, #onetrust-consent-sdk, #CybotCookiebotDialog, #didomi-host, #didomi-popup, .qc-cmp2-container, .cky-consent-container, #usercentrics-root, #truste-consent-track, .cc-window, [id*="cookie" i], [class*="cookie" i], [id*="consent" i], [class*="consent" i], [id*="gdpr" i], [class*="gdpr" i], [aria-label*="cookie" i]';
  var REJECT_RE = /^(rejeitar( todos| tudo)?( os cookies)?|recusar( todos)?|negar|somente (os )?(cookies )?(estritamente )?necess[aá]rios|apenas (os )?(cookies )?necess[aá]rios|continuar sem aceitar|only (strictly )?necessary( cookies)?|necessary only|reject( all)?|decline( all)?|deny( all)?|refuse|rechazar( todo| todas)?|solo (las )?necesarias|solo esenciales)$/i;
  var ACCEPT_RE = /^(aceitar( todos| tudo)?( os cookies)?|aceito|concordo( e continuar)?|ok, entendi|entendi|accept( all)?( cookies)?|allow( all)?( cookies)?|agree( and continue)?|i agree|i accept|got it|aceptar( todo| todas)?( las cookies)?|permitir( todo| todas)?)$/i;

  function visible(el) {
    try { var r = el.getBoundingClientRect(); var cs = getComputedStyle(el); return r.width > 4 && r.height > 4 && cs.visibility !== 'hidden' && cs.display !== 'none'; } catch (e) { return false; }
  }
  function forbidden(el) {
    // nunca dentro de desafio anti-robô / login
    try { return !!el.closest('iframe[src*="recaptcha"], iframe[src*="hcaptcha"], iframe[src*="challenges.cloudflare"], #challenge-form, #cf-challenge-running, form[action*="login" i], form[action*="signin" i]'); } catch (e) { return false; }
  }
  function docs() {
    var out = [document];
    try { var all = document.querySelectorAll('*'); for (var i = 0; i < all.length && i < 4000; i++) { if (all[i].shadowRoot) out.push(all[i].shadowRoot); } } catch (e) {}
    return out;
  }
  function findBySel(list) {
    var ds = docs();
    for (var d = 0; d < ds.length; d++) for (var s = 0; s < list.length; s++) {
      var el = null; try { el = ds[d].querySelector(list[s]); } catch (e) {}
      if (el && visible(el) && !forbidden(el)) return { el: el, id: list[s] };
    }
    return null;
  }
  function findByText(re) {
    var ds = docs();
    for (var d = 0; d < ds.length; d++) {
      var bs = ds[d].querySelectorAll('button, a[role="button"], [role="button"], input[type="button"], input[type="submit"], a.btn, a.button');
      for (var i = 0; i < bs.length && i < 400; i++) {
        var b = bs[i]; var t = (b.innerText || b.value || b.getAttribute('aria-label') || '').replace(/\s+/g, ' ').trim();
        if (!t || t.length > 40 || !re.test(t) || !visible(b) || forbidden(b)) continue;
        var inBanner = false; try { inBanner = !!b.closest(ROOTS); } catch (e) {}
        if (!inBanner) { try { var host = b.getRootNode && b.getRootNode().host; inBanner = !!(host && host.closest && host.closest(ROOTS)); } catch (e) {} }
        if (inBanner) return { el: b, id: 'text:' + t.toLowerCase() };
      }
    }
    return null;
  }
  function overlayPresent() {
    try {
      var rs = document.querySelectorAll(ROOTS);
      for (var i = 0; i < rs.length && i < 60; i++) {
        var cs = getComputedStyle(rs[i]);
        if ((cs.position === 'fixed' || cs.position === 'sticky') && rs[i].getBoundingClientRect().height > 40) return true;
      }
    } catch (e) {}
    return false;
  }
  function unlockScroll() {
    try {
      [document.documentElement, document.body].forEach(function (e) {
        if (!e) return;
        if (getComputedStyle(e).overflow === 'hidden') e.style.setProperty('overflow', 'auto', 'important');
        e.style.setProperty('position', 'static', 'important');
        e.classList.remove('modal-open', 'no-scroll', 'noscroll', 'overflow-hidden', 'ReactModal__Body--open');
      });
    } catch (e) {}
  }
  function hideOverlays() {
    // Último recurso do botão "Cookies: aceitar e continuar": esconde só contêineres de consentimento (não a página).
    try {
      var rs = document.querySelectorAll(ROOTS);
      for (var i = 0; i < rs.length && i < 60; i++) {
        var cs = getComputedStyle(rs[i]);
        if ((cs.position === 'fixed' || cs.position === 'sticky') && rs[i].getBoundingClientRect().height > 40) rs[i].style.setProperty('display', 'none', 'important');
      }
    } catch (e) {}
  }
  function done(r, id) { return JSON.stringify({ r: r, id: id || '' }); }

  var present = overlayPresent();
  if (MODE === 'detect') return done(present ? 'overlay' : 'none');
  var pick = null, kind = null;
  if (MODE === 'reject_first') {
    pick = findBySel(REJECT_SEL) || findByText(REJECT_RE);
    if (pick) kind = 'clicked-reject';
  }
  if (!pick) { pick = findBySel(ACCEPT_SEL) || findByText(ACCEPT_RE); if (pick) kind = 'clicked-accept'; }
  if (pick) {
    try { pick.el.click(); } catch (e) {}
    setTimeout(unlockScroll, 400);
    unlockScroll();
    return done(kind, pick.id);
  }
  if (present) {
    if (MODE === 'accept') { hideOverlays(); unlockScroll(); }
    return done('overlay-no-button');
  }
  return done('none');
})();
