import {action, amount, codeText, esc, icon, label, pct, price, tone} from './ui.js';

function masthead(s) {
  const unread = s.book.unread;
  const badge = unread ? `<b class="badge">${unread > 99 ? '99+' : unread}</b>` : '';
  const status = s.cnError ? '更新失败' : s.open ? '交易中' : '休市';
  return `<header class="brand"><i>${icon('mark')}</i><h1>摸鱼听盘</h1>
    <button data-act="bell" aria-label="消息，${unread} 条未读">${icon('bell')}${badge}</button>
    ${action('settings', '设置')}</header>
    <section class="market">
      <div class="line"><h2>大盘</h2><button data-act="refresh" class="stamp">
        <span class="${s.open ? 'live' : ''}">${status}</span>${s.cnTime || (s.cnError ? '点此重试' : '正在更新')}${icon('refresh')}
      </button></div>
      <div class="indices">${s.catalog.indices.map(item => index(item, s.quotes[item.code])).join('')}</div>
    </section>`;
}

function index({name, code}, q) {
  return `<button data-act="detail" data-code="${code}" class="index">
    ${esc(name)}<strong class="${tone(q?.pct)}">${price(code, q?.price)}</strong>
    <span class="${tone(q?.pct)}">${pct(q?.pct)}</span></button>`;
}

function sorted(items, order, value) {
  if (!order) return items;
  return [...items].sort((a, b) => {
    const x = value(a), y = value(b);
    if (x == null || y == null) return Number(x == null) - Number(y == null);
    return (x - y) * (order.endsWith('Asc') ? 1 : -1);
  });
}

function sort(key, title, order) {
  const arrow = order === key ? '↓' : order === key + 'Asc' ? '↑' : '⇅';
  return `<button data-act="sort" data-code="${key}" class="${arrow === '⇅' ? '' : 'active'}">
    ${title} ${arrow}</button>`;
}

function watchRow(s, item) {
  const code = item.code, q = s.quotes[code];
  const alarms = s.book.alarms.filter(a => a.code === code).length;
  const hints = [item.large && '大单', item.lock && '封单', alarms && `${alarms} 闹钟`].filter(Boolean);
  const note = q?.side ? `${q.side} ${amount(q.locked)}` : hints.join(' · ');
  return `<div class="watch line">
    <button class="columns" data-act="detail" data-code="${code}">
      <span class="name">${label(item, q)}<small>${codeText(code)}</small></span>
      <span class="quote ${tone(q?.pct)}">${price(code, q?.price)}</span>
      <span><b class="chip ${tone(q?.pct)}">${pct(q?.pct)}</b>${note ? `<small>${note}</small>` : ''}</span>
    </button>${action('edit', '编辑与监控', code)}</div>`;
}

function mine(s, order) {
  const rows = sorted(s.book.stocks, order, item => s.quotes[item.code]?.pct);
  if (!rows.length) return `<div class="empty">还没有自选标的
    <button class="primary" data-act="add">${icon('add')}添加自选</button></div>`;
  return `<div class="columns titles watch-head"><span>名称 / 代码</span><span>现价</span>
    ${sort('mine', '涨跌幅', order)}</div>${rows.map(item => watchRow(s, item)).join('')}`;
}

function sectors(s, order) {
  const read = item => order.startsWith('us') ? s.weighted[item.cn] : s.quotes[item.cn]?.pct;
  const rows = sorted(s.catalog.sectors, order, read);
  const info = s.usError ? '更新失败' : s.session;
  return `<div class="columns titles"><span>板块</span>${sort('cn', 'A 股 ETF', order)}
    ${sort('us', '美股加权', order)}</div>
    <div class="note">A 股 · ${s.open ? '盘中' : '休市'}　 美股 · ${info} ${s.usTime || ''}</div>
    ${rows.map(({name, cn}) => `<button class="columns sector" data-act="detail" data-code="${cn}">
      <span class="name">${esc(name)}<small>${codeText(cn)}</small></span>
      <b class="${tone(s.quotes[cn]?.pct)}">${pct(s.quotes[cn]?.pct)}</b>
      <b class="chip ${tone(s.weighted[cn])}">${pct(s.weighted[cn])}</b></button>`).join('')}`;
}

export function home(s, view) {
  const mineTab = view.tab === 'mine';
  return masthead(s) + `<section class="list">
    <nav><button data-act="mine" aria-pressed="${mineTab}">自选</button>
      <button data-act="sectors" aria-pressed="${!mineTab}">板块</button>
      <span></span>${mineTab ? action('manage', '管理与排序') + action('add', '添加自选') : ''}
    </nav>${mineTab ? mine(s, view.mine) : sectors(s, view.sectors)}</section>`;
}
