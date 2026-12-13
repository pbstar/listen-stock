import {port} from './port.js';
import {el, field, toast} from './ui.js';
import {home, updateHome} from './home.js';
import {openGlobal} from './global.js';
import {detail, openDetail} from './detail.js';
import {addAlarm, chooseAlarm, pickAlarm, settings, syncSettings} from './settings.js';
import {confirmRemoval, manage, messages, results, search, updateManage} from './screens.js';

const page = el('page');
const lastTab = localStorage.getItem('tab');
const view = {
  tab: lastTab === 'sectors' || lastTab === 'global' ? lastTab : 'mine',
  mine: localStorage.getItem('mine') || '',
  sectors: localStorage.getItem('sectors') ?? 'cn',
};
const stack = [];
const offsets = {mine: 0, sectors: 0, global: 0};
let state, screen = 'home', code = '', controller, matches, unread, searchId = 0;
let touchedRow, swipeStart;
const stocks = () => state.book.stocks;
const screens = {
  home: () => home(view),
  settings: () => settings(state),
  bell: () => messages(state, unread),
  manage,
  add: search,
  detail: () => detail(code),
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
    if (view.tab === 'global') controller = openGlobal(state.catalog.global);
    el('rows').scrollTop = offsets[view.tab];
  }
  if (screen === 'settings') syncSettings(state);
  if (screen === 'manage') updateManage(state);
  let needsUs = screen === 'home' && view.tab === 'sectors';
  if (screen === 'detail') {
    controller = openDetail(code, state);
    needsUs = !!controller.sector;
  }
  // 首屏恢复和切换首页 Tab 都会走 render，但不会走 show。
  port.screen(screen, needsUs);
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
  const dialog = document.querySelector('dialog[open]');
  if (dialog instanceof HTMLDialogElement) return dialog.close();
  if (stack.length) show(...stack.pop());
}

// 系统边缘手势接管时会取消触摸，页面只处理完整的单指左滑。
document.addEventListener('touchstart', event => {
  swipeStart = null;
  if (!stack.length || event.touches.length !== 1) return;
  if (!(event.target instanceof Element) || event.target.closest('.plot, .reading, input, select, .picker, textarea')) return;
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

// 行情快照到达时不替换编辑表单，否则会清空草稿并收起输入法。
function sync() {
  if (!page.dataset.screen) return render();
  if (screen === 'home') return updateHome(state, view);
  if (screen === 'manage') return updateManage(state);
  if (screen === 'detail') controller.update(state);
  if (screen === 'settings') syncSettings(state);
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

async function toggleVoice() {
  const enabled = !state.book.voice;
  if (!await change('voice', {enabled})) return;
  const active = Object.values(state.book.monitor).some(group => group.enabled);
  if (enabled && !active) return toast('语音已开启，请在设置中启用监控');
  toast(enabled ? '已开启监控语音播报' : '已关闭语音播报');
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
  back, sort, join, remove, voice: toggleVoice,
  pick: id => pickAlarm(state, id),
  choose: value => chooseAlarm(state, value),
  cancel: id => change('cancel', id),
  up: symbol => move(symbol, -1),
  down: symbol => move(symbol, 1),
  mine: () => { preference('tab', 'mine'); render(); },
  sectors: () => { preference('tab', 'sectors'); render(); },
  global: () => { preference('tab', 'global'); render(); },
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
  if (!(button instanceof HTMLButtonElement) || button.matches(':disabled')) return;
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
  if (!(input instanceof HTMLInputElement || input instanceof HTMLSelectElement)) return;
  const {group, option} = input.dataset;
  if (!group) return;
  const value = input instanceof HTMLSelectElement ? Number(input.value) : input.checked;
  if (!await change('monitor', {group, option, value}) && input.isConnected) syncSettings(state);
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

page.addEventListener('submit', event => {
  event.preventDefault();
  if (!(event.target instanceof HTMLFormElement)) return;
  const id = event.target.id;
  if (id === 'search') lookup();
  if (id === 'alarmForm') addAlarm(state, change);
});

window.portState = json => { state = JSON.parse(json); sync(); };
window.portVisibility = visible => controller?.show(visible);
window.portMessages = () => go('bell');
window.portBack = back;
window.portError = toast;
port.ready();
