import {alarmSummary} from './alarms.js';
import {openPicker, picker} from './picker.js';
import {confirmDialog, el, field, header, icon, updateHtml} from './ui.js';

function option(key, item, title, hint = '') {
  return `<label class="line">
    <span>${title}${hint ? `<small>${hint}</small>` : ''}</span>
    <input type="checkbox" data-group="${key}" data-option="${item}">
  </label>`;
}

function timedOption(groups, key) {
  const hint = key === 'sectors' ? '按涨跌幅播报前 3 名和后 3 名' : '逐一播报涨跌幅';
  const trigger = picker(key, groups[key] + '播报间隔', {value: '', title: '播报间隔'}, '<b></b>');
  return option(key, 'timed', '定时播报', hint) +
    `<div class="interval" id="${key}Interval" hidden>
      ${trigger}
      <small>从 09:30 和 13:00 开始计时。盘中开启或调整间隔后重新计时。</small>
    </div>`;
}

function monitorPanel(s, key) {
  const {groups} = s;
  const scope = {indices: '首页五大指数', sectors: '仅 A 股板块 ETF', mine: `共 ${s.book.stocks.length} 个自选标的`};
  const {halfMinute, minute} = s.thresholds[key];
  const hint = `30 秒涨跌幅达 ${halfMinute}% 或 1 分钟达 ${minute}%`;
  const extra = key === 'mine' ?
    option(key, 'large', '大单监控', '成交额突增且价格明显变动时提醒') +
    option(key, 'lock', '封单监控', '涨跌停、开板或封单金额明显变化时提醒') +
    `<button class="line alarm-link" data-act="alarms">
      <span>价格闹钟<small id="alarmStatus"></small></span>${icon('down')}</button>` : '';
  return `<section class="panel monitor group">
    <label class="line"><h2>${groups[key]}<small>${scope[key]}</small></h2>
      <input type="checkbox" role="switch" data-group="${key}" data-option="enabled">
    </label>
    <fieldset id="${key}Options" aria-label="${groups[key]}监控">
      ${option(key, 'rapid', '快速涨跌', hint)}${timedOption(groups, key)}${extra}
    </fieldset>
  </section>`;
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

function switchPanel(id, title, hint) {
  return `<section class="panel monitor group">
    <label class="line"><h2>${title}<small>${hint}</small></h2>
      <input type="checkbox" role="switch" id="${id}">
    </label>
  </section>`;
}

export function settings(s) {
  return header('设置') + `
    <h2 class="section-title">提醒方式</h2>
    ${switchPanel('voice', '语音播报', '使用语音朗读行情提醒，与首页图标同步')}
    ${switchPanel('floating', '浮窗播报', '在其他应用上方显示行情提醒悬浮球')}
    ${switchPanel('notifications', '系统通知', '在通知栏显示行情提醒，支持手表等设备')}
    <p class="tip" id="monitorTip" role="status"></p>
    <h2 class="section-title">后台运行</h2>
    ${switchPanel('autoMonitor', '后台持续监听', '<span id="backgroundHint"></span>')}
    <h2 class="section-title">分组监控</h2>
    <p class="tip">仅在 A 股交易时段监控勾选的项目。</p>
    ${Object.keys(s.groups).map(key => monitorPanel(s, key)).join('')}
    <h2 class="section-title">关于</h2>
    <section class="panel">
      <button class="line" id="checkUpdate" data-act="update" aria-haspopup="dialog">
        <span>检查更新<small id="installedVersion"></small></span>
        <span id="updateStatus" class="active"></span>${icon('down')}
      </button>
    </section>`;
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
}

export function monitorHint(s, screen = 'settings') {
  if (s.monitoring) return '';
  const mine = s.book.monitor.mine;
  if (mine.enabled && !s.book.stocks.length) return '请先将标的加入自选';
  const path = screen === 'home' ? '设置 → ' : '';
  if (mine.enabled && mine.alarm && !s.book.alarms.length) return `请在「${path}自选 → 价格闹钟」中添加闹钟`;
  return `请在「${path}分组监控」中选择监控项目`;
}

export function updateSettings(s) {
  for (const id of ['autoMonitor', 'notifications', 'voice', 'floating']) {
    /** @type {HTMLInputElement} */ (el(id)).checked = id === 'voice' ? s.book.voice : s[id];
  }
  const reminders = s.book.voice || s.floating || s.notifications || s.autoMonitor;
  const hint = s.floating && !s.autoMonitor ? '浮窗播报需开启「后台持续监听」' : '';
  updateHtml(el('monitorTip'), reminders ? monitorHint(s) || hint : '');
  el('backgroundHint').textContent = s.pausedToday ? '今日已停止，下个交易日自动恢复' :
    '开盘自动启动，锁屏继续监听，休市自动停止';
  el('alarmStatus').textContent = alarmSummary(s);
}
