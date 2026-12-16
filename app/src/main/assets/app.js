import {parseResult, port} from './port.js';
import {el, field, openDialog, toast} from './ui.js';
import {home, updateHome} from './home.js';
import {openGlobal} from './global.js';
import {detail, openDetail} from './detail.js';
import {setupUpdates} from './update.js';
import {batteryDialog, monitorHint, pickInterval, settings, syncSettings, updateSettings} from './settings.js';
import {addAlarm, alarms, deleteAlarm, openAlarmForm, pickStock, updateAlarms} from './alarms.js';
import {manage, messages, removalDialog, results, search, updateManage, updateMessages} from './screens.js';

const page = /** @type {HTMLElement} */ (el('page'));
const view = {
  tab: 'mine',
  global: 'indices',
  mine: localStorage.getItem('mine') || '',
  sectors: localStorage.getItem('sectors') ?? 'cn',
};
const stack = [];
const offsets = {mine: 0, sectors: 0, global: 0};
let state, screen = 'home', code = '', controller, matches, searchId = 0;
let touchedRow, swipeStart;
const stocks = () => state.book.stocks;

function activeDialog() {
  // 标的选择会叠在添加闹钟弹窗上，返回时先关最上层。
  const dialogs = page.querySelectorAll('dialog[open]');
  return dialogs[dialogs.length - 1];
}

const updates = setupUpdates(syncNavigation, () => screen === 'home' && state?.open === false && !activeDialog());
const screens = {
  home: () => home(view),
  settings: () => settings(state),
  alarms,
  bell: messages,
  manage,
  add: search,
  detail: () => detail(code),
};

function syncNavigation() {
  const quotes = screen === 'home' ? view.tab : screen === 'detail' ? code : screen;
  port.screen(stack.length > 0 || !!activeDialog(), quotes);
}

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
    if (view.tab === 'global') controller = openGlobal(state, view.global);
    el('rows').scrollTop = offsets[view.tab];
  }
  if (screen === 'settings') {
    syncSettings(state);
    updateSettings(state);
  }
  if (screen === 'manage') updateManage(state);
  if (screen === 'alarms') updateAlarms(state);
  if (screen === 'detail') controller = openDetail(code, state);
  syncNavigation();
  updates.sync();
  if (screen === 'add') {
    matches = [];
    field('keyword').focus();
  }
}

function show(next, symbol = '', y = 0) {
  screen = next;
  code = symbol;
  searchId++;
  swipeStart = null;
  render();
  window.scrollTo(0, y);
  if (screen === 'bell') updateMessages(y);
}

function go(next, symbol) {
  if (!state || next === screen) return;
  stack.push([screen, code, scrollY]);
  show(next, symbol);
}

function back() {
  const dialog = activeDialog();
  if (dialog instanceof HTMLDialogElement) return dialog.close();
  if (stack.length) show(...stack.pop());
}

// 系统边缘手势接管时会取消触摸，页面只处理完整的单指左滑。
document.addEventListener('touchstart', event => {
  swipeStart = null;
  if (!stack.length || event.touches.length !== 1) return;
  if (!(event.target instanceof Element) || event.target.closest('.plot, .reading, input, .picker, textarea')) return;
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
  if (screen === 'home') {
    updateHome(state, view);
    updates.sync();
    return controller?.update(state);
  }
  if (screen === 'manage') return updateManage(state);
  if (screen === 'detail') controller.update(state);
  if (screen === 'settings') updateSettings(state);
  if (screen === 'alarms') updateAlarms(state);
  if (screen === 'bell' && state.book.unread) updateMessages();
}

function saveSort(key, value) {
  view[key] = value;
  localStorage.setItem(key, value);
}

async function change(action, data) {
  const ok = await port.change(action, data);
  if (action === 'monitor' && screen === 'settings') syncSettings(state);
  if (action === 'monitor' && screen === 'alarms') updateAlarms(state);
  if (ok === undefined) toast('保存超时，请先核对结果，避免重复操作');
  else if (!ok) toast('未能确认保存结果，请先核对设置');
  return !!ok;
}

async function toggleVoice() {
  const enabled = !state.book.voice;
  if (!await change('voice', {enabled})) return;
  const hint = enabled && screen === 'home' && monitorHint(state, screen);
  if (hint) return toast('语音已开启，' + hint);
  toast(enabled ? '已开启监控语音播报' : '已关闭语音播报');
}

async function join(symbol) {
  if (stocks().some(item => item.code === symbol)) return;
  const name = controller?.name() || matches?.find(item => item.code === symbol)?.name;
  if (!name || !await change('stocks', [...stocks(), {code: symbol, name}])) return;
  toast('已加入自选');
  if (screen === 'add') el('results').innerHTML = results(matches, stocks());
}

function confirmRemoval(symbol) {
  showConfirmation(removalDialog(state, symbol), () => {
    change('stocks', stocks().filter(item => item.code !== symbol));
  });
}

/**
 * @param {HTMLDialogElement} dialog
 * @param {() => void} accept
 */
function showConfirmation(dialog, accept) {
  page.append(dialog);
  dialog.onclose = () => {
    dialog.remove();
    syncNavigation();
    if (dialog.returnValue === 'confirm') accept();
  };
  openDialog(dialog);
  syncNavigation();
}

function move(symbol, delta) {
  const rows = [...stocks()];
  const i = rows.findIndex(item => item.code === symbol);
  if (i < 0 || !rows[i + delta]) return;
  rows.splice(i + delta, 0, rows.splice(i, 1)[0]);
  saveSort('mine', '');
  change('stocks', rows);
}

function sort(key) {
  const current = view[view.tab];
  saveSort(view.tab, current === key ? key + 'Asc' : current === key + 'Asc' ? '' : key);
  updateHome(state, view);
  el('rows').scrollTop = 0;
}

const actions = {
  back, sort, join, close: confirmRemoval, voice: toggleVoice,
  update: updates.open,
  pick: id => id === 'alarmStock' ? pickStock(() => state) : pickInterval(state, id, change),
  addAlarm: () => openAlarmForm(state),
  cancel: id => deleteAlarm(state, id, change, showConfirmation),
  up: symbol => move(symbol, -1),
  down: symbol => move(symbol, 1),
  tab: key => {
    if (key === view.tab) return;
    view.tab = key;
    render();
  },
  group: key => {
    if (key === view.global) return;
    view.global = key;
    controller.close();
    controller = openGlobal(state, key);
    el('rows').scrollTop = 0;
  },
  refresh: () => { toast('正在更新行情'); port.refresh(); controller?.refresh?.(); },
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
  if (row?.scrollLeft) {
    row.scrollLeft = 0;
    if (button.matches('.columns')) return;
  }
  const {act, code: symbol} = button.dataset;
  if (actions[act]) actions[act](symbol);
  else go(act, symbol);
});

page.addEventListener('change', event => {
  const input = event.target;
  if (!(input instanceof HTMLInputElement)) return;
  if (['screenOff', 'notifications', 'voice', 'floating'].includes(input.id)) {
    const enabled = input.checked;
    input.checked = !enabled;
    if (input.id === 'voice') return toggleVoice();
    if (input.id === 'notifications') return port.notifications(enabled);
    if (input.id === 'floating') return port.floating(enabled);
    return port.screenOff(enabled);
  }
  const {group, option} = input.dataset;
  if (group) change('monitor', {group, option, value: input.checked});
});

async function lookup() {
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

page.addEventListener('submit', event => {
  if (!(event.target instanceof HTMLFormElement) || event.target.method === 'dialog') return;
  event.preventDefault();
  const id = event.target.id;
  if (id === 'search') lookup();
  if (id === 'alarmForm') addAlarm(state, change);
});

window.portState = json => {
  const next = parseResult(json);
  if (!next) return toast('行情状态解析失败，请刷新重试');
  state = next;
  sync();
};
window.portVisibility = visible => {
  controller?.show(visible);
  updates.visibility(visible);
};
window.portMessages = () => go('bell');
window.portBack = back;
window.portBattery = () => {
  if (screen === 'settings' && !activeDialog()) showConfirmation(batteryDialog(), () => port.screenOff(true, true));
};
window.portError = toast;
port.ready();
