import {port} from './port.js';
import {el, esc, fixed, pct, tone, updateHtml} from './ui.js';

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

function group(title, items, s, commodity = false) {
  const header = `<div class="columns titles"><strong>${title}</strong><span>现价</span><span>涨跌幅</span></div>`;
  return header + items.map(({code, name}) => {
    const q = s.world[code], saved = previous.get(code);
    const value = saved?.date === s.globalDate ? saved?.value : null;
    const note = commodity ? `<small>昨 ${pct(value)}</small>` : '';
    return `<div class="columns world">
      <span class="name">${esc(name)}</span>
      <span class="quote ${tone(q?.pct)}">${fixed(q?.price)}</span>
      <span><b class="${tone(q?.pct)}">${pct(q?.pct)}</b>${note}</span></div>`;
  }).join('');
}

export function openGlobal(state) {
  const list = el('rows'), {indices, commodities} = state.catalog.global;
  let visible = true, loading = false, version = 0;
  function draw() {
    updateHtml(list, group('全球股指', indices, state) + group('商品', commodities, state, true));
  }
  async function update(next) {
    state = next;
    draw();
    if (loading || !visible || !state.globalDate || version === state.globalVersion) return;
    version = state.globalVersion;
    loading = true;
    const date = state.globalDate;
    for (const {code} of commodities) {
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
