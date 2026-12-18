import {parseResult, port} from './port.js';
import {el, field, openDialog, toast} from './ui.js';
import {home, updateHome} from './home.js';
import {openGlobal} from './global.js';
import {detail, openDetail} from './detail.js';
import {setupUpdates} from './update.js';
import {batteryDialog, monitorHint, pickInterval, settings, syncSettings, updateSettings} from './settings.js';
import {addAlarm, alarms, deleteAlarm, openAlarmForm, pickStock, updateAlarms} from './alarms.js';
import {activeDialog, navigation} from './navigation.js';
import {resetSearch, stockActions} from './stocks.js';
import {manage, messages, search, updateManage, updateMessages} from './screens.js';

const page = /** @type {HTMLElement} */ (el('page'));
const view = {
  tab: 'mine',
  global: 'indices',
  mine: localStorage.getItem('mine') || '',
  sectors: localStorage.getItem('sectors') ?? 'cn',
};
const offsets = {mine: 0, sectors: 0, global: 0};
let state, screen = 'home', code = '', controller;
let touchedRow;

const {go, back, syncNavigation} = navigation(() => ({screen, code, tab: view.tab, ready: !!state}), show);
const stocks = stockActions(() => ({state, controller}), change, showConfirmation, saveSort);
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
  if (screen === 'add') field('keyword').focus();
}

function show(next, symbol = '', y = 0) {
  screen = next;
  code = symbol;
  resetSearch();
  render();
  window.scrollTo(0, y);
  if (screen === 'bell') updateMessages(y);
}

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

function sort(key) {
  const current = view[view.tab];
  saveSort(view.tab, current === key ? key + 'Asc' : current === key + 'Asc' ? '' : key);
  updateHome(state, view);
  el('rows').scrollTop = 0;
}

const actions = {
  back, sort, join: stocks.join, close: stocks.close, voice: toggleVoice,
  update: updates.open,
  pick: id => id === 'alarmStock' ? pickStock(() => state) : pickInterval(state, id, change),
  addAlarm: () => openAlarmForm(state),
  cancel: id => deleteAlarm(state, id, change, showConfirmation),
  up: stocks.up, down: stocks.down,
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
  if (['autoMonitor', 'notifications', 'voice', 'floating'].includes(input.id)) {
    const enabled = input.checked;
    input.checked = !enabled;
    if (input.id === 'voice') return toggleVoice();
    if (input.id === 'notifications') return port.notifications(enabled);
    if (input.id === 'floating') return port.floating(enabled);
    return port.autoMonitor(enabled);
  }
  const {group, option} = input.dataset;
  if (group) change('monitor', {group, option, value: input.checked});
});

page.addEventListener('submit', event => {
  if (!(event.target instanceof HTMLFormElement) || event.target.method === 'dialog') return;
  event.preventDefault();
  const id = event.target.id;
  if (id === 'search') stocks.lookup();
  if (id === 'alarmForm') addAlarm(state, change);
});

let config;
window.portConfig = json => { config = parseResult(json); };
window.portState = json => {
  const next = parseResult(json);
  if (!next) return toast('行情状态解析失败，请刷新重试');
  state = {...config, ...next};
  sync();
};
window.portVisibility = visible => {
  controller?.show(visible);
  updates.visibility(visible);
};
window.portBattery = () => {
  if (screen === 'settings' && !activeDialog()) showConfirmation(batteryDialog(), () => port.autoMonitor(true, true));
};
window.portError = toast;
port.ready();
