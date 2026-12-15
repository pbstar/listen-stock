import {action, codeText, confirmDialog, decimals, el, esc, field, header, icon, label, openDialog, price, toast, updateHtml} from './ui.js';

const groups = {indices: '大盘', sectors: '板块', mine: '自选'};
const scope = {indices: '五大指数', sectors: '仅 A 股板块 ETF', mine: '自选标的与价格闹钟'};
const directions = [{value: 'above', title: '涨至'}, {value: 'below', title: '跌至'}];
const pickerDialog = () => /** @type {HTMLDialogElement} */ (el('settingsPicker'));

function option(key, item, title, hint = '') {
  return `<label class="line">
    <span>${title}${hint ? `<small>${hint}</small>` : ''}</span>
    <input type="checkbox" data-group="${key}" data-option="${item}">
  </label>`;
}

function timedOption(key) {
  const hint = key === 'sectors' ? '涨跌幅前 3 名和后 3 名' : '逐只播报涨跌幅';
  const trigger = picker(key, groups[key] + '播报间隔', {value: '', title: '播报间隔'}, '<b></b>');
  return option(key, 'timed', '定时播报', hint) +
    `<div class="interval" id="${key}Interval" hidden>${trigger}</div>`;
}

function monitorPanel(s, key) {
  const {halfMinute, minute} = s.thresholds[key];
  const hint = `30 秒涨跌 ${halfMinute}% 或 1 分钟涨跌 ${minute}%`;
  const extra = key === 'mine' ? option(key, 'large', '大单监控') + option(key, 'lock', '封单监控') +
    option(key, 'alarm', '价格闹钟', '<span id="alarmStatus"></span>') : '';
  return `<section class="panel monitor group">
    <label class="line"><h2>${groups[key]}<small>${scope[key]}</small></h2>
      <input type="checkbox" role="switch" data-group="${key}" data-option="enabled">
    </label>
    <fieldset id="${key}Options" aria-label="${groups[key]}监控">
      ${option(key, 'rapid', '快速涨跌', hint)}${timedOption(key)}${extra}
    </fieldset>
    ${key === 'mine' ? `<div class="alarms">${alarmForm(s)}<div id="alarms"></div></div>` : ''}
  </section>`;
}

function stockChoice(s, item) {
  return {value: item.code, title: `${label(item, s.quotes[item.code])}<small>${codeText(item.code)}</small>`};
}

function picker(id, title, choice, extra = '') {
  return `<button type="button" id="${id}" class="picker line" data-act="pick" data-code="${id}"
    title="${title}" value="${choice.value}" aria-haspopup="dialog" aria-controls="settingsPicker">
    <span>${choice.title}</span>${extra}${icon('down')}</button>`;
}

function alarmForm(s) {
  const first = s.book.stocks[0];
  if (!first) return '<fieldset id="alarmFields"><p>将标的加入自选后即可设置价格闹钟。</p></fieldset>';
  return `<form id="alarmForm" novalidate><fieldset id="alarmFields">
    ${picker('alarmStock', '选择自选标的', stockChoice(s, first), '<small id="current"></small>')}
    <div class="line">${picker('direction', '选择涨跌方向', directions[0])}
      <div class="target"><input id="target" inputmode="decimal" aria-label="目标价" placeholder="目标价"
        aria-describedby="targetUnit" required><span id="targetUnit"></span></div>
      <button class="primary">添加</button></div>
  </fieldset></form>`;
}

function choiceRow(item, current) {
  const selected = item.value === current;
  return `<button type="button" class="line" data-act="choose" data-code="${item.value}"
    aria-pressed="${selected}" ${selected ? 'autofocus' : ''}>
    <span>${item.title}</span>${selected ? icon('check') : ''}</button>`;
}

function choices(s, id) {
  if (id === 'alarmStock') return s.book.stocks.map(item => stockChoice(s, item));
  if (id === 'direction') return directions;
  return s.intervals.map(minutes => ({value: String(minutes), title: `${minutes} 分钟`}));
}

export function openPicker(s, id) {
  const dialog = pickerDialog(), trigger = field(id);
  const items = choices(s, id);
  dialog.dataset.field = id;
  dialog.innerHTML = `<div class="sheet">
    <div class="line"><h2 id="pickerTitle">${trigger.title}</h2>
      <button type="button" data-act="back" aria-label="关闭">${icon('close')}</button></div>
    <div class="choices">${items.map(item => choiceRow(item, trigger.value)).join('')}</div>
  </div>`;
  openDialog(dialog);
  dialog.querySelector('[aria-pressed="true"]')?.scrollIntoView({block: 'nearest'});
}

export function chooseSetting(s, value, change) {
  const dialog = pickerDialog(), id = dialog.dataset.field;
  const trigger = field(id);
  dialog.close();
  if (trigger.value === value) return;
  if (groups[id]) return change('monitor', {group: id, option: 'interval', value: Number(value)});
  const item = choices(s, id).find(choice => choice.value === value);
  if (!item) return;
  trigger.value = value;
  trigger.firstElementChild.innerHTML = item.title;
  if (id === 'alarmStock') field('target').value = '';
  updatePrice(s);
}

function priceUnit(s, code) {
  return s.catalog.indices.some(item => item.code === code) ? '点' : '元';
}

function alarmList(s, active) {
  if (!s.book.alarms.length) return '';
  const stocks = new Map(s.book.stocks.map(item => [item.code, item]));
  const title = active ? '价格闹钟' : '价格闹钟 · 已暂停';
  return `<h3>${title}</h3>` + s.book.alarms.map(a => {
    const name = label(stocks.get(a.code), s.quotes[a.code]);
    const target = (a.above ? '涨至 ' : '跌至 ') + price(a.code, a.target) + priceUnit(s, a.code);
    return `<div class="line result"><span>${name}<small>${codeText(a.code)}</small></span>
      <b class="${a.above ? 'rise' : 'fall'}">${target}</b>
      ${action('cancel', '删除' + name + target + '的闹钟', esc(a.id))}</div>`;
  }).join('');
}

export function batteryDialog() {
  return confirmDialog('开启锁屏持续监听？',
    `<strong>在「所有应用」中找到「摸鱼听盘」</strong>
    选择「不优化」或「允许后台耗电」并确认。返回听盘后，系统检查通过就会自动开启。`, '去设置');
}

function switchRow(id, title, hint) {
  return `<label class="line"><h2>${title}<small>${hint}</small></h2>
    <input type="checkbox" role="switch" id="${id}">
  </label>`;
}

export function settings(s) {
  return header('设置') + `
    <h2 class="section-title">提醒与后台运行</h2>
    <section class="panel monitor">
      ${switchRow('voice', '语音播报', '与首页扬声器同步，通话时暂停')}
      ${switchRow('floating', '浮窗播报', '仅在后台显示，关闭语音播报也能看提醒')}
      ${switchRow('notifications', '系统通知', '在通知栏显示行情提醒，关闭后仍保留消息')}
      ${switchRow('screenOff', '锁屏持续监听', '需选择「允许后台耗电」，开启后会增加耗电')}
    </section>
    <h2 class="section-title">分组监控</h2>
    <p class="tip">开启后在交易时段监控所选项目。</p>
    ${Object.keys(groups).map(key => monitorPanel(s, key)).join('')}
    <p class="tip">定时播报从开启或开盘时起计时，午休后重新计时。</p>
    <dialog id="settingsPicker" aria-labelledby="pickerTitle"></dialog>`;
}

function updatePrice(s) {
  if (!el('alarmStock')) return;
  const code = field('alarmStock').value;
  const unit = priceUnit(s, code);
  const current = price(code, s.quotes[code]?.price);
  el('targetUnit').textContent = unit;
  el('current').textContent = '现价 ' + (current === '—' ? current : current + unit);
}

export function syncSettings(s) {
  const prefs = s.book.monitor;
  for (const [key, rule] of Object.entries(prefs)) {
    el(key + 'Options').toggleAttribute('disabled', !rule.enabled);
    el(key + 'Interval').hidden = !rule.timed;
    const trigger = field(key);
    trigger.value = String(rule.interval);
    trigger.querySelector('b').textContent = rule.interval + ' 分钟';
  }
  for (const input of document.querySelectorAll('input')) {
    const {group, option} = input.dataset;
    if (group) input.checked = prefs[group][option];
  }
  el('alarmFields').toggleAttribute('disabled', !prefs.mine.enabled || !prefs.mine.alarm);
}

export function updateSettings(s) {
  for (const id of ['screenOff', 'notifications', 'voice', 'floating']) {
    /** @type {HTMLInputElement} */ (el(id)).checked = id === 'voice' ? s.book.voice : s[id];
  }
  const {enabled, alarm} = s.book.monitor.mine;
  const count = s.book.alarms.length;
  el('alarmStatus').textContent = enabled && alarm ? `${count} 个待触发 · 到价提醒一次` :
    count ? `已暂停 · 保留 ${count} 个闹钟` : '开启后可添加到价提醒';
  updateHtml(el('alarms'), alarmList(s, enabled && alarm));
  updatePrice(s);
}

export async function addAlarm(s, change) {
  const code = field('alarmStock').value;
  const input = field('target');
  const raw = input.value.trim(), target = Number(raw);
  if (!raw) return toast('请输入目标价');
  const above = field('direction').value === 'above';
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
