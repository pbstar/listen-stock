export const el = id => document.getElementById(id);
export const esc = value => String(value ?? '').replace(/&/g, '&amp;')
  .replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&#39;');
export const tone = n => n > 0 ? 'rise' : n < 0 ? 'fall' : 'flat';
export const fixed = (v, digits = 2) => Number.isFinite(v) ? v.toFixed(digits) : '—';
export const pct = n => Number.isFinite(n) ? `${n > 0 ? '+' : ''}${fixed(n)}%` : '—';
export const decimals = code => /^(sh5|sz1)/.test(code) ? 3 : 2;
export const price = (code, v) => v > 0 ? fixed(v, decimals(code)) : '—';
export const label = (stock, q) => esc(stock.alias || q?.name || stock.name || stock.code);
export const codeText = code => code.toUpperCase();
export const checked = v => v ? 'checked' : '';

export function amount(v) {
  if (!Number.isFinite(v)) return '—';
  if (v >= 1e8) return fixed(v / 1e8) + '亿';
  return v >= 1e4 ? fixed(v / 1e4) + '万' : fixed(v, 0);
}

const paths = {
  mark: 'M3 10v4m4-8v12m5-15v18m5-14v10m4-7v4',
  bell: 'M5 10a7 7 0 0 1 14 0v4l2 3H3l2-3z M10 20q2 2 4 0',
  settings: 'M3 7h5m4 0h9M3 17h9m4 0h5M12 7a2 2 0 1 1-4 0 2 2 0 1 1 4 0M16 17a2 2 0 1 1-4 0 2 2 0 1 1 4 0',
  back: 'M19 12H5m6-6-6 6 6 6',
  add: 'M12 5v14M5 12h14',
  manage: 'M4 6h16M4 12h11M4 18h7m5-1 2 2 4-5',
  edit: 'M4 20h4L20 8l-4-4L4 16z M14 6l4 4',
  up: 'M6 15l6-6 6 6',
  down: 'M6 9l6 6 6-6',
  refresh: 'M20 10A8 8 0 1 0 19 16M20 4v6h-6',
  close: 'M6 6l12 12M6 18 18 6',
};

export const icon = key => `<svg viewBox="0 0 24 24" class="icon" aria-hidden="true">
  <path d="${paths[key]}"/></svg>`;

export const action = (key, title, code = '', extra = '') =>
  `<button data-act="${key}" data-code="${code}" aria-label="${title}" ${extra}>${icon(key)}</button>`;

export const header = (title, right = '') =>
  `<header>${action('back', '返回')}<h1>${title}</h1>${right}</header>`;

let timer;
export function toast(text) {
  const node = el('toast');
  node.textContent = text;
  node.hidden = false;
  clearTimeout(timer);
  timer = setTimeout(() => { node.hidden = true; }, 2600);
}
