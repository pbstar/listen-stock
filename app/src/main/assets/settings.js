import {alarmSummary} from './alarms.js';
import {openPicker, picker} from './picker.js';
import {confirmDialog, el, field, header, icon} from './ui.js';

function switchPanel(key, title, hint = '', options = '') {
  const binding = options ? `data-group="${key}" data-option="enabled"` : `id="${key}"`;
  const subtitle = hint ? `<small>${hint}</small>` : `<small id="${key}Hint" role="status"></small>`;
  return `<section class="panel monitor group">
    <label class="line"><h2>${title}${subtitle}</h2>
      <input type="checkbox" role="switch" ${binding}>
    </label>
    ${options ? `<fieldset id="${key}Options" aria-label="${title}监控">${options}</fieldset>` : ''}
  </section>`;
}

function option(key, item, title, hint) {
  return `<label class="line">
    <span>${title}<small>${hint}</small></span>
    <input type="checkbox" data-group="${key}" data-option="${item}">
  </label>`;
}

function timedOption(groups, key) {
  const hint = key === 'sectors' ? '按涨跌幅播报前 3 名和后 3 名' : '逐一播报涨跌幅';
  const trigger = picker(key, groups[key] + '播报间隔', {value: '', title: '播报间隔'}, '<b></b>');
  return option(key, 'timed', '定时播报', hint) +
    `<div class="interval" id="${key}Interval" hidden>${trigger}</div>`;
}

function monitorPanel(s, key) {
  const {groups} = s;
  const scope = {indices: '首页五大指数', sectors: 'A 股板块 ETF', mine: ''};
  const {halfMinute, minute} = s.thresholds[key];
  const hint = `30 秒涨跌幅达 ${halfMinute}% 或 1 分钟达 ${minute}%`;
  const extra = key === 'mine' ?
    option(key, 'large', '大单监控', '成交额突增且价格明显变动') +
    option(key, 'lock', '封单监控', '涨跌停、开板或封单金额异动') +
    `<button class="line settings-link" data-act="alarms">
      <span>价格闹钟<small id="alarmHint" role="status"></small></span>${icon('down')}</button>` : '';
  return switchPanel(key, groups[key], scope[key],
    option(key, 'rapid', '快速涨跌', hint) + timedOption(groups, key) + extra);
}

export function pickInterval(s, key, change) {
  const choices = s.intervals.map(minutes => ({value: String(minutes), title: `${minutes} 分钟`}));
  openPicker(key, choices, item => change('monitor', {group: key, option: 'interval', value: Number(item.value)}));
}

export function batteryDialog() {
  return confirmDialog('开启后台持续监听？',
    `<strong>在「所有应用」中找到「摸鱼听盘」</strong>
    选择「不优化耗电」或「允许后台耗电」。锁屏监听会增加耗电。若系统要求允许「闹钟和提醒」，仅用于开盘唤醒，不会响铃。`, '去设置');
}

export function settings(s) {
  return header('设置') + `
    <h2 class="section-title">提醒方式</h2>
    ${switchPanel('voice', '语音播报', '朗读行情提醒，耳机断开后自动关闭')}
    ${switchPanel('notifications', '系统通知', '在通知栏显示行情提醒')}
    ${switchPanel('floating', '浮窗播报')}
    <h2 class="section-title">后台运行</h2>
    ${switchPanel('autoMonitor', '后台持续监听')}
    <h2 class="section-title">分组监控</h2>
    <p class="monitor-hours">仅在 A 股交易时段监听</p>
    ${Object.keys(s.groups).map(key => monitorPanel(s, key)).join('')}
    <h2 class="section-title">关于</h2>
    <section class="panel">
      <button class="line settings-link" id="checkUpdate" data-act="update" aria-haspopup="dialog">
        <span>检查更新<small id="installedVersion"></small></span>
        <span id="updateStatus" class="active"></span>${icon('down')}
      </button>
    </section>`;
}

export function syncGroups(s) {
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
}

function missingMineSetting(s) {
  const mine = s.book.monitor.mine;
  if (!mine.enabled) return '';
  if (!s.book.stocks.length) return 'stocks';
  if (!s.monitoring && mine.alarm && !s.book.alarms.length) return 'alarm';
  return '';
}

export function homeMonitorHint(s) {
  if (s.monitoring) return '';
  const missing = missingMineSetting(s);
  if (missing === 'stocks') return '请先将标的加入自选';
  if (missing === 'alarm') return '请在「设置 → 自选 → 价格闹钟」中添加闹钟';
  return '请在「设置 → 分组监控」中选择监控项目';
}

function setHint(key, description, prompt = '') {
  const node = el(key + 'Hint');
  const text = prompt || description;
  if (node.textContent !== text) node.textContent = text;
  node.classList.toggle('settings-warning', !!prompt);
}

export function updateSettings(s) {
  const {voice, stocks} = s.book;
  const {notifications, floating, autoMonitor, pausedToday} = s;
  for (const [id, enabled] of Object.entries({voice, notifications, floating, autoMonitor})) {
    const input = /** @type {HTMLInputElement} */ (el(id));
    if (input.checked !== enabled) input.checked = enabled;
  }
  const paused = autoMonitor && pausedToday;
  const background = autoMonitor ? '开盘自动启动，锁屏继续监听，休市停止' : '仅在应用前台监听';
  setHint('autoMonitor', background, paused ? '今日已停止，下个交易日自动恢复' : '');
  const floatingHint = !autoMonitor ? '需开启「后台持续监听」' : paused ? '今日已暂停，下个交易日恢复' : '';
  setHint('floating', '在其他应用上方显示行情提醒', floating ? floatingHint : '');

  const missing = missingMineSetting(s);
  setHint('mine', `共 ${stocks.length} 个自选标的`, missing === 'stocks' ? '请先将标的加入自选' : '');
  setHint('alarm', alarmSummary(s), missing === 'alarm' ? '请添加价格闹钟' : '');
}
