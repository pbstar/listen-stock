import {action, codeText, el, esc, header, icon, label, updateHtml} from './ui.js';
import {port} from './port.js';

const alerts = {rapid: '快速涨跌', alarm: '价格闹钟', large: '大单监控', lock: '封单监控'};
const messageTime = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai', hourCycle: 'h23', year: 'numeric', month: '2-digit', day: '2-digit',
  hour: '2-digit', minute: '2-digit', second: '2-digit',
});

function message(m, fresh) {
  const title = m.type === 'timed' ? m.name : alerts[m.type];
  const stamp = `<span class="line"><small class="${fresh ? 'new' : ''}">${esc(title)}</small>
    <small>${messageTime.format(m.time)}</small></span>`;
  if (m.type === 'timed') {
    return `<div class="message report">${stamp}${m.items.map(item =>
      `<button data-act="detail" data-code="${item.code}">
        <strong>${esc(item.name)}</strong><span>${esc(item.body)}</span></button>`).join('')}</div>`;
  }
  return `<button class="message" data-act="detail" data-code="${m.code}">${stamp}
    <strong>${esc(m.name)}</strong>　${esc(m.body)}</button>`;
}

export function messages() {
  return header('消息') + '<div id="inbox">正在加载消息…</div>';
}

export async function updateMessages(y) {
  const list = el('inbox');
  if (list.dataset.loading) return;
  list.dataset.loading = 'true';
  const result = await port.readMessages();
  if (!list.isConnected) return;
  delete list.dataset.loading;
  if (!result) {
    list.textContent = '消息读取失败，请重新进入消息页';
    return;
  }
  const rows = result.messages.reverse();
  const unread = Math.min(rows.length, Number(list.dataset.unread || 0) + result.unread);
  list.dataset.unread = String(unread);
  list.innerHTML = rows.length ? `<section class="panel">
    ${rows.map((m, i) => message(m, i < unread)).join('')}</section>` :
    `<section class="empty">${icon('bell')}暂无消息<p>开启监控后，触发的提醒会出现在这里。</p></section>`;
  if (y != null) window.scrollTo(0, y);
}

export function search() {
  return header('加入自选') + `<section class="panel">
    <form id="search" class="line" novalidate><input id="keyword" type="search" maxlength="40" autocomplete="off"
      placeholder="名称或代码，如 600519" aria-label="名称或代码" required>
      <button class="primary">搜索</button></form>
    <div id="results"><p>支持沪、深、京股票和场内基金。</p></div></section>`;
}

export function results(rows, stocks) {
  if (!rows) return '<p>搜索失败，请检查网络后重试。</p>';
  if (!rows.length) return '<p>没有匹配的标的，试试完整名称或代码。</p>';
  return rows.map(({name, code}) => {
    const added = stocks.some(item => item.code === code);
    return `<div class="line result"><span class="name">${esc(name)}<small>${codeText(code)}</small></span>
      <button class="soft" data-act="join" data-code="${code}" ${added ? 'disabled' : ''}>
        ${added ? '已加入自选' : '加入自选'}</button></div>`;
  }).join('');
}

export function manage() {
  return header('管理自选', '<button class="active" data-act="back">完成</button>') +
    `<section class="panel"><div id="managed"></div>
      <button class="wide active" data-act="add">${icon('add')}加入自选</button></section>
      <p>上移或下移后，首页会恢复自定义顺序。</p>`;
}

export function updateManage(s) {
  const rows = s.book.stocks;
  updateHtml(el('managed'), rows.map((item, i) => `<div class="line result">
      <span class="name">
        ${label(item, s.quotes[item.code])}<small>${codeText(item.code)}</small></span>
      ${action('up', '上移', item.code, i === 0 ? 'disabled' : '')}
      ${action('down', '下移', item.code, i === rows.length - 1 ? 'disabled' : '')}
      ${action('close', '移除', item.code, 'aria-haspopup="dialog"')}</div>`).join(''));
}

export function removalDialog(s, code) {
  const item = s.book.stocks.find(stock => stock.code === code);
  const dialog = document.createElement('dialog');
  dialog.id = 'removal';
  dialog.setAttribute('aria-labelledby', 'removalTitle');
  dialog.setAttribute('aria-describedby', 'removalNote');
  dialog.innerHTML = `<form method="dialog">
    <h2 id="removalTitle">移除自选？</h2>
    <p id="removalNote"><strong>${label(item, s.quotes[code])}（${codeText(code)}）</strong>
      该标的的价格闹钟会一并删除，历史消息保留。</p>
    <div class="line"><button autofocus>取消</button>
      <button class="danger" value="remove">确认移除</button></div>
  </form>`;
  return dialog;
}
