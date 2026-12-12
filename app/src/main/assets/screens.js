import {action, checked, codeText, esc, header, icon, label, price} from './ui.js';

const alerts = {alarm: '价格闹钟', large: '大单监控', lock: '封单监控'};

function voiceRows(voice, options) {
  return Object.entries(options).map(([key, title]) =>
    `<label class="line">${title}<input type="checkbox" data-voice="${key}" ${checked(voice[key])}></label>`
  ).join('');
}

export function settings(s) {
  const v = s.book.voice;
  const contents = {indices: '五大指数', sectors: '板块涨幅前三', mine: '自选行情'};
  return header('设置') + `<section class="panel">
    <label class="line"><h2>语音播报</h2>
      <input type="checkbox" role="switch" data-voice="enabled" ${checked(v.enabled)}></label>
    <p id="voiceStatus">${v.enabled ? esc(s.speechStatus) : ''}</p></section>
    <h3>行情播报 · A 股交易时段每分钟</h3>
    <section class="panel">${voiceRows(v, contents)}</section>
    <h3>即时播报 · 监控触发时</h3>
    <section class="panel">${voiceRows(v, alerts)}</section>
    <p>在自选列表点编辑，为每个标的配置监控。关闭语音后，提醒仍会保存在消息里。</p>`;
}

export function messages(s, unread) {
  const rows = [...s.book.messages].reverse();
  return header('消息') + (rows.length ? `<section class="panel">
    ${rows.map((m, i) => `<button class="message" data-act="detail" data-code="${m.code}">
      <span class="line"><small class="${i < unread ? 'new' : ''}">${alerts[m.type]}</small>
        <small>${new Date(m.time).toLocaleString('zh-CN', {hour12: false})}</small></span>
      <strong>${esc(m.name)}</strong>　${esc(m.body)}</button>`).join('')}</section>` :
    `<section class="empty">${icon('bell')}暂无消息<p>价格闹钟、大单和封单提醒会出现在这里。</p></section>`);
}

export function search() {
  return header('添加自选') + `<section class="panel">
    <form id="search" class="line"><input id="keyword" type="search" maxlength="40" autocomplete="off"
      placeholder="名称或代码，如 600519" aria-label="名称或代码" required>
      <button class="primary">搜索</button></form>
    <div id="results"><p>支持沪、深、京股票和场内基金。</p></div></section>`;
}

export function results(rows, stocks) {
  if (!rows) return '<p>搜索失败，请检查网络后重试。</p>';
  if (!rows.length) return '<p>没有匹配的标的，试试完整名称或代码。</p>';
  return rows.map(({name, code}) => {
    const added = stocks.some(item => item.code === code);
    return `<div class="line result"><span>${esc(name)}<small>${codeText(code)}</small></span>
      <button class="soft" data-act="join" data-code="${code}" ${added ? 'disabled' : ''}>
        ${added ? '已添加' : '加自选'}</button></div>`;
  }).join('');
}

export function manage(s) {
  const rows = s.book.stocks;
  return header('管理自选', '<button class="active" data-act="back">完成</button>') +
    `<section class="panel">${rows.map((item, i) => `<div class="line result">
      <button class="name" data-act="edit" data-code="${item.code}">
        ${label(item, s.quotes[item.code])}<small>${codeText(item.code)}</small></button>
      ${action('up', '上移', item.code, i === 0 ? 'disabled' : '')}
      ${action('down', '下移', item.code, i === rows.length - 1 ? 'disabled' : '')}
      ${action('close', '移除', item.code)}</div>`).join('')}
      <button class="wide active" data-act="add">${icon('add')}添加自选</button></section>
      <p>点名称编辑简称和监控。上移或下移后，首页会恢复自定义顺序。</p>`;
}

export function confirmRemoval(s, code) {
  const item = s.book.stocks.find(stock => stock.code === code);
  return header('移除自选') + `<section class="panel">
    <h2>移除${label(item, s.quotes[code])}？</h2>
    <p>这个标的的简称、监控和价格闹钟也会删除。历史消息仍然保留。</p>
    <div class="line"><button data-act="back">取消</button>
      <button class="danger" data-act="remove" data-code="${code}">确认移除</button></div></section>`;
}

export function alarmList(s, code) {
  return s.book.alarms.filter(a => a.code === code).map(a =>
    `<div class="line result">${a.above ? '涨至' : '跌至'} ${price(code, a.target)}
      ${action('cancel', '删除闹钟', esc(a.id))}</div>`
  ).join('');
}

export function edit(s, code) {
  const item = s.book.stocks.find(stock => stock.code === code);
  const q = s.quotes[code];
  return header('编辑与监控') + `<section class="panel">
    <div class="line"><strong>${esc(q?.name || item.name)}</strong><small>${codeText(code)}</small></div>
    <form class="line" id="aliasForm"><input id="alias" maxlength="10" value="${esc(item.alias)}"
      aria-label="自定义简称" placeholder="简称，留空恢复原名"><button class="soft">保存</button></form>
    <label class="line">大单监控<input role="switch" type="checkbox" data-flag="large" ${checked(item.large)}></label>
    <label class="line">封单监控<input role="switch" type="checkbox" data-flag="lock" ${checked(item.lock)}></label>
    </section><h3>价格闹钟 · 触发一次后移除</h3>
    <section class="panel"><p id="current">现价 ${price(code, q?.price)}</p>
    <form class="line" id="alarmForm"><select id="direction" aria-label="方向">
      <option value="above">涨至</option><option value="below">跌至</option></select>
      <input id="target" inputmode="decimal" aria-label="目标价" placeholder="目标价" required>
      <button class="primary">添加</button></form><div id="alarms">${alarmList(s, code)}</div></section>
    <button data-act="close" data-code="${code}" class="danger wide">移除自选</button>`;
}
