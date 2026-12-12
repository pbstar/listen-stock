import {fixed, formatMoney, formatVolume, pct, price, tone} from './ui.js';

const slots = Array.from({length: 242}, (_, i) => {
  const m = i < 121 ? 570 + i : 780 + i - 121;
  return String(Math.floor(m / 60)).padStart(2, '0') + String(m % 60).padStart(2, '0');
});

function parseDay(day) {
  const values = new Map();
  for (const raw of day.data || []) {
    const [time, p, v, a] = String(raw).trim().split(/\s+/);
    if (!(+p > 0) || ![+p, +v, +a].every(Number.isFinite)) continue;
    values.set(time, {price: +p, volume: +v, amount: +a});
  }
  return slots.map(t => values.get(t));
}

// 用累计额求相邻三个交易分钟的增量，午休两侧也是相邻的交易分钟。
function windowAmount(day, i) {
  const before = i < 2 ? 0 : day[i - 2]?.amount;
  const end = day[Math.min(i + 1, slots.length - 1)]?.amount;
  return before >= 0 && end >= before ? end - before : null;
}

function relative(days, i) {
  const current = windowAmount(days[0], i);
  if (current == null) return null;
  const samples = days.slice(1).map(day => windowAmount(day, i)).filter(v => v != null);
  const total = samples.reduce((sum, v) => sum + v, 0);
  return total > 0 ? current * samples.length / total : null;
}

// 跳过盘前空白日期，以图上交易日为基准取前四个有效交易日。
function tradingDays(raw) {
  const days = [];
  for (const row of raw) {
    if (!/^\d{8}$/.test(row.date) || !Array.isArray(row.data)) continue;
    const day = parseDay(row);
    if (day.some(Boolean)) days.push({date: row.date, day});
    if (days.length === 5) break;
  }
  return days;
}

export function series(raw) {
  const rows = tradingDays(raw);
  if (!rows.length) return null;
  const days = rows.map(row => row.day);
  const day = days[0];
  const stamp = String(rows[0].date).replace(/^(....)(..)(..)$/, '$1-$2-$3');
  let prev = null, last = 0, previous = null, latestAverage = 0;
  day.forEach((p, i) => {
    if (!p) return;
    p.minuteVolume = Math.max(0, p.volume - (prev?.volume ?? 0));
    p.minuteAmount = Math.max(0, p.amount - (prev?.amount ?? 0));
    if (p.volume > 0 && p.amount > 0) {
      p.average = p.amount / (p.volume * 100);
      latestAverage = p.average;
    }
    prev = p;
    last = i;
    if (p.amount > 0) previous = days[1]?.[i]?.amount;
    p.ratio = relative(days, i);
  });
  // 指数的点位与按成交量折算的价格可能不在同一量级。
  const lastPrice = day[last].price;
  const withAverage = latestAverage > lastPrice * .2 && latestAverage < lastPrice * 5;
  return {day, stamp, last, previous, withAverage};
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
  const svg = `<path class="grid" d="M0 12H320M0 45H320M0 113H320M0 146H320M0 170H320M0 230H320M160 12V230"/>
    <path class="baseline" d="M0 79H320"/>
    <text y="10">${price(code, close + range)}</text><text y="76">${price(code, close)}</text>
    <text y="158">${price(code, close - range)}</text>
    ${path(day, 'price', y)}<circle class="price-dot" r="2.5"/>
    ${volume(day, close)}${ratioOverlay(day)}
    <path class="cursor" d=""/>`;
  return {svg, y};
}

function mountChart(node) {
  node.innerHTML = `<div class="line"><h2>分时</h2><small></small></div>
    <p class="legend">成交量</p>
    <svg viewBox="0 0 320 233" class="plot" role="img" aria-label="分时价格、分钟成交量和成交额"></svg>
    <div class="line times">09:30<span>11:30 / 13:00</span>15:00</div>
    <div class="reading">
      <div class="prices"><span></span><span></span><span></span><span></span></div>
      <div class="trades"><span></span><span></span><span></span></div>
    </div>`;
}

export function chart(node, data, code, close) {
  // 保留接收手势的 SVG，刷新时只换图形，手指下的分钟和读数位置不变。
  if (!node.querySelector('.plot')) mountChart(node);
  const plot = node.querySelector('.plot');
  const {svg, y} = drawing(data, code, close);
  node.querySelector('small').textContent = data.stamp;
  plot.innerHTML = svg;
  bindCursor(plot, data, y, readout(node, data, code, close));
}

function readout(node, data, code, close) {
  const [time, current, change, average, quantity, money, ratio] = node.querySelectorAll('.reading span');
  node.querySelector('.prices').classList.toggle('no-average', !data.withAverage);
  average.hidden = !data.withAverage;
  return (i, inspecting) => {
    const point = data.day[i];
    const move = point && close > 0 ? (point.price - close) * 100 / close : null;
    time.textContent = slots[i].slice(0, 2) + ':' + slots[i].slice(2);
    current.textContent = price(code, point?.price);
    change.textContent = pct(move);
    change.className = tone(move);
    average.textContent = point?.average ? '均 ' + price(code, point.average) : '';
    quantity.textContent = point ? '量 ' + formatVolume(point.minuteVolume) : '';
    money.textContent = point ? '额 ' + formatMoney(point.minuteAmount) : '';
    const value = point?.ratio == null ? '—' : fixed(point.ratio) + '×';
    ratio.textContent = inspecting && point ? '实时额比 ' + value : '';
  };
}

function bindCursor(plot, data, priceY, read) {
  const dot = plot.querySelector('.price-dot');
  const cursor = plot.querySelector('.cursor');
  function select(index) {
    const i = index ?? data.last;
    const point = data.day[i];
    dot.setAttribute('visibility', point ? 'visible' : 'hidden');
    if (point) {
      dot.setAttribute('cx', fixed(x(i)));
      dot.setAttribute('cy', fixed(priceY(point.price)));
    }
    cursor.setAttribute('d', `M${x(i)} 12V230`);
    read(i, index != null);
  }
  const inspect = event => {
    const rect = plot.getBoundingClientRect();
    const slot = Math.round((event.clientX - rect.left) * (slots.length - 1) / rect.width);
    const i = Math.max(0, Math.min(slots.length - 1, slot));
    if (plot.dataset.slot === String(i)) return;
    plot.dataset.slot = String(i);
    select(i);
  };
  plot.onpointerdown = plot.onpointermove = inspect;
  plot.onpointerleave = plot.onpointerup = plot.onpointercancel = () => {
    delete plot.dataset.slot;
    select(null);
  };
  select(plot.dataset.slot == null ? null : Number(plot.dataset.slot));
}
