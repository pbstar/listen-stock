import {indices, priceText, percent} from './market.js';
export const byId = id => document.getElementById(id);

function element(tag, text, className) {
  const node = document.createElement(tag);
  node.textContent = text;
  if (className) node.className = className;
  return node;
}

function changeClass(value) {
  return value > 0 ? 'up' : value < 0 ? 'down' : '';
}

const formatter = new Intl.DateTimeFormat('zh-CN', {timeZone: 'Asia/Shanghai',
  month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit',
  hour12: false});

function row(stock, book, now) {
  const q = book.quotes.get(stock.code);
  const wrap = element('article', '', 'stock');
  const info = element('div', '', 'row');
  const identity = element('div', '', 'identity');
  identity.append(element('strong', q?.name || stock.code), element('small', stock.code.toUpperCase()));
  const quote = element('div', '', 'quote');
  quote.append(element('strong', q ? priceText(q) : '—'),
    element('span', q ? percent(q.change) : '—', changeClass(q?.change)));
  info.append(identity, quote);
  const stamp = q ? (book.valid(stock.code, now) ? '报价 ' : '旧报价 ') + formatter.format(q.time) : '暂无报价';
  const actions = element('div', '', 'actions');
  const r = stock.rule;
  const ruleName = r ? (r.field === 'price' ? '现价' : '涨跌幅') + (r.direction === 'above' ? ' ≥ ' : ' ≤ ')
    + r.value + (r.field === 'price' ? ' 元' : '%') : '设置提醒';
  for (const [action, label] of [['rule', ruleName], ['remove', '移除']]) {
    const button = element('button', label);
    button.dataset.code = stock.code;
    button.dataset.action = action;
    actions.append(button);
  }
  wrap.append(info, element('small', stamp + (q ? '（北京时间）' : '')), actions);
  return wrap;
}

export function renderBook(book, now) {
  byId('indices').replaceChildren(...indices.map(([code, name]) => {
    const q = book.quotes.get(code);
    const value = q ? percent(q.change) + (book.valid(code, now) ? '' : '（旧）') : '—';
    const node = element('span', name + ' ');
    node.append(element('strong', value, changeClass(q?.change)));
    return node;
  }));
  const rows = book.stocks.map(stock => row(stock, book, now));
  byId('stocks').replaceChildren(...(rows.length ? rows : [element('p', '自选为空，点击「添加」关注股票。')]));
}

export function displayAlerts(messages) {
  byId('messages').hidden = messages.length === 0;
  byId('messages').querySelector('ul').replaceChildren(...messages.map(text => element('li', text)));
}
