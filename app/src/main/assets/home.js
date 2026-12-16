import {action, changeCell, codeText, el, esc, icon, label, lockAmount, pct, pctTone, price, updateHtml} from './ui.js';

function masthead(s) {
  const unread = s.book.unread;
  const badge = unread ? `<b class="badge">${unread > 99 ? '99+' : unread}</b>` : '';
  const speaking = s.book.voice;
  return `<header class="brand"><i>${icon('mark')}</i><h1>摸鱼听盘</h1>
    <button data-act="voice" role="switch" aria-label="语音播报" aria-checked="${speaking}" class="${speaking ? 'active' : ''}">
      ${icon(speaking ? 'speaker' : 'muted')}</button>
    <button data-act="bell" aria-label="消息，${unread} 条未读">${icon('bell')}${badge}</button>
    ${action('settings', '设置')}</header>
    ${speaking && s.speechStatus ? `<p class="speech-status">${esc(s.speechStatus)}</p>` : ''}`;
}

function market(s) {
  const status = s.cnError ? '更新失败' : s.cnSession;
  const time = s.cnTime || (s.cnError ? '点此重试' : '正在更新');
  return `<div class="line"><h2>大盘</h2><button data-act="refresh" class="stamp">
    <span class="${s.open && !s.cnError ? 'live' : ''}">${status}</span>${time}${icon('refresh')}
    </button></div>
    <div class="indices">${s.catalog.indices.map(item => index(item, s.quotes[item.code])).join('')}</div>`;
}

function index({name, code}, q) {
  const color = pctTone(q?.pct);
  return `<button data-act="detail" data-code="${code}" class="index">
    ${esc(name)}${q?.stale ? '·旧' : ''}<strong class="${color}">${price(code, q?.price)}</strong>
    <span class="${color}">${pct(q?.pct)}</span></button>`;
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

function createRow(code, mine) {
  const button = document.createElement('button');
  button.className = mine ? 'columns' : 'columns sector';
  button.dataset.code = code;
  button.dataset.act = 'detail';
  if (!mine) return button;
  const row = document.createElement('div');
  row.className = 'watch';
  row.dataset.code = code;
  row.innerHTML = `<button class="delete" data-act="close" data-code="${code}" aria-haspopup="dialog">移除</button>`;
  row.prepend(button);
  return row;
}

function watchContent(item, q) {
  const code = item.code;
  const color = pctTone(q?.pct);
  const locked = lockAmount(q);
  const note = locked ? `<small class="lock-amount ${color}">封${locked}</small>` : '';
  return `<span class="name">${label(item, q)}<small>${codeText(code)}${q?.stale ? ' · 旧报价' : ''}</small></span>
    <span class="quote ${color}">${price(code, q?.price)}</span>
    ${changeCell(q?.pct, note)}`;
}

function sectorContent({name, cn}, s) {
  return `<span class="name">${esc(name)}<small>${codeText(cn)}${s.quotes[cn]?.stale ? ' · 旧报价' : ''}</small></span>
    ${changeCell(s.quotes[cn]?.pct)}${changeCell(s.weighted[cn])}`;
}

// 两个列表均按代码复用节点，排序时抽屉跟随原标的。
function updateRows(list, s, view) {
  const mine = view.tab === 'mine', order = view[view.tab];
  const rows = mine ? sorted(s.book.stocks, order, item => s.quotes[item.code]?.pct) :
    sorted(s.catalog.sectors, order, item => order.startsWith('us') ? s.weighted[item.cn] : s.quotes[item.cn]?.pct);
  if (!rows.length) {
    if (list.querySelector('.empty')) return;
    list.innerHTML = `<div class="empty">还没有自选标的
      <button class="primary" data-act="add">${icon('add')}加入自选</button></div>`;
    return;
  }
  list.querySelector('.empty')?.remove();
  const existing = new Map();
  for (const row of list.children) existing.set(row.dataset.code, row);
  rows.forEach((item, i) => {
    const code = mine ? item.code : item.cn;
    const row = existing.get(code) || createRow(code, mine);
    existing.delete(code);
    if (mine) updateHtml(row.firstElementChild, watchContent(item, s.quotes[code]));
    else updateHtml(row, sectorContent(item, s));
    if (list.children[i] !== row) list.insertBefore(row, list.children[i] || null);
  });
  for (const row of existing.values()) row.remove();
}

function usStatus(s) {
  const live = s.usSession !== '休市' && !s.usError;
  return `美股 <b class="${live ? 'live' : ''}">${s.usError ? '更新失败' : s.usSession}</b>`;
}

function listHeader(s, view) {
  if (view.tab === 'global') {
    return '<div class="columns titles"><span>名称</span><span>现价</span><span>涨跌幅</span></div>';
  }
  if (view.tab === 'mine') {
    if (!s.book.stocks.length) return '';
    return `<div class="columns titles"><span>名称 / 代码</span><span>现价</span>
      ${sort('mine', '涨跌幅', view.mine)}</div>`;
  }
  return `<div class="columns titles"><span>板块</span>${sort('cn', 'A 股', view.sectors)}
    ${sort('us', '美股', view.sectors)}</div>`;
}

function tools(tab) {
  if (tab === 'mine') return action('manage', '管理与排序') + action('add', '加入自选');
  if (tab === 'sectors') return '<span id="usStatus"></span>';
  return `<div class="global-switch" role="group" aria-label="全球行情分类">
    <button data-act="group" data-code="indices">全球股指</button>
    <button data-act="group" data-code="commodities">大宗商品</button>
  </div>`;
}

export function home({tab}) {
  const tabs = {mine: '自选', sectors: '板块', global: '全球'};
  return `<div id="overview"><div id="masthead"></div><section class="market" id="market"></section></div>
    <section class="list">
    <nav>${Object.entries(tabs).map(([key, name]) =>
      `<button data-act="tab" data-code="${key}" aria-pressed="${key === tab}">${name}</button>`).join('')}
      ${tools(tab)}
    </nav>
    <div id="listHeader"></div>
    <div id="rows" data-tab="${tab}" aria-label="${tabs[tab]}列表"></div>
  </section>`;
}

export function updateHome(s, view) {
  updateHtml(el('masthead'), masthead(s));
  updateHtml(el('market'), market(s));
  updateHtml(el('listHeader'), listHeader(s, view));
  if (view.tab === 'global') return;
  if (view.tab === 'sectors') updateHtml(el('usStatus'), usStatus(s));
  updateRows(el('rows'), s, view);
}
