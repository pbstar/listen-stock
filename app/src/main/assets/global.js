import {port} from './port.js';
import {changeCell, el, esc, fixed, pct, pctTone, updateHtml} from './ui.js';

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
    draw();
    if (!commodity || loading || !visible || !state.globalDate || version === state.globalVersion) return;
    version = state.globalVersion;
    loading = true;
    const date = state.globalDate;
    for (const {code} of items) {
      const saved = previous.get(code);
      if (!state.world[code] || (saved?.date === date && saved.value != null)) continue;
      await previousChange(code, date);
      if (!visible || state.globalDate !== date) break;
      draw();
    }
    loading = false;
    if (visible && state.globalDate !== date) update(state);
  }
  update(state);
  return {
    update,
    show(active) { visible = active; if (active) update(state); },
    close() { visible = false; },
  };
}
