import {action, codeText, el, esc, icon, label, lockAmount, pct, price, tone} from './ui.js';

function masthead(s) {
  const unread = s.book.unread;
  const badge = unread ? `<b class="badge">${unread > 99 ? '99+' : unread}</b>` : '';
  const status = s.cnError ? '更新失败' : s.cnSession;
  return `<header class="brand"><i>${icon('mark')}</i><h1>摸鱼听盘</h1>
    <button data-act="bell" aria-label="消息，${unread} 条未读">${icon('bell')}${badge}</button>
    ${action('settings', '设置')}</header>
    <section class="market">
      <div class="line"><h2>大盘</h2><button data-act="refresh" class="stamp">
        <span class="${s.open && !s.cnError ? 'live' : ''}">${status}</span>${s.cnTime || (s.cnError ? '点此重试' : '正在更新')}${icon('refresh')}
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

function watchRow(code) {
  const row = document.createElement('div');
  row.className = 'watch';
  row.dataset.code = code;
  row.innerHTML = `<button class="columns" data-act="detail" data-code="${code}"></button>
    <div class="drawer">
      <button data-act="edit" data-code="${code}">监控</button>
      <button data-act="close" data-code="${code}">移除</button>
    </div>`;
  return row;
}

function watchContent(item, q, hasAlarm) {
  const code = item.code;
  const name = label(item, q);
  const monitored = item.large || item.lock || hasAlarm;
  const title = monitored ? `<span class="monitored"><span>${name}</span>
    <span class="monitor-tag" role="img" aria-label="已开启监控">监</span></span>` : name;
  const color = tone(q?.pct);
  const locked = lockAmount(q);
  const note = locked ? `<small class="lock-amount ${color}">封${locked}</small>` : '';
  return `<span class="name">${title}<small>${codeText(code)}</small></span>
    <span class="quote ${color}">${price(code, q?.price)}</span>
    <span><b class="chip ${color}">${pct(q?.pct)}</b>${note}</span>`;
}

// 按代码复用行，刷新和重新排序时让抽屉跟随原标的。
function updateMine(list, s, order) {
  const rows = sorted(s.book.stocks, order, item => s.quotes[item.code]?.pct);
  if (!rows.length) {
    list.innerHTML = `<div class="empty">还没有自选标的
      <button class="primary" data-act="add">${icon('add')}添加自选</button></div>`;
    return;
  }
  list.querySelector('.empty')?.remove();
  const alarmCodes = new Set(s.book.alarms.map(alarm => alarm.code));
  const existing = new Map();
  for (const row of list.children) existing.set(row.dataset.code, row);
  rows.forEach((item, i) => {
    const row = existing.get(item.code) || watchRow(item.code);
    existing.delete(item.code);
    row.firstElementChild.innerHTML = watchContent(item, s.quotes[item.code], alarmCodes.has(item.code));
    if (list.children[i] !== row) list.insertBefore(row, list.children[i] || null);
  });
  for (const row of existing.values()) row.remove();
}

function sectors(s, order) {
  const read = item => order.startsWith('us') ? s.weighted[item.cn] : s.quotes[item.cn]?.pct;
  const rows = sorted(s.catalog.sectors, order, read);
  return rows.map(({name, cn}) => `<button class="columns sector" data-act="detail" data-code="${cn}">
      <span class="name">${esc(name)}<small>${codeText(cn)}</small></span>
      <b class="${tone(s.quotes[cn]?.pct)}">${pct(s.quotes[cn]?.pct)}</b>
      <b class="${tone(s.weighted[cn])}">${pct(s.weighted[cn])}</b></button>`).join('');
}

function sessions(s) {
  const cn = s.cnError ? '更新失败' : s.cnSession;
  const us = s.usError ? '更新失败' : s.usSession;
  return `<span>A股 <b class="${s.open && !s.cnError ? 'live' : ''}">${cn}</b></span> ·
    <span>美股 <b class="${s.usSession !== '休市' && !s.usError ? 'live' : ''}">${us}</b></span>`;
}

function listHeader(s, view) {
  if (view.tab === 'mine') {
    if (!s.book.stocks.length) return '';
    return `<div class="columns titles"><span>名称 / 代码</span><span>现价</span>
      ${sort('mine', '涨跌幅', view.mine)}</div>`;
  }
  return `<div class="columns titles"><span>板块</span>${sort('cn', 'A 股', view.sectors)}
    ${sort('us', '美股', view.sectors)}</div>`;
}

export function home(view) {
  const mineTab = view.tab === 'mine';
  return `<div id="overview"></div><section class="list">
    <nav><button data-act="mine" aria-pressed="${mineTab}">自选</button>
      <button data-act="sectors" aria-pressed="${!mineTab}">板块</button>
      <span></span>${mineTab ? action('manage', '管理与排序') + action('add', '添加自选') :
        '<button id="sessions" data-act="sessions" title="查看行情更新时间"></button>'}
    </nav>
    <div id="listHeader"></div>
    <div id="rows" data-tab="${view.tab}" aria-label="${mineTab ? '自选' : '板块'}列表"></div>
  </section>`;
}

// 行情刷新时保留滚动容器，避免打断手指滑动和惯性滚动。
export function updateHome(s, view) {
  el('overview').innerHTML = masthead(s);
  el('listHeader').innerHTML = listHeader(s, view);
  if (view.tab === 'mine') updateMine(el('rows'), s, view.mine);
  else {
    el('sessions').innerHTML = sessions(s);
    el('rows').innerHTML = sectors(s, view.sectors);
  }
}
