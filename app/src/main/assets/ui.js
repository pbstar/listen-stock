export const el = id => document.getElementById(id);
export const field = id => /** @type {HTMLButtonElement | HTMLInputElement} */ (el(id));

// 仅用于由状态生成、没有编辑草稿的内容块。未变化时保留原节点，避免打断点击或滑动。
const markup = new WeakMap();
export function updateHtml(node, html) {
  if (markup.get(node) === html) return;
  node.innerHTML = html;
  markup.set(node, html);
}

export const esc = value => String(value ?? '').replace(/&/g, '&amp;')
  .replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&#39;');
export const tone = n => n > 0 ? 'rise' : n < 0 ? 'fall' : 'flat';
export const fixed = (v, digits = 2) => Number.isFinite(v) ? v.toFixed(digits) : '—';
const roundedPct = n => Number.isFinite(n) ? Math.round(n * 100) / 100 : null;
export const pctTone = n => tone(roundedPct(n));
export function pct(n) {
  const value = roundedPct(n);
  return value == null ? '—' : `${value > 0 ? '+' : ''}${fixed(value)}%`;
}

export function changeCell(value, note = '') {
  return `<span class="change"><b class="chip ${pctTone(value)}">${pct(value)}</b>${note}</span>`;
}

export const decimals = code => /^(sh5|sz1)/.test(code) ? 3 : 2;
export const price = (code, v) => v > 0 ? fixed(v, decimals(code)) : '—';
export const label = (stock, q) => esc(q?.name || stock.name || stock.code);
export const codeText = code => code.toUpperCase();

export function formatMoney(value, suffix = '') {
  if (!Number.isFinite(value) || !value) return '—';
  const amount = Math.abs(value);
  if (amount >= 1e12) return fixed(value / 1e12, 2) + '万亿';
  if (amount >= 1e8) return fixed(value / 1e8, 1) + '亿';
  if (amount >= 1e4) return fixed(value / 1e4, 0) + '万';
  return fixed(value, 0) + suffix;
}

export function formatVolume(value) {
  if (!Number.isFinite(value) || !value) return '—';
  if (Math.abs(value) >= 1e8) return fixed(value / 1e8, 2) + '亿';
  if (Math.abs(value) >= 1e4) return fixed(value / 1e4, 1) + '万';
  return fixed(value, 0);
}

export function lockAmount(q) {
  if (q?.stale || (q?.side !== '涨停' && q?.side !== '跌停')) return '';
  if (!Number.isFinite(q.locked) || q.locked <= 0) return '';
  return formatMoney(q.locked, '元');
}

const paths = {
  // 耳机内的折线沿用 watch-stock 的走势，与 Android 的 quote_mark 保持一致。
  mark: 'M2 14V12.4A10 10 0 0 1 22 12.4V14 M2 13.5H3Q4 13.5 4 14.5V19.5A1 1 0 0 1 2 19.5Z ' +
    'M22 13.5H21Q20 13.5 20 14.5V19.5A1 1 0 0 0 22 19.5Z M7.5 15.5L10.65 12.35L12.75 14.45L16.95 10.25',
  speaker: 'M3 9v6h4l5 4V5L7 9H3M16 9a4 4 0 0 1 0 6M18.5 6a8 8 0 0 1 0 12',
  muted: 'M3 9v6h4l5 4V5L7 9H3M16 10l5 5m0-5-5 5',
  bell: 'M5 10a7 7 0 0 1 14 0v4l2 3H3l2-3z M10 20q2 2 4 0',
  settings: 'M3 7h5m4 0h9M3 17h9m4 0h5M12 7a2 2 0 1 1-4 0 2 2 0 1 1 4 0M16 17a2 2 0 1 1-4 0 2 2 0 1 1 4 0',
  back: 'M19 12H5m6-6-6 6 6 6',
  add: 'M12 5v14M5 12h14',
  manage: 'M4 6h16M4 12h11M4 18h7m5-1 2 2 4-5',
  up: 'M6 15l6-6 6 6',
  down: 'M6 9l6 6 6-6',
  check: 'M5 12l4.5 4.5L19 7',
  refresh: 'M20 10A8 8 0 1 0 19 16M20 4v6h-6',
  cancel: 'M3 6h18M9 6V3h6v3M6 6l1 15h10l1-15M10 10v7m4-7v7',
  close: 'M6 6l12 12M6 18 18 6',
};

export const icon = key => `<svg viewBox="0 0 24 24" class="icon" aria-hidden="true">
  <path d="${paths[key]}"/></svg>`;

export const action = (key, title, code = '', extra = '') =>
  `<button data-act="${key}" data-code="${code}" aria-label="${title}" ${extra}>${icon(key)}</button>`;

export const header = (title, right = '') =>
  `<header>${action('back', '返回')}<h1>${title}</h1>${right}</header>`;

/** @param {HTMLDialogElement} dialog */
export function openDialog(dialog) {
  dialog.onclick = event => { if (event.target === dialog) dialog.close(); };
  dialog.showModal();
}

let timer;
export function toast(text) {
  const node = el('toast');
  node.textContent = text;
  node.hidden = false;
  clearTimeout(timer);
  timer = setTimeout(() => { node.hidden = true; }, 2600);
}

/**
 * @param {string} title
 * @param {string} note 仅传入已转义动态内容的 HTML。
 * @param {string} accept
 */
export function confirmDialog(title, note, accept, style = 'primary') {
  const dialog = document.createElement('dialog');
  dialog.className = 'confirmation';
  dialog.setAttribute('aria-labelledby', 'confirmTitle');
  dialog.setAttribute('aria-describedby', 'confirmNote');
  dialog.innerHTML = `<form method="dialog">
    <h2 id="confirmTitle">${esc(title)}</h2>
    <p id="confirmNote">${note}</p>
    <div class="line"><button autofocus>取消</button>
      <button class="${style}" value="confirm">${esc(accept)}</button></div>
  </form>`;
  return dialog;
}
