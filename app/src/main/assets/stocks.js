import {port} from './port.js';
import {el, field, toast} from './ui.js';
import {removalDialog, results} from './screens.js';

let matches, searchId = 0;

export function resetSearch() {
  searchId++;
  matches = [];
}

export function stockActions(current, change, confirm, saveSort) {
  async function join(code) {
    const {state, controller} = current();
    if (state.book.stocks.some(item => item.code === code)) return;
    const name = controller?.name?.() || matches?.find(item => item.code === code)?.name;
    if (!name || !await change('addStock', {code, name})) return;
    toast('已加入自选');
    if (el('results')) el('results').innerHTML = results(matches, current().state.book.stocks);
  }

  function close(code) {
    confirm(removalDialog(current().state, code), () => change('removeStock', {code}));
  }

  async function move(code, delta) {
    if (await change('moveStock', {code, delta})) saveSort('mine', '');
  }

  return {join, close, up: code => move(code, -1), down: code => move(code, 1),
    lookup: () => lookup(() => current().state.book.stocks)};
}

async function lookup(stocks) {
  const key = field('keyword').value.trim().toLowerCase();
  if (!key) return toast('请输入标的名称或代码');
  const id = ++searchId;
  el('results').textContent = '正在搜索…';
  let rows = await port.query('search', key);
  if (id !== searchId) return;
  if (/^(sh|sz|bj)\d{6}$/.test(key) && !rows?.some(item => item.code === key)) {
    const q = await port.query('detail', key);
    if (q) rows = [{code: key, name: q.name}, ...(rows || [])];
  }
  if (id !== searchId) return;
  matches = rows;
  el('results').innerHTML = results(rows, stocks());
}
