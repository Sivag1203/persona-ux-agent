// Bundled, reviewed observation script. Evaluated by PageObserver with page.evaluate(script, options).
// It never receives code from the model. It tags candidate elements with a data-uxa-ref attribute (non-visual)
// so actions can address exactly the element that was observed.
(opts) => {
  const MAX = opts.maxElements || 80;
  const norm = (s) => (s || '').replace(/\s+/g, ' ').trim();
  const text = (n) => norm(n.innerText || n.textContent || '');
  const byId = (id) => document.getElementById(id);
  const visible = (el) => {
    const s = getComputedStyle(el);
    if (s.visibility === 'hidden' || s.display === 'none' || Number(s.opacity) === 0) return false;
    const r = el.getBoundingClientRect();
    return r.width > 0 && r.height > 0;
  };
  const contentName = (el) => {
    let out = '';
    const walk = (n) => {
      for (const c of n.childNodes) {
        if (c.nodeType === 3) { out += c.textContent; continue; }
        if (c.nodeType !== 1) continue;
        if (c.getAttribute('aria-hidden') === 'true') continue;
        if (c.classList && c.classList.contains('visually-hidden')) { out += ' ' + c.textContent + ' '; continue; }
        if (c.tagName === 'IMG') { out += ' ' + (c.getAttribute('alt') || '') + ' '; continue; }
        if (c.tagName.toLowerCase() === 'svg') { const t = c.querySelector('title'); if (t) out += ' ' + t.textContent + ' '; continue; }
        if (getComputedStyle(c).display === 'none') continue;
        walk(c);
      }
    };
    walk(el);
    return norm(out);
  };
  const accName = (el) => {
    const lb = el.getAttribute('aria-labelledby');
    if (lb) { const t = norm(lb.split(/\s+/).map(byId).filter(Boolean).map(text).join(' ')); if (t) return t; }
    const al = norm(el.getAttribute('aria-label'));
    if (al) return al;
    const tag = el.tagName.toLowerCase();
    if (tag === 'input' || tag === 'select' || tag === 'textarea') {
      if (tag === 'input' && ['submit', 'button', 'reset'].includes(el.type)) return norm(el.value);
      if (el.id) { const l = document.querySelector('label[for="' + CSS.escape(el.id) + '"]'); if (l) return text(l); }
      const wrap = el.closest('label'); if (wrap) return text(wrap);
      const ph = norm(el.getAttribute('placeholder')); if (ph) return ph;
      return norm(el.getAttribute('title'));
    }
    if (tag === 'img') return norm(el.getAttribute('alt'));
    return contentName(el) || norm(el.getAttribute('title'));
  };
  // Where the accessible name comes from. Placeholder-only names disappear while typing (WCAG 3.3.2 concern).
  const nameFrom = (el) => {
    if (el.getAttribute('aria-labelledby')) return 'aria-labelledby';
    if (norm(el.getAttribute('aria-label'))) return 'aria-label';
    const tag = el.tagName.toLowerCase();
    if (tag === 'input' || tag === 'select' || tag === 'textarea') {
      if (el.id && document.querySelector('label[for="' + CSS.escape(el.id) + '"]')) return 'label';
      if (el.closest('label')) return 'label';
      if (norm(el.getAttribute('placeholder'))) return 'placeholder';
      if (norm(el.getAttribute('title'))) return 'title';
      return 'none';
    }
    return 'content';
  };
  const roleOf = (el) => {
    const r = el.getAttribute('role');
    if (r) return r;
    const tag = el.tagName.toLowerCase();
    if (tag === 'a' && el.hasAttribute('href')) return 'link';
    if (tag === 'button' || tag === 'summary') return 'button';
    if (tag === 'select') return 'combobox';
    if (tag === 'textarea') return 'textbox';
    if (tag === 'input') {
      const t = (el.type || 'text').toLowerCase();
      if (['submit', 'button', 'reset', 'image'].includes(t)) return 'button';
      if (t === 'checkbox') return 'checkbox';
      if (t === 'radio') return 'radio';
      return 'textbox';
    }
    return 'generic';
  };
  const nativelyFocusable = (el) => {
    const tag = el.tagName.toLowerCase();
    if (el.disabled) return false;
    if (tag === 'a') return el.hasAttribute('href');
    return ['button', 'input', 'select', 'textarea', 'summary'].includes(tag);
  };

  document.querySelectorAll('[data-uxa-ref]').forEach((e) => e.removeAttribute('data-uxa-ref'));

  const interactiveSel = 'a[href],button,input:not([type=hidden]),select,textarea,summary,[role=button],[role=link],[role=checkbox],[role=radio],[role=tab],[tabindex],[onclick]';
  const set = new Set(document.querySelectorAll(interactiveSel));
  // Pointer-only controls: look clickable (cursor:pointer) but are not natively interactive.
  const all = document.body ? document.body.querySelectorAll('*') : [];
  for (let i = 0; i < all.length && i < 3000; i++) {
    const el = all[i];
    if (set.has(el) || el.closest(interactiveSel)) continue;
    if (['DIV', 'SPAN', 'LI', 'P', 'TD', 'IMG', 'LABEL'].includes(el.tagName) && getComputedStyle(el).cursor === 'pointer'
        && !(el.parentElement && getComputedStyle(el.parentElement).cursor === 'pointer')
        && !el.querySelector(interactiveSel)) {
      set.add(el);
    }
  }

  const vw = window.innerWidth, vh = window.innerHeight;
  const elements = [];
  let n = 0;
  for (const el of set) {
    if (!visible(el) && !(el.tagName === 'INPUT' && (el.type === 'radio' || el.type === 'checkbox'))) continue;
    if (elements.length >= MAX) break;
    const ref = 'e' + (++n);
    el.setAttribute('data-uxa-ref', ref);
    const r = el.getBoundingClientRect();
    const tag = el.tagName.toLowerCase();
    const describedBy = norm((el.getAttribute('aria-describedby') || '').split(/\s+/).map(byId)
      .filter((d) => d && !d.hidden && visible(d)).map(text).join(' '));
    const tabAttr = el.getAttribute('tabindex');
    elements.push({
      ref, tag, role: roleOf(el), name: accName(el).slice(0, 160), nameFrom: nameFrom(el),
      type: tag === 'input' ? (el.type || 'text') : null,
      placeholder: norm(el.getAttribute('placeholder')) || null,
      nameAttr: el.getAttribute('name'), id: el.id || null,
      testId: el.getAttribute('data-testid'),
      href: tag === 'a' ? el.getAttribute('href') : null,
      text: text(el).slice(0, 120),
      visible: visible(el), enabled: !el.disabled && el.getAttribute('aria-disabled') !== 'true',
      focused: document.activeElement === el,
      required: !!el.required || el.getAttribute('aria-required') === 'true',
      invalid: el.getAttribute('aria-invalid') === 'true',
      describedBy: describedBy || null,
      hasValue: (tag === 'input' || tag === 'textarea' || tag === 'select') ? String(el.value || '') !== '' : false,
      checked: (tag === 'input' && (el.type === 'checkbox' || el.type === 'radio')) ? !!el.checked : null,
      options: tag === 'select' ? Array.from(el.options).map((o) => norm(o.text)) : null,
      formId: el.form ? (el.form.id || 'form') : null,
      x: Math.round(r.x), y: Math.round(r.y), w: Math.round(r.width), h: Math.round(r.height),
      inViewport: r.bottom > 0 && r.right > 0 && r.top < vh && r.left < vw,
      nativelyFocusable: nativelyFocusable(el),
      tabIndex: tabAttr === null ? null : Number(tabAttr),
      pointerOnly: !nativelyFocusable(el) && (tabAttr === null || Number(tabAttr) < 0) && !el.getAttribute('role')
    });
  }

  const textLines = (document.body ? document.body.innerText : '').split('\n').map(norm).filter(Boolean).slice(0, 250);
  const alerts = Array.from(document.querySelectorAll('[role=alert],[role=status],[aria-live],.form-error,.error-summary,.field-error'))
    .filter(visible).map(text).filter(Boolean).slice(0, 10);
  const headings = Array.from(document.querySelectorAll('h1,h2')).filter(visible).map(text).filter(Boolean).slice(0, 12);
  return {
    url: location.href, title: document.title, elements, textLines, alerts, headings,
    viewportWidth: vw, viewportHeight: vh,
    scrollWidth: document.documentElement.scrollWidth, clientWidth: document.documentElement.clientWidth,
    scrollX: Math.round(window.scrollX), scrollY: Math.round(window.scrollY),
    lang: document.documentElement.getAttribute('lang')
  };
}
