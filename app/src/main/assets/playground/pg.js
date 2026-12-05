/* 9droid Playground — pembantu bersama.
 * Bridge aplikasi: window.NineDroid.{send, copy, share, openFile, toast}.
 * Data awal dari agent: window.PG_DATA (objek), judul: window.PG_TITLE. */
(function () {
  const bridge = window.NineDroid;
  const PG = {
    data: window.PG_DATA || {},
    title: window.PG_TITLE || document.title,
    _prompt: null,
    send(text) {
      text = String(text || '').trim();
      if (!text) return PG.toast('Belum ada yang dikirim');
      if (bridge) bridge.send(text); else console.log('[send]', text);
    },
    copy(text) {
      if (bridge) bridge.copy(String(text)); else navigator.clipboard && navigator.clipboard.writeText(String(text));
      PG.toast('Disalin');
    },
    /** Bagikan/simpan file. data = string teks ATAU dataURL (data:image/png;base64,…). */
    share(name, mime, data) {
      let b64 = data;
      if (data.startsWith('data:')) b64 = data.split(',')[1];
      else b64 = btoa(unescape(encodeURIComponent(data)));
      if (bridge) bridge.share(name, mime, b64); else console.log('[share]', name, b64.length);
    },
    openFile(path) { if (bridge && bridge.openFile) bridge.openFile(path); },
    /** Muat font asli (Google Fonts dari VPS 9droid) untuk pratinjau; tanpa VPS memakai font bawaan HP. */
    useFonts(families) {
      const W = { 400: 'Regular', 500: 'Medium', 600: 'SemiBold', 700: 'Bold', 800: 'ExtraBold' };
      const seen = PG._fonts || (PG._fonts = new Set());
      const css = [...new Set(families.filter(Boolean))].filter(f => !seen.has(f)).map(f => {
        seen.add(f);
        return Object.entries(W).map(([w, n]) => `@font-face{font-family:"${f}";font-weight:${w};font-display:swap;src:url("https://pg.fonts/${encodeURIComponent(f)}/${n}")}`).join('');
      }).join('');
      if (css) document.head.append(Object.assign(document.createElement('style'), { textContent: css }));
    },
    fontStack(f) { return f ? `"${f}", system-ui, sans-serif` : 'system-ui, sans-serif'; },
    toast(t) {
      let el = document.querySelector('.pg-toast');
      if (!el) { el = document.createElement('div'); el.className = 'pg-toast'; document.body.appendChild(el); }
      el.textContent = t; el.classList.add('on');
      clearTimeout(el._t); el._t = setTimeout(() => el.classList.remove('on'), 1600);
    },
    // ---- pembuat elemen
    el(tag, attrs, ...kids) {
      const e = document.createElement(tag);
      for (const [k, v] of Object.entries(attrs || {})) {
        if (k === 'class') e.className = v;
        else if (k === 'style' && typeof v === 'object') Object.assign(e.style, v);
        else if (k.startsWith('on')) e.addEventListener(k.slice(2), v);
        else if (k === 'html') e.innerHTML = v;
        else if (v !== false && v != null) e.setAttribute(k, v === true ? '' : v);
      }
      for (const k of kids.flat()) if (k != null && k !== false) e.append(k.nodeType ? k : document.createTextNode(String(k)));
      return e;
    },
    $(sel) { return document.querySelector(sel); },
    esc(s) { return String(s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c])); },
    head(title, sub) {
      document.body.prepend(PG.el('div', { class: 'pg-head' }, PG.el('h1', {}, title), sub ? PG.el('p', {}, sub) : null));
    },
    h2(parent, t) { const h = PG.el('h2', {}, t); parent.append(h); return h; },
    // ---- kontrol (memanggil on(nilai) lalu PG.update())
    slider(parent, label, min, max, step, value, on, unit = '') {
      const val = PG.el('span', { class: 'val' }, value + unit);
      const inp = PG.el('input', { type: 'range', min, max, step, value });
      inp.addEventListener('input', () => { val.textContent = inp.value + unit; on(+inp.value); PG.update(); });
      parent.append(PG.el('div', { class: 'row' }, PG.el('label', {}, label), inp, val));
      return inp;
    },
    color(parent, label, value, on) {
      const hex = PG.el('span', { class: 'val' }, value);
      const inp = PG.el('input', { type: 'color', value });
      inp.addEventListener('input', () => { hex.textContent = inp.value; on(inp.value); PG.update(); });
      parent.append(PG.el('div', { class: 'row' }, PG.el('label', {}, label), PG.el('div', { style: { flex: 1 } }, inp), hex));
      return inp;
    },
    seg(parent, label, options, value, on) {
      const box = PG.el('div', { class: 'seg' });
      const opts = options.map(o => (typeof o === 'string' ? { v: o, t: o } : o));
      const btns = opts.map(o => {
        const b = PG.el('button', { class: o.v === value ? 'on' : '' }, o.t);
        b.addEventListener('click', () => { btns.forEach(x => x.classList.remove('on')); b.classList.add('on'); on(o.v); PG.update(); });
        box.append(b); return b;
      });
      parent.append(label ? PG.el('div', { class: 'row' }, PG.el('label', {}, label), box) : box);
      return box;
    },
    toggle(parent, label, value, on) {
      const inp = PG.el('input', { type: 'checkbox' }); inp.checked = !!value;
      inp.addEventListener('change', () => { on(inp.checked); PG.update(); });
      parent.append(PG.el('div', { class: 'row' }, PG.el('label', { style: { flex: 1 } }, label), PG.el('label', { class: 'toggle' }, inp, PG.el('span'))));
      return inp;
    },
    text(parent, label, value, on, opts = {}) {
      const inp = PG.el(opts.area ? 'textarea' : 'input', { type: opts.type || 'text', placeholder: opts.placeholder || '', rows: opts.rows || 4 });
      inp.value = value || '';
      inp.addEventListener('input', () => { on(inp.value); PG.update(); });
      if (label) parent.append(PG.el('div', { class: 'lbl', style: { margin: '12px 0 6px' } }, label));
      parent.append(inp);
      return inp;
    },
    /** Pasang kotak prompt di bawah. fn() → teks prompt. extra = tombol tambahan [{t, on}]. */
    prompt(fn, opts = {}) {
      PG._prompt = fn;
      const txt = PG.el('div', { class: 'txt' });
      const acts = PG.el('div', { class: 'acts' },
        (opts.extra || []).map(x => PG.el('button', { class: 'btn', onclick: x.on }, x.t)),
        PG.el('button', { class: 'btn', onclick: () => PG.copy(PG._last) }, 'Salin'),
        PG.el('button', { class: 'btn primary', onclick: () => PG.send(PG._last) }, opts.sendLabel || 'Kirim ke agent'));
      document.body.append(PG.el('div', { class: 'pg-out' }, PG.el('div', { class: 'box' }, txt, acts)));
      PG._txt = txt;
      PG.update();
    },
    update() {
      if (!PG._prompt) return;
      try { PG._last = PG._prompt() || ''; } catch (e) { PG._last = ''; console.error(e); }
      PG._txt.textContent = PG._last || '—';
    },
    /** Kontras WCAG antara dua warna hex. */
    contrast(a, b) {
      const lum = h => {
        const c = PG.rgb(h).map(v => { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); });
        return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
      };
      const [x, y] = [lum(a), lum(b)].sort((p, q) => q - p);
      return (x + 0.05) / (y + 0.05);
    },
    rgb(h) { h = h.replace('#', ''); if (h.length === 3) h = h.split('').map(c => c + c).join(''); return [0, 2, 4].map(i => parseInt(h.substr(i, 2), 16)); },
    hex(r, g, b) { return '#' + [r, g, b].map(v => Math.round(Math.max(0, Math.min(255, v))).toString(16).padStart(2, '0')).join(''); },
    hsl(h) {
      let [r, g, b] = PG.rgb(h).map(v => v / 255);
      const mx = Math.max(r, g, b), mn = Math.min(r, g, b); let H = 0, S = 0; const L = (mx + mn) / 2;
      if (mx !== mn) {
        const d = mx - mn; S = L > .5 ? d / (2 - mx - mn) : d / (mx + mn);
        H = mx === r ? (g - b) / d + (g < b ? 6 : 0) : mx === g ? (b - r) / d + 2 : (r - g) / d + 4; H *= 60;
      }
      return [H, S * 100, L * 100];
    },
    fromHsl(h, s, l) {
      h = ((h % 360) + 360) % 360; s = Math.max(0, Math.min(100, s)) / 100; l = Math.max(0, Math.min(100, l)) / 100;
      const k = n => (n + h / 30) % 12, a = s * Math.min(l, 1 - l);
      const f = n => l - a * Math.max(-1, Math.min(k(n) - 3, Math.min(9 - k(n), 1)));
      return PG.hex(f(0) * 255, f(8) * 255, f(4) * 255);
    },
    kColor(h) { return 'Color(0xFF' + h.replace('#', '').toUpperCase() + ')'; },
    describeRadius(r) { return r <= 2 ? 'siku' : r <= 8 ? 'sedikit membulat' : r <= 16 ? 'membulat' : r <= 24 ? 'sangat membulat' : 'kapsul'; },
  };
  window.PG = PG;
})();
