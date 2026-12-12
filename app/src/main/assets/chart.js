import {fixed, formatMoney, formatVolume, price, tone} from './ui.js';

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
  let prev = null, last = 0, previous = null;
  day.forEach((p, i) => {
    if (!p) return;
    p.minuteVolume = Math.max(0, p.volume - (prev?.volume ?? 0));
    p.minuteAmount = Math.max(0, p.amount - (prev?.amount ?? 0));
    prev = p;
    last = i;
    if (!current) return;
    if (p.amount > 0) previous = days[1]?.[i]?.amount;
    p.ratio = relative(days, i);
  });
  return {day, stamp, last, previous};
}

const x = i => i * 320 / 241;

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
  const max = Math.max(1, ...day.map(p => p?.minuteVolume || 0));
  return day.map((p, i) => {
    if (!p) return '';
    const color = tone(p.price - prev);
    prev = p.price;
    if (!p.minuteVolume) return '';
    const height = Math.max(1, 60 * p.minuteVolume / max);
    return `<rect class="${color}" x="${fixed(x(i) - .5)}" y="${fixed(230 - height)}" width="1" height="${fixed(height)}"/>`;
  }).join('');
}

// 额比和量柱共用交易分钟，纵轴单独缩放，保证 1 倍在视野内且上下有留白。
function ratioOverlay(day) {
  const values = day.map(p => p?.ratio).filter(Number.isFinite);
  if (!values.length) return '';
  const low = Math.min(.95, ...values);
  const high = Math.max(1.05, ...values);
  const y = value => 174 + (high - value) / (high - low) * 52;
  return path(day, 'ratio', y);
}

function drawing(data, code, base) {
  const {day} = data;
  const close = base || day.find(Boolean).price;
  const range = Math.max(close * .003, ...day.filter(Boolean).map(p => Math.abs(p.price - close))) * 1.08;
  const y = v => 79 - (v - close) * 67 / range;
  const svg = `<svg viewBox="0 0 320 233" class="plot" role="img" aria-label="分时价格、分钟成交量和成交额">
    <path class="grid" d="M0 12H320M0 45H320M0 113H320M0 146H320M0 170H320M0 230H320M160 12V230"/>
    <path class="baseline" d="M0 79H320"/>
    <text y="10">${price(code, close + range)}</text><text y="76">${price(code, close)}</text>
    <text y="158">${price(code, close - range)}</text>
    ${path(day, 'price', y)}<circle class="price-dot" r="2.5"/>
    ${volume(day, close)}${ratioOverlay(day)}
    <path id="cursor" class="cursor" d=""/></svg>`;
  return {svg, y};
}

export function chart(node, data, code, close) {
  const {svg, y} = drawing(data, code, close);
  node.innerHTML = `<div class="line"><h2>分时</h2><small>${data.stamp}</small></div>
    <p class="legend">成交量</p>
    ${svg}
    <div class="line times">09:30<span>11:30 / 13:00</span>15:00</div>
    <div class="reading"><span></span><span></span><span></span></div>`;
  bindCursor(node, data, code, y);
}

function bindCursor(node, data, code, priceY) {
  const plot = node.querySelector('.plot');
  const priceDot = plot.querySelector('.price-dot');
  const [tick, volume, turnover] = node.querySelector('.reading').children;
  function select(i) {
    const p = data.day[i];
    if (!p) return;
    priceDot.setAttribute('cx', fixed(x(i)));
    priceDot.setAttribute('cy', fixed(priceY(p.price)));
    node.querySelector('#cursor').setAttribute('d', `M${x(i)} 12V230`);
    tick.textContent = `${p.time}　${price(code, p.price)}`;
    volume.textContent = `量 ${formatVolume(p.minuteVolume)}手`;
    turnover.textContent = `额 ${formatMoney(p.minuteAmount)}元`;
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
