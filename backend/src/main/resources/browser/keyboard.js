// Bundled keyboard helpers. Evaluated as "<this file>; <one call>" — never with model-provided code.
function __uxaDescribe(el) {
  if (!el || el === document.body || el === document.documentElement) {
    return { tag: 'body', role: null, name: '', ref: null };
  }
  var raw = el.getAttribute('aria-label') || el.innerText || el.value || el.getAttribute('placeholder') || el.getAttribute('alt') || '';
  var r = el.getBoundingClientRect();
  return {
    tag: el.tagName.toLowerCase(), role: el.getAttribute('role'),
    name: String(raw).replace(/\s+/g, ' ').trim().slice(0, 80),
    ref: el.getAttribute('data-uxa-ref'), id: el.id || null,
    cls: (typeof el.className === 'string' && el.className) ? el.className.slice(0, 60) : null,
    // Page coordinates (viewport position + scroll), so the box can be drawn on a full-page screenshot.
    x: Math.round(r.x + window.scrollX), y: Math.round(r.y + window.scrollY), w: Math.round(r.width), h: Math.round(r.height)
  };
}
function __uxaVisible(el) {
  var s = getComputedStyle(el);
  if (s.visibility === 'hidden' || s.display === 'none') return false;
  var r = el.getBoundingClientRect();
  return r.width > 0 && r.height > 0;
}
function __uxaStyle(el) {
  var s = getComputedStyle(el);
  return { outline: s.outlineStyle + ' ' + s.outlineWidth, boxShadow: s.boxShadow, border: s.borderTopColor + ' ' + s.borderTopWidth,
    bg: s.backgroundColor, color: s.color, deco: s.textDecorationLine };
}
function __uxaHasIndicator(el, base) {
  var s = getComputedStyle(el);
  if (s.outlineStyle !== 'none' && parseFloat(s.outlineWidth) > 0) return true;
  if (!base) return false;
  var now = __uxaStyle(el);
  return now.boxShadow !== base.boxShadow || now.border !== base.border || now.bg !== base.bg || now.color !== base.color || now.deco !== base.deco;
}
function describeActive(ref) {
  var el = document.activeElement;
  var d = __uxaDescribe(el);
  d.isTarget = !!(el && el.getAttribute && el.getAttribute('data-uxa-ref') === ref);
  return d;
}
function prepareProbe() {
  var sel = 'a[href],button,input:not([type=hidden]),select,textarea,summary,[tabindex]';
  var focusables = Array.prototype.filter.call(document.querySelectorAll(sel), function (el) {
    return __uxaVisible(el) && !el.disabled && el.getAttribute('tabindex') !== '-1';
  });
  var interactive = sel + ',[role=button],[role=link],[onclick]';
  var pointerOnly = [];
  var all = document.body.querySelectorAll('*');
  for (var i = 0; i < all.length && i < 3000; i++) {
    var el = all[i];
    if (focusables.indexOf(el) >= 0 || el.closest(interactive) && !el.hasAttribute('onclick')) continue;
    var isPointer = getComputedStyle(el).cursor === 'pointer'
      && !(el.parentElement && getComputedStyle(el.parentElement).cursor === 'pointer');
    var tab = el.getAttribute('tabindex');
    if ((isPointer || el.hasAttribute('onclick')) && (tab === null || Number(tab) < 0) && __uxaVisible(el)
        && ['DIV', 'SPAN', 'LI', 'P', 'TD', 'IMG', 'LABEL'].indexOf(el.tagName) >= 0 && !el.querySelector(sel)) {
      pointerOnly.push(el);
    }
  }
  if (document.activeElement && document.activeElement.blur) document.activeElement.blur();
  var base = new Map();
  focusables.forEach(function (el) { base.set(el, __uxaStyle(el)); });
  // Move the sequential focus starting point to the top of the document.
  document.body.setAttribute('tabindex', '-1');
  document.body.focus();
  document.body.removeAttribute('tabindex');
  window.scrollTo(0, 0);
  window.__uxaProbe = { base: base, focusables: focusables, pointerOnly: pointerOnly, visited: new Set(), first: null,
    stops: 0, notVisible: [], wrapped: false };
  return true;
}
function probeStop() {
  var p = window.__uxaProbe;
  var el = document.activeElement;
  var d = __uxaDescribe(el);
  if (!el || el === document.body || el === document.documentElement) {
    d.wrapped = p.stops > 0;
    p.wrapped = p.wrapped || d.wrapped;
    return d;
  }
  if (p.first === null) { p.first = el; } else if (el === p.first) { d.wrapped = true; p.wrapped = true; return d; }
  p.stops++;
  d.repeated = p.visited.has(el);
  p.visited.add(el);
  d.focusVisible = __uxaHasIndicator(el, p.base.get(el));
  if (!d.focusVisible) p.notVisible.push(d);
  return d;
}
function finishProbe() {
  var p = window.__uxaProbe;
  var seen = {};
  var notVisible = p.notVisible.filter(function (d) { var k = d.tag + '|' + d.name; if (seen[k]) return false; seen[k] = 1; return true; });
  var result = {
    focusableCount: p.focusables.length,
    visitedCount: p.visited.size,
    wrapped: p.wrapped,
    pointerOnly: p.pointerOnly.map(function (el) { var d = __uxaDescribe(el); d.name = (el.innerText || '').replace(/\s+/g, ' ').trim().slice(0, 80); return d; }),
    focusablesNotReached: p.focusables.filter(function (el) { return !p.visited.has(el); }).map(__uxaDescribe).slice(0, 20),
    focusNotVisible: notVisible.slice(0, 20),
    horizontalOverflow: document.documentElement.scrollWidth > document.documentElement.clientWidth + 2,
    scrollWidth: document.documentElement.scrollWidth,
    clientWidth: document.documentElement.clientWidth
  };
  if (document.activeElement && document.activeElement.blur) document.activeElement.blur();
  window.scrollTo(0, 0);
  delete window.__uxaProbe;
  return result;
}
