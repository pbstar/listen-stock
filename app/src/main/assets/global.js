import {port} from './port.js';
import {el, esc, fixed, pct, tone} from './ui.js';

// 商品日线比实时报价大，按日复用已取到的涨跌幅及进行中的请求。
const previous = new Map();

function previousChange(code, date) {
  const saved = previous.get(code);
  if (saved?.date === date) return saved.request;
  const request = port.query('global', code).then(value => {
    if (value == null && previous.get(code)?.request === request) previous.delete(code);
    return value;
  });
  previous.set(code, {date, request});
  return request;
}

function group(title, items, rows, commodity = false) {
  const header = `<div class="columns titles"><strong>${title}</strong><span>现价</span><span>涨跌幅</span></div>`;
  return header + items.map(({code, name}) => {
    const q = rows[code], color = tone(q?.pct);
    return `<div class="columns world">
      <span class="name">${esc(name)}</span>
      <span class="quote ${color}">${fixed(q?.price)}</span>
      <span><b class="${color}">${pct(q?.pct)}</b>
        ${commodity ? `<small id="${code}">昨 —</small>` : ''}</span></div>`;
  }).join('');
}

// 一次只取一个品种，切走页面时不再发起其余日线请求。
async function fillPrevious(commodities, result, active) {
  for (const {code} of commodities) {
    if (!result.rows[code]) continue;
    const value = await previousChange(code, result.date);
    if (!active()) return;
    el(code).textContent = '昨 ' + pct(value);
  }
}

export function openGlobal({indices, commodities}) {
  const list = el('rows'), stamp = el('globalTime');
  let visible = true, version = 0;
  function draw(rows) {
    list.innerHTML = group('全球股指', indices, rows) + group('商品', commodities, rows, true);
  }
  async function refresh() {
    if (!visible) return;
    const id = ++version;
    stamp.textContent = '正在更新';
    const result = await port.query('global', '');
    if (id !== version) return;
    stamp.textContent = result?.time || '更新失败，重试';
    if (!result) return;
    draw(result.rows);
    fillPrevious(commodities, result, () => id === version);
  }
  draw({});
  refresh();
  return {
    refresh,
    show(active) { visible = active; if (active) refresh(); else version++; },
    close() { version++; },
  };
}
