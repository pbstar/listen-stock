import {port} from './port.js';
import {el, price, decimals, toast} from './ui.js';
import {home, updateHome} from './home.js';
import {detail, openDetail} from './detail.js';
import {alarmList, confirmRemoval, edit, manage, messages, results, search, settings} from './screens.js';

const page = el('page');
const field = id => /** @type {HTMLInputElement | HTMLSelectElement} */ (el(id));
const view = {
  tab: localStorage.getItem('tab') === 'sectors' ? 'sectors' : 'mine',
  mine: localStorage.getItem('mine') || '',
  sectors: localStorage.getItem('sectors') ?? 'cn',
};
const stack = [];
const offsets = {mine: 0, sectors: 0};
let state, screen = 'home', code = '', controller, matches, unread, searchId = 0;
let touchedRow, swipeStart;
const stocks = () => state.book.stocks;
const screens = {
  home: () => home(view),
  settings: () => settings(state),
  bell: () => messages(state, unread),
  manage: () => manage(state),
  add: search,
  detail: () => detail(code),
  edit: () => edit(state, code),
  close: () => confirmRemoval(state, code),
};

function render() {
  controller?.close();
  controller = null;
  touchedRow = null;
  const rows = el('rows');
  if (rows) offsets[rows.dataset.tab] = rows.scrollTop;
  page.dataset.screen = screen;
  page.innerHTML = screens[screen]();
  if (screen === 'home') {
    updateHome(state, view);
    el('rows').scrollTop = offsets[view.tab];
  }
  if (screen === 'detail') controller = openDetail(code, state);
  // 首屏恢复和切换首页 Tab 都会走 render，但不会走 show。
  port.screen(screen, screen === 'home' ? view.tab === 'sectors' : !!controller?.sector);
  if (screen === 'add') {
    matches = [];
    field('keyword').focus();
  }
}

function show(next, symbol = '', y = 0) {
  screen = next;
  code = symbol;
  searchId++;
  if (screen === 'bell') unread = state.book.unread;
  swipeStart = null;
  document.documentElement.classList.toggle('detail-page', screen === 'detail');
  render();
  window.scrollTo(0, y);
  if (screen === 'bell' && unread) port.change('read', '');
}

function go(next, symbol) {
  if (!state || next === screen) return;
  stack.push([screen, code, scrollY]);
  show(next, symbol);
}

function back() {
  if (stack.length) show(...stack.pop());
}

// 系统边缘手势接管时会取消触摸，页面只处理完整的单指左滑。
document.addEventListener('touchstart', event => {
  swipeStart = null;
  if (!stack.length || event.touches.length !== 1) return;
  if (!(event.target instanceof Element) || event.target.closest('.plot, input, select, textarea')) return;
  const {clientX, clientY} = event.touches[0];
  swipeStart = {x: clientX, y: clientY, scrollY};
}, {passive: true});

document.addEventListener('touchcancel', () => { swipeStart = null; }, {passive: true});

document.addEventListener('touchend', event => {
  const start = swipeStart;
  swipeStart = null;
  if (!start || event.touches.length || Math.abs(scrollY - start.scrollY) > 8) return;
  const end = event.changedTouches[0];
  const left = start.x - end.clientX;
  if (left < 64 || left < 2 * Math.abs(end.clientY - start.y)) return;
  if (event.cancelable) event.preventDefault();
  back();
}, {passive: false});

function syncVoice(enabled) {
  el('voiceOptions').toggleAttribute('disabled', !enabled);
  el('voiceStatus').textContent = enabled ? state.speechStatus : '';
}

// 行情快照到达时不替换编辑表单，否则会清空草稿并收起输入法。
function sync() {
  if (!page.dataset.screen) return render();
  if (screen === 'home') return updateHome(state, view);
  if (screen === 'manage') return render();
  if (screen === 'detail') controller.update(state);
  if (screen === 'edit') {
    el('current').textContent = '现价 ' + price(code, state.quotes[code]?.price);
    el('alarms').innerHTML = alarmList(state, code);
  }
  if (screen === 'settings') syncVoice(state.book.voice.enabled);
  if (screen === 'bell' && state.book.unread) {
    unread += state.book.unread;
    render();
    port.change('read', '');
  }
}

function preference(key, value) {
  view[key] = value;
  localStorage.setItem(key, value);
}

async function change(action, data) {
  const ok = await port.change(action, data);
  if (!ok) toast('保存失败，请检查配置后重试');
  return !!ok;
}

function updateStock(patch) {
  return change('stocks', stocks().map(item => item.code === code ? {...item, ...patch} : item));
}

async function join(symbol) {
  if (stocks().some(item => item.code === symbol)) return;
  const name = controller?.name() || matches?.find(item => item.code === symbol)?.name;
  if (!name || !await change('stocks', [...stocks(), {code: symbol, name}])) return;
  toast('已加入自选');
  if (screen === 'add') el('results').innerHTML = results(matches, stocks());
}

async function remove(symbol) {
  if (!await change('stocks', stocks().filter(item => item.code !== symbol))) return;
  if (screen === 'close') back();
}

function move(symbol, delta) {
  const rows = [...stocks()];
  const i = rows.findIndex(item => item.code === symbol);
  if (i < 0 || !rows[i + delta]) return;
  rows.splice(i + delta, 0, rows.splice(i, 1)[0]);
  preference('mine', '');
  change('stocks', rows);
}

function sort(key) {
  const current = view[view.tab];
  preference(view.tab, current === key ? key + 'Asc' : current === key + 'Asc' ? '' : key);
  updateHome(state, view);
  el('rows').scrollTop = 0;
}

const actions = {
  back, sort, join, remove,
  cancel: id => change('cancel', id),
  up: symbol => move(symbol, -1),
  down: symbol => move(symbol, 1),
  mine: () => { preference('tab', 'mine'); render(); },
  sectors: () => { preference('tab', 'sectors'); render(); },
  sessions: () => toast(`A股更新 ${state.cnTime || '—'} · 美股更新 ${state.usTime || '—'}`),
  refresh: () => { port.refresh(); controller?.refresh(); toast('正在更新行情'); },
};

page.addEventListener('pointerdown', event => {
  if (screen !== 'home' || view.tab !== 'mine' || !(event.target instanceof Element)) return;
  const current = event.target.closest('.watch');
  if (touchedRow && touchedRow !== current) touchedRow.scrollLeft = 0;
  touchedRow = current;
});

page.addEventListener('click', event => {
  if (!(event.target instanceof Element)) return;
  const button = event.target.closest('button[data-act]');
  if (!(button instanceof HTMLButtonElement)) return;
  const row = button.closest('.watch');
  if (row?.scrollLeft && button.matches('.columns')) {
    row.scrollLeft = 0;
    return;
  }
  const {act, code: symbol} = button.dataset;
  if (actions[act]) actions[act](symbol);
  else go(act, symbol);
});

page.addEventListener('change', async event => {
  const input = event.target;
  if (!(input instanceof HTMLInputElement)) return;
  const {flag, voice} = input.dataset;
  if (flag && !await updateStock({[flag]: input.checked})) input.checked = !input.checked;
  if (!voice) return;
  const prefs = {...state.book.voice, [voice]: input.checked};
  if (voice === 'enabled') syncVoice(input.checked);
  if (!await change('voice', prefs) && input.isConnected) {
    input.checked = state.book.voice[voice];
    syncVoice(state.book.voice.enabled);
  }
});

async function lookup() {
  const key = field('keyword').value.trim().toLowerCase();
  if (!key) return;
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

async function addAlarm() {
  const input = field('target'), raw = input.value.trim();
  const above = field('direction').value === 'above';
  const target = Number(raw), current = state.quotes[code]?.price;
  if (!/^\d+(\.\d+)?$/.test(raw) || !Number.isFinite(target) || target <= 0 ||
      (raw.split('.')[1] || '').length > decimals(code)) {
    return toast(`请输入正数，最多 ${decimals(code)} 位小数`);
  }
  if (current && (above ? target <= current : target >= current)) {
    return toast(above ? '目标价须高于现价' : '目标价须低于现价');
  }
  const same = a => a.code === code && a.above === above && a.target === target;
  if (state.book.alarms.some(same)) return toast('已设置相同闹钟');
  if (await change('alarm', {above, target, code})) input.value = '';
}

page.addEventListener('submit', event => {
  event.preventDefault();
  if (!(event.target instanceof HTMLFormElement)) return;
  const id = event.target.id;
  if (id === 'search') lookup();
  if (id === 'alarmForm') addAlarm();
});

window.portState = json => { state = JSON.parse(json); sync(); };
window.portVisibility = visible => controller?.show(visible);
window.portMessages = () => go('bell');
window.portBack = back;
window.portError = toast;
port.ready();
