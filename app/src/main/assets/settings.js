import {action, checked, codeText, decimals, el, esc, header, label, price, toast} from './ui.js';

const groups = {indices: '大盘', sectors: '板块', mine: '自选'};
const options = {large: '大单监控', lock: '封单监控', alarm: '价格闹钟'};
const select = id => /** @type {HTMLSelectElement} */ (el(id));

function option(key, item, title, prefs, hint = '') {
  return `<label class="line">
    <span>${title}${hint ? `<small>${hint}</small>` : ''}</span>
    <input type="checkbox" data-group="${key}" data-option="${item}" ${checked(prefs[item])}>
  </label>`;
}

function monitorPanel(s, key) {
  const prefs = s.book.monitor[key];
  const hint = `近 1 分钟涨跌达到 ${s.thresholds[key]}%`;
  const extra = key === 'mine' ? Object.entries(options).map(([item, title]) =>
    option(key, item, title, prefs)).join('') : '';
  return `<section class="panel monitor">
    <label class="line"><h2>${groups[key]}</h2>
      <input type="checkbox" role="switch" data-group="${key}" data-option="enabled" ${checked(prefs.enabled)}>
    </label>
    <fieldset id="${key}Options" aria-label="${groups[key]}监控" ${prefs.enabled ? '' : 'disabled'}>
      ${option(key, 'rapid', '快速涨跌', prefs, hint)}${extra}
    </fieldset>
  </section>`;
}

function alarmForm(s) {
  const stocks = s.book.stocks;
  if (!stocks.length) return '<p>添加自选标的后即可设置价格闹钟。</p>';
  const choices = stocks.map(item =>
    `<option value="${item.code}">${label(item, s.quotes[item.code])} · ${codeText(item.code)}</option>`);
  return `<form id="alarmForm"><fieldset id="alarmFields">
    <div class="line"><select aria-label="自选标的" id="alarmStock">${choices.join('')}</select>
      <small id="current"></small></div>
    <div class="line"><select id="direction" aria-label="方向">
      <option value="above">涨至</option><option value="below">跌至</option></select>
      <input id="target" inputmode="decimal" aria-label="目标价" placeholder="目标价" required>
      <button class="primary">添加</button></div>
  </fieldset></form>`;
}

function alarmList(s) {
  const stocks = new Map(s.book.stocks.map(item => [item.code, item]));
  return s.book.alarms.map(a => {
    const name = label(stocks.get(a.code), s.quotes[a.code]);
    const target = (a.above ? '涨至 ' : '跌至 ') + price(a.code, a.target);
    return `<div class="line result"><span>${name}<small>${codeText(a.code)}</small></span>
      <b class="${a.above ? 'rise' : 'fall'}">${target}</b>
      ${action('cancel', '删除' + name + target + '的闹钟', esc(a.id))}</div>`;
  }).join('');
}

export function settings(s) {
  return header('设置') + `<p class="tip">开启的分组在交易时段后台刷新，勾选的项目触发时发送提醒。板块监控以 A 股 ETF 为准。</p>
    ${Object.keys(groups).map(key => monitorPanel(s, key)).join('')}
    <section class="panel alarms"><div class="line"><h2>价格闹钟</h2><small id="alarmStatus"></small></div>
      ${alarmForm(s)}<div id="alarms"></div>
      <small>到价提醒一次后自动移除。暂停监控会保留已有闹钟。</small>
    </section>`;
}

export function updatePrice(s) {
  if (!el('alarmStock')) return;
  const code = select('alarmStock').value;
  el('current').textContent = '现价 ' + price(code, s.quotes[code]?.price);
}

// 行情和后台触发的闹钟只更新读数、列表，不覆盖正在编辑的目标价。
export function syncSettings(s) {
  const prefs = s.book.monitor;
  for (const key of Object.keys(groups)) {
    el(key + 'Options').toggleAttribute('disabled', !prefs[key].enabled);
  }
  for (const input of document.querySelectorAll('input')) {
    const {group, option} = input.dataset;
    if (group) input.checked = prefs[group][option];
  }
  const active = prefs.mine.enabled && prefs.mine.alarm;
  el('alarmFields')?.toggleAttribute('disabled', !active);
  el('alarmStatus').textContent = active ? `${s.book.alarms.length} 个待触发` : '请开启自选及价格闹钟';
  el('alarms').innerHTML = alarmList(s);
  updatePrice(s);
}

export async function addAlarm(s, change) {
  const code = select('alarmStock').value;
  const input = /** @type {HTMLInputElement} */ (el('target'));
  const raw = input.value.trim(), target = Number(raw);
  const above = select('direction').value === 'above';
  const current = s.quotes[code]?.price;
  if (!/^\d+(\.\d+)?$/.test(raw) || !Number.isFinite(target) || target <= 0 ||
      (raw.split('.')[1] || '').length > decimals(code)) {
    return toast(`请输入正数，最多 ${decimals(code)} 位小数`);
  }
  if (current && (above ? target <= current : target >= current)) {
    return toast(above ? '目标价须高于现价' : '目标价须低于现价');
  }
  const same = a => a.code === code && a.above === above && a.target === target;
  if (s.book.alarms.some(same)) return toast('已设置相同闹钟');
  if (await change('alarm', {above, target, code})) {
    input.value = '';
    toast('已添加价格闹钟');
  }
}
