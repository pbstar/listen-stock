import {openPicker, picker, sheetTitle} from './picker.js';
import {
  action, codeText, confirmDialog, decimals, el, esc, field, header, icon, label, openDialog, pct, pctTone, price, toast, updateHtml
} from './ui.js';

const active = s => s.book.monitor.mine.enabled && s.book.monitor.mine.alarm;
const unit = (s, code) => s.catalog.indices.some(item => item.code === code) ? '点' : '元';
const addDialog = () => /** @type {HTMLDialogElement} */ (el('addAlarmDialog'));

export function alarmSummary(s) {
  const alarms = s.book.alarms;
  if (!alarms.length) return active(s) ? '暂无闹钟' : '未启用';
  const count = new Set(alarms.map(a => a.code)).size;
  const summary = `${count} 个标的 · ${alarms.length} 个`;
  return active(s) ? summary + '待触发' : '已暂停 · ' + summary + '闹钟';
}

export function alarms() {
  return header('价格闹钟') + `
    <section class="panel monitor">
      <label class="line"><h2>启用价格闹钟<small>到价提醒一次，随后自动移除</small></h2>
        <input type="checkbox" role="switch" id="alarmSwitch" data-group="mine" data-option="alarm">
      </label>
    </section>
    <p class="section-title" id="alarmCount"></p>
    <div id="alarmList"></div>
    <footer class="alarm-footer">
      <button class="wide primary" data-act="addAlarm" aria-haspopup="dialog">${icon('add')} 添加闹钟</button>
    </footer>`;
}

function targetText(s, alarm) {
  return (alarm.above ? '涨至 ' : '跌至 ') + price(alarm.code, alarm.target) + ' ' + unit(s, alarm.code);
}

function alarmRow(s, alarm, current) {
  const distance = current > 0 ? (alarm.target / current - 1) * 100 : null;
  const change = pct(distance);
  const target = targetText(s, alarm);
  return `<div class="line alarm-row">
    <span class="${alarm.above ? 'rise' : 'fall'}">${target}</span>
    <span class="${pctTone(distance)}" aria-label="距目标价 ${change}">${change}</span>
    ${action('cancel', '删除' + target + '的闹钟', esc(alarm.id), 'aria-haspopup="dialog"')}</div>`;
}

function stockPanel(s, stock, rows) {
  const q = s.quotes[stock.code]?.stale ? null : s.quotes[stock.code];
  return `<section class="panel alarm-stock">
    <div class="line"><h2>${label(stock, q)}<small>${codeText(stock.code)}</small></h2>
      <strong>${price(stock.code, q?.price)}<small>现价</small></strong></div>
    ${rows.map(a => alarmRow(s, a, q?.price)).join('')}
  </section>`;
}

function alarmList(s) {
  const grouped = new Map();
  for (const alarm of s.book.alarms) {
    if (!grouped.has(alarm.code)) grouped.set(alarm.code, []);
    grouped.get(alarm.code).push(alarm);
  }
  if (!grouped.size) {
    const hint = s.book.stocks.length ? '点「添加闹钟」设置目标价' : '请先在首页添加自选标的';
    return `<div class="empty">${icon('bell')}<h2>暂无价格闹钟</h2><p>${hint}</p></div>`;
  }
  return s.book.stocks.filter(item => grouped.has(item.code))
    .map(item => stockPanel(s, item, grouped.get(item.code))).join('');
}

export function updateAlarms(s) {
  /** @type {HTMLInputElement} */ (el('alarmSwitch')).checked = s.book.monitor.mine.alarm;
  el('alarmCount').textContent = s.book.alarms.length ? alarmSummary(s) : '';
  updateHtml(el('alarmList'), alarmList(s));
  if (addDialog()?.open) updateForm(s);
}

function stockChoice(s, item) {
  return {value: item.code, title: `${label(item, s.quotes[item.code])}<small>${codeText(item.code)}</small>`};
}

function alarmForm(s, stock) {
  return `<form id="alarmForm" class="sheet" novalidate>
    ${sheetTitle('添加闹钟')}
    <div class="alarm-fields">
      ${picker('alarmStock', '选择自选标的', stockChoice(s, stock), '<small id="current"></small>')}
      <div class="directions" role="radiogroup" aria-label="涨跌方向">
        <input type="radio" name="direction" id="above" checked>
        <label for="above">涨至</label>
        <input type="radio" name="direction" id="below">
        <label for="below">跌至</label>
      </div>
      <div class="target">
        <input id="target" inputmode="decimal" aria-label="目标价" placeholder="输入目标价"
          aria-describedby="targetUnit alarmError" required>
        <span id="targetUnit"></span>
      </div>
      <small id="alarmPause"></small>
      <p class="danger" id="alarmError" role="alert"></p>
      <button class="wide primary" type="submit">确认添加</button>
    </div>
  </form>`;
}

export function openAlarmForm(s) {
  const stock = s.book.stocks[0];
  if (!stock) return toast('请先在首页添加自选标的');
  const dialog = document.createElement('dialog');
  dialog.id = 'addAlarmDialog';
  dialog.className = 'sheet-dialog';
  dialog.setAttribute('aria-label', '添加闹钟');
  dialog.innerHTML = alarmForm(s, stock);
  dialog.onclose = () => dialog.remove();
  dialog.oninput = () => { el('alarmError').textContent = ''; };
  el('page').append(dialog);
  updateForm(s);
  openDialog(dialog);
}

function updateForm(s) {
  const code = field('alarmStock').value;
  const current = s.quotes[code]?.stale ? '待更新' : price(code, s.quotes[code]?.price);
  el('targetUnit').textContent = unit(s, code);
  el('current').textContent = '现价 ' + current;
  el('alarmPause').textContent = active(s) ? '' : '闹钟已暂停，启用后才会提醒';
}

export function pickStock(getState) {
  const s = getState();
  const trigger = field('alarmStock');
  openPicker('alarmStock', s.book.stocks.map(item => stockChoice(s, item)), item => {
    trigger.value = item.value;
    trigger.firstElementChild.innerHTML = item.title;
    field('target').value = '';
    el('alarmError').textContent = '';
    updateForm(getState());
  });
}

function validate(s, draft, raw) {
  const {code, above, target} = draft;
  if (!raw) return '请输入目标价';
  if (!/^\d+(\.\d+)?$/.test(raw) || !Number.isFinite(target) || target <= 0 ||
      (raw.split('.')[1] || '').length > decimals(code)) return `请输入正数，最多 ${decimals(code)} 位小数`;
  const current = s.quotes[code]?.stale ? null : s.quotes[code]?.price;
  if (current > 0 && (above ? target <= current : target >= current)) {
    return above ? '目标价须高于现价' : '目标价须低于现价';
  }
  const same = a => a.code === code && a.above === above && a.target === target;
  return s.book.alarms.some(same) ? '已设置相同闹钟' : '';
}

export async function addAlarm(s, change) {
  const dialog = addDialog();
  if (!dialog.open || dialog.hasAttribute('aria-busy')) return;
  const raw = field('target').value.trim();
  const above = /** @type {HTMLInputElement} */ (el('above')).checked;
  const draft = {code: field('alarmStock').value, above, target: Number(raw)};
  const error = validate(s, draft, raw);
  if (error) {
    el('alarmError').textContent = error;
    return;
  }
  dialog.setAttribute('aria-busy', 'true');
  const ok = await change('alarm', draft, message => {
    if (dialog.open && dialog.isConnected) el('alarmError').textContent = message;
    else toast(message);
  });
  dialog.removeAttribute('aria-busy');
  if (!ok || !dialog.open || !dialog.isConnected) return;
  dialog.close();
  toast('已添加价格闹钟');
}

export function deleteAlarm(s, id, change, confirm) {
  const alarm = s.book.alarms.find(a => a.id === id);
  if (!alarm) return;
  const stock = s.book.stocks.find(item => item.code === alarm.code);
  const note = label(stock, s.quotes[alarm.code]) + ' · ' + targetText(s, alarm);
  confirm(confirmDialog('删除价格闹钟？', note, '删除', 'danger'), () => change('cancel', id));
}
