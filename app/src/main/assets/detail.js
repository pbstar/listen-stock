import {port} from './port.js';
import {chart, series} from './chart.js';
import {action, codeText, el, esc, field, fixed, formatMoney, formatVolume, header, lockAmount,
  pct, pctTone, price, updateHtml} from './ui.js';

function metrics(code, q, data, live) {
  const items = [
    ['今开', price(code, q.open)], ['最高', price(code, q.high)], ['最低', price(code, q.low)],
    ['昨收', price(code, q.close)], ['成交量(手)', formatVolume(q.volume)], ['成交额', formatMoney(q.amount)],
    ['昨日同期额', formatMoney(data?.previous)],
    ['换手率', q.turnover == null ? '—' : fixed(q.turnover) + '%'],
    ['市盈率', fixed(q.pe)], ['总市值', q.cap > 0 ? formatMoney(q.cap) : '—'],
  ];
  // 盘口与详情独立刷新，开板或跨交易日后不能沿用旧封单。
  const locked = lockAmount(live);
  if (locked && live.price === q.price && live.time.slice(0, 10) === q.time.slice(0, 10)) {
    items.push(['封单', locked]);
  }
  return items.map(([k, v]) => `<div><small>${k}</small>${v}</div>`).join('');
}

export function detail(code) {
  return header('标的详情', action('refresh', '刷新详情')) +
    `<section class="panel" id="summary"></section>
    <section class="panel" id="chart">正在加载分时…</section>
    <section class="panel metrics" id="metrics"></section>
    <button class="wide primary" data-act="join" id="follow" data-code="${code}"></button>`;
}

function summary({state: s, code, sector, failed, stale, data}, q) {
  const stock = s.book.stocks.find(item => item.code === code);
  const name = q.name || stock?.name || sector?.name || codeText(code);
  const error = q.stale ? '旧报价' : failed ? '详细行情更新失败' : stale ? '分时更新失败' : '';
  const button = field('follow');
  button.textContent = stock ? '已加入自选' : '加入自选';
  button.disabled = !!stock || !q.name;
  return `<div class="line"><h2>${esc(name)}</h2><small>${codeText(code)}</small></div>
    <div class="ticker ${pctTone(q.pct)}"><strong>${price(code, q.price)}</strong>${pct(q.pct)}</div>
    <small>${esc(q.time || data?.stamp || '暂无报价')} ${error}</small>
    ${sector ? `<p>${esc(sector.name)} · 美股 ${pct(s.weighted[code])}</p>` : ''}`;
}

function render(model) {
  const {state, code, full} = model;
  const live = state.quotes[code];
  const fresh = live && (!full || live.time >= full.time) ? live : full;
  const date = fresh?.time.slice(0, 10);
  // 新交易日的首笔报价可能比完整行情和分时先到，不能拼接前一日的指标。
  const q = {...(full?.time.slice(0, 10) === date ? full : null), ...fresh};
  if (model.data && fresh?.traded && date && model.data.stamp < date) {
    model.data = null;
    el('chart').textContent = '暂无当日分时数据';
  }
  const data = model.data;
  updateHtml(el('summary'), summary(model, q));
  updateHtml(el('metrics'), metrics(code, q, data, live));
  if (data && model.lastClose !== q.close) {
    chart(el('chart'), data, code, q.close);
    model.lastClose = q.close;
  }
}

async function quote(model) {
  if (model.loading) return;
  const open = model.state.open;
  model.loading = true;
  const result = await port.query('detail', model.code);
  model.loading = false;
  if (!model.active) return;
  if (model.visible && model.state.open !== open) return quote(model);
  model.failed = !result;
  if (result) model.full = result;
  render(model);
}

async function minutes(model) {
  if (model.plotting) return;
  const open = model.state.open;
  model.plotting = true;
  const raw = await port.query('minutes', model.code);
  model.plotting = false;
  if (!model.active) return;
  if (model.visible && model.state.open !== open) return minutes(model);
  model.stale = !raw;
  if (raw) model.data = series(raw);
  model.lastClose = NaN;
  if (!model.data) el('chart').textContent = model.stale ? '分时获取失败，点右上角重试' : '暂无分时数据';
  render(model);
}

export function openDetail(code, state) {
  const sector = state.catalog.sectors.find(item => item.cn === code);
  const model = {code, state, sector, active: true, visible: true, full: null};
  let quoteTimer, chartTimer;
  const pause = () => { clearInterval(quoteTimer); clearInterval(chartTimer); };
  function refresh() {
    pause();
    if (!model.visible) return;
    quote(model);
    minutes(model);
    if (!model.state.open) return;
    quoteTimer = setInterval(quote, 15000, model);
    chartTimer = setInterval(minutes, 30000, model);
  }
  render(model);
  refresh();
  return {
    sector,
    name: () => model.full?.name || model.state.quotes[code]?.name,
    update(next) {
      const changed = model.state.open !== next.open;
      model.state = next;
      render(model);
      if (changed) refresh();
    },
    show(value) { model.visible = value; refresh(); },
    refresh,
    close() { model.active = false; pause(); },
  };
}
