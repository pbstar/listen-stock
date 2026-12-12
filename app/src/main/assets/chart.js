import {amount, fixed, price, tone} from './ui.js';

const slots = Array.from({length: 242}, (_, i) => {
  const m = i < 121 ? 570 + i : 780 + i - 121;
  return String(Math.floor(m / 60)).padStart(2, '0') + String(m % 60).padStart(2, '0');
});

function parseDay(day) {
  const values = new Map();
  for (const raw of day.data || []) {
    const [time, p, v, a] = String(raw).trim().split(/\s+/);
    if (!(+p > 0) || ![+p, +v, +a].every(Number.isFinite)) continue;
    values.set(time, {time: time.slice(0, 2) + ':' + time.slice(2), price: +p, volume: +v, amount: +a});
  }
  return slots.map(t => values.get(t));
}

// 用累计额求相邻三个交易分钟的增量，午休两侧也是相邻的交易分钟。
function windowAmount(day, i) {
  const before = i < 2 ? 0 : day[i - 2]?.amount;
  const end = day[i + 1]?.amount;
  return before >= 0 && end >= before ? end - before : null;
}

function relative(days, i) {
  const current = windowAmount(days[0], i);
  if (current == null) return null;
  const samples = days.slice(1).map(day => windowAmount(day, i)).filter(v => v != null);
  const total = samples.reduce((sum, v) => sum + v, 0);
  return total > 0 ? current * samples.length / total : null;
}

export function series(raw, date) {
  const rows = raw.filter(d => /^\d{8}$/.test(d.date) && Array.isArray(d.data)).slice(0, 5);
  const days = rows.map(parseDay);
  const index = days.findIndex(day => day.some(Boolean));
  if (index < 0) return null;
  const day = days[index];
  const stamp = String(rows[index].date).replace(/^(....)(..)(..)$/, '$1-$2-$3');
  const current = index === 0 && stamp === date;
  let prev = 0, last = 0, ratio = null, previous = null;
  day.forEach((p, i) => {
    if (!p) return;
    p.delta = Math.max(0, p.volume - prev);
    prev = p.volume;
    last = i;
    if (!current) return;
    if (p.amount > 0) previous = days[1]?.[i]?.amount;
    p.ratio = relative(days, i);
    if (p.ratio != null) ratio = p.ratio;
  });
  return {day, stamp, last, previous, ratio, current};
}

const x = i => i * 320 / 241;
const ratioText = v => v == null ? '—' : fixed(v) + '×';

function path(day, key, y) {
  let move = 'M', line = '';
  day.forEach((p, i) => {
    if (p?.[key] == null) {
      move = 'M';
      return;
    }
    line += `${move}${fixed(x(i))},${fixed(y(p[key]))}`;
    move = 'L';
  });
  return `<path class="${key}" d="${line}"/>`;
}

function volume(day, close) {
  let prev = close;
  const max = Math.max(1, ...day.map(p => p?.delta || 0));
  return day.map((p, i) => {
    if (!p) return '';
    const color = tone(p.price - prev);
    prev = p.price;
    if (!p.delta) return '';
    const height = Math.max(1, 60 * p.delta / max);
    return `<rect class="${color}" x="${fixed(x(i) - .5)}" y="${fixed(230 - height)}" width="1" height="${fixed(height)}"/>`;
  }).join('');
}

// 额比和量柱共用交易分钟，纵轴单独缩放，保留 1 倍基线与上下各 4 个单位的留白。
function ratioOverlay(day) {
  const values = day.map(p => p?.ratio).filter(Number.isFinite);
  if (!values.length) return {body: '', y: () => 0};
  const low = Math.min(.95, ...values);
  const high = Math.max(1.05, ...values);
  const y = value => 174 + (high - value) / (high - low) * 52;
  const body = `<path class="ratio-base" d="M0 ${fixed(y(1))}H320"/>
    ${path(day, 'ratio', y)}
    <circle class="ratio-dot" r="2.5" visibility="hidden"/>`;
  return {body, y};
}

function drawing(data, code, base, ratio) {
  const {day, last} = data;
  const close = base || day.find(Boolean).price;
  const range = Math.max(close * .003, ...day.filter(Boolean).map(p => Math.abs(p.price - close))) * 1.08;
  const y = v => 79 - (v - close) * 67 / range;
  const svg = `<svg viewBox="0 0 320 233" class="plot" role="img" aria-label="分时价格、分钟成交量和实时额比">
    <path class="grid" d="M0 12H320M0 45H320M0 113H320M0 146H320M0 170H320M0 230H320M160 12V230"/>
    <path class="baseline" d="M0 79H320"/>
    <text y="10">${price(code, close + range)}</text><text y="76">${price(code, close)}</text>
    <text y="158">${price(code, close - range)}</text>
    ${path(day, 'price', y)}<circle class="price-dot" cx="${x(last)}" cy="${y(day[last].price)}" r="2.5"/>
    ${volume(day, close)}${ratio.body}
    <path id="cursor" class="cursor" d=""/></svg>`;
  return {svg, y};
}

function moveDot(dot, i, value, y) {
  if (!dot) return;
  dot.setAttribute('visibility', value == null ? 'hidden' : 'visible');
  if (value == null) return;
  dot.setAttribute('cx', fixed(x(i)));
  dot.setAttribute('cy', fixed(y(value)));
}

export function chart(node, data, code, close) {
  const ratio = ratioOverlay(data.day);
  const drawingData = drawing(data, code, close, ratio);
  const summary = data.current ? ratioText(data.ratio) : '仅当日展示';
  node.innerHTML = `<div class="line"><h2>分时</h2><small>${data.stamp}</small></div>
    <p class="legend"><b>成交量</b>　<em>实时额比 ${summary}</em></p>
    ${drawingData.svg}
    <div class="line times">09:30<span>11:30 / 13:00</span>15:00</div>
    <p class="reading"></p>`;
  bindCursor(node, data, code, drawingData.y, ratio.y);
}

function bindCursor(node, data, code, priceY, ratioY) {
  const plot = node.querySelector('.plot');
  const priceDot = plot.querySelector('.price-dot');
  const ratioDot = plot.querySelector('.ratio-dot');
  function select(i) {
    const p = data.day[i];
    if (!p) return;
    moveDot(priceDot, i, p.price, priceY);
    moveDot(ratioDot, i, p.ratio, ratioY);
    node.querySelector('#cursor').setAttribute('d', `M${x(i)} 12V230`);
    node.querySelector('.reading').textContent =
      `${p.time}　${price(code, p.price)}　量 ${amount(p.delta)}手　实时额比 ${ratioText(p.ratio)}`;
  }
  const inspect = event => {
    const rect = plot.getBoundingClientRect();
    select(Math.round((event.clientX - rect.left) * 241 / rect.width));
  };
  plot.onpointerdown = inspect;
  plot.onpointermove = inspect;
  plot.onpointerup = plot.onpointercancel = () => select(data.last);
  select(data.last);
}
