import {port} from './port.js';
import {changeCell, el, esc, fixed, pct, pctTone, updateHtml} from './ui.js';

const CONCURRENCY = 3;

// 商品日线按北京时间自然日缓存，切回页面时复用尚未完成的请求。
const previous = new Map();

function previousChange(code, date) {
  const saved = previous.get(code);
  if (saved?.date === date) return saved.request;
  const entry = {date, value: null, request: port.query('previous', code)};
  previous.set(code, entry);
  entry.request.then(value => {
    entry.value = value;
    if (value == null && previous.get(code) === entry) previous.delete(code);
  });
  return entry.request;
}

async function loadPrevious(items, date, current, draw) {
  const queue = items.values();
  async function worker() {
    for (const {code} of queue) {
      if (!current()) return;
      await previousChange(code, date);
      if (current()) draw();
    }
  }
  await Promise.all(Array.from({length: CONCURRENCY}, worker));
}

function rows(items, s, commodity) {
  return items.map(({code, name}) => {
    const q = s.world[code], saved = previous.get(code);
    const value = saved?.date === s.globalDate ? saved?.value : null;
    const note = commodity ? `<small>昨 ${pct(value)}</small>` : '';
    return `<div class="columns world">
      <span class="name">${esc(name)}</span>
      <span class="quote ${pctTone(q?.pct)}">${fixed(q?.price)}</span>
      ${changeCell(q?.pct, note)}</div>`;
  }).join('');
}

function selectGroup(key) {
  for (const button of document.querySelectorAll('.global-switch button')) {
    button.setAttribute('aria-pressed', String(button.getAttribute('data-code') === key));
  }
}

export function openGlobal(state, key) {
  selectGroup(key);
  const list = el('rows'), items = state.catalog.global[key], commodity = key === 'commodities';
  const draw = () => updateHtml(list, rows(items, state, commodity));
  let visible = true, loading = false, version = 0;
  async function update(next) {
    state = next;
    if (!visible) return;
    draw();
    if (!commodity || loading || !state.globalDate || !state.globalVersion || version === state.globalVersion) return;
    version = state.globalVersion;
    const date = state.globalDate;
    const pending = items.filter(({code}) => {
      const saved = previous.get(code);
      return state.world[code] && !(saved?.date === date && saved.value != null);
    });
    if (!pending.length) return;
    loading = true;
    await loadPrevious(pending, date, () => visible && state.globalDate === date, draw);
    loading = false;
    if (visible && version !== state.globalVersion) update(state);
  }
  update(state);
  return {
    update,
    show(active) { visible = active; version = 0; if (active) update(state); },
    close() { visible = false; },
  };
}
