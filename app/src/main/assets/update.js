import {parseResult, port} from './port.js';
import {el, esc, openDialog, updateHtml} from './ui.js';

/** @type {UpdateState} */
let info = {current: '', phase: 'idle', prompt: false};
let shownVersion = 0;
const inProgress = () => ['downloading', 'ready', 'installing'].includes(info.phase);
const sizeText = (bytes = 0) => (bytes / 1_000_000).toFixed(2) + ' MB';
const percent = () => info.size ? Math.min(100, Math.floor((info.received || 0) / info.size * 100)) : 0;

function updateEntries() {
  const settings = document.querySelector('.brand [data-act="settings"]');
  if (settings) {
    const marked = info.phase === 'available' || inProgress();
    if (settings.classList.contains('update-dot') !== marked) {
      settings.classList.toggle('update-dot', marked);
      settings.setAttribute('aria-label', marked ? '设置，有新版本' : '设置');
    }
    return;
  }
  const version = el('installedVersion'), status = el('updateStatus');
  if (!version || !status) return;
  const labels = {
    idle: '', checking: '正在检查…', available: '发现新版本 ' + info.versionName,
    downloading: '已下载 ' + percent() + '%', ready: '继续安装', installing: '正在安装…',
    latest: '已是最新版', incompatible: '系统不兼容', error: '点击重试',
  };
  version.textContent = info.current ? '当前版本 ' + info.current : '';
  status.textContent = labels[info.phase];
}

/** @param {string} buttons */
function actions(buttons) {
  return `<div class="line">${buttons}</div>`;
}

function releaseNotes() {
  if (!info.releaseNotes?.length) return '';
  return `<ul>${info.releaseNotes.map(note => `<li>${esc(note)}</li>`).join('')}</ul>`;
}

function available() {
  return `<h2 id="updateTitle">发现新版本 ${esc(info.versionName)}</h2>
    <p>当前版本 ${esc(info.current)} · ${sizeText(info.size)}</p>
    ${releaseNotes()}
    ${actions(`<button value="skip">跳过此版本</button><button autofocus>稍后再说</button>
      <button class="primary" type="button" value="download">立即更新</button>`)}`;
}

function downloading() {
  return `<div class="download-heading">
      <h2 id="updateTitle">正在下载 ${esc(info.versionName)}</h2>
      <span id="downloadPercent" class="active" aria-hidden="true"></span>
    </div>
    <progress id="updateProgress" value="0" max="100" aria-label="下载进度"></progress>
    <p id="downloadAmount"></p>
    ${actions('<button value="cancel">取消下载</button><button class="soft" autofocus>收起</button>')}`;
}

function ready() {
  return `<h2 id="updateTitle">新版本 ${esc(info.versionName)} 已下载</h2>
    ${info.message ? `<p class="danger">${esc(info.message)}</p>` : ''}
    <p>安装会中断当前监听，完成后请重新打开摸鱼听盘。若系统要求授权，请允许来自此来源的应用。</p>
    ${actions(`<button>稍后安装</button>
      <button class="primary" type="button" value="install">${info.message ? '继续安装' : '立即安装'}</button>`)}`;
}

function content() {
  if (info.phase === 'available') return available();
  if (info.phase === 'downloading') return downloading();
  if (info.phase === 'ready') return ready();
  const titles = {
    idle: '检查更新', checking: '正在检查更新…', latest: '已是最新版本', incompatible: '新版本与当前系统不兼容',
    error: '更新失败', installing: '等待系统安装确认',
  };
  const retry = info.phase === 'error' ? '<button class="primary" type="button" value="check">重试</button>' : '';
  return `<h2 id="updateTitle">${titles[info.phase]}</h2>
    <p>${esc(info.message || '当前版本 ' + info.current)}</p>
    ${info.phase === 'latest' && info.current === info.versionName ? releaseNotes() : ''}
    ${actions('<button>关闭</button>' + retry)}`;
}

/** @param {HTMLElement} dialog */
function render(dialog) {
  // 下载过程中只刷新进度和字节数，保留按钮节点，避免打断用户点击。
  updateHtml(dialog, `<form method="dialog">${content()}</form>`);
  if (info.phase === 'available' && info.versionCode) shownVersion = info.versionCode;
  if (info.phase !== 'downloading') return;
  const progress = /** @type {HTMLProgressElement} */ (el('updateProgress'));
  const value = percent();
  progress.value = value;
  el('downloadPercent').textContent = value + '%';
  el('downloadAmount').textContent = `${sizeText(info.received)} / ${sizeText(info.size)}`;
}

/** @param {() => void} syncNavigation */
function showUpdate(syncNavigation) {
  const page = el('page');
  if (!page || el('updateDialog')) return;
  const dialog = document.createElement('dialog');
  dialog.id = 'updateDialog';
  dialog.className = 'confirmation';
  dialog.setAttribute('aria-labelledby', 'updateTitle');
  dialog.addEventListener('click', event => {
    const button = event.target;
    if (!(button instanceof HTMLButtonElement) || button.type !== 'button') return;
    const action = button.value;
    if (action === 'download' || action === 'install' || action === 'check') port.update(action);
  });
  dialog.onclose = () => {
    dialog.remove();
    syncNavigation();
    if (dialog.returnValue === 'cancel') port.update('cancel');
    else if (info.phase === 'available') port.update(dialog.returnValue === 'skip' ? 'skip' : 'later');
  };
  page.append(dialog);
  render(dialog);
  openDialog(dialog);
  syncNavigation();
}

/** @param {string} json */
function receive(json) {
  const next = parseResult(json);
  if (!next) return;
  info = next;
  if (!info.prompt) shownVersion = 0;
  const dialog = el('updateDialog');
  if (dialog?.hasAttribute('open')) render(dialog);
}

/**
 * @param {() => void} syncNavigation
 * @param {() => boolean} mayPrompt
 */
export function setupUpdates(syncNavigation, mayPrompt) {
  let foreground = true;
  function sync() {
    updateEntries();
    if (!foreground || info.phase !== 'available' || !info.prompt || shownVersion === info.versionCode) return;
    if (mayPrompt()) showUpdate(syncNavigation);
  }
  window.portUpdate = json => {
    receive(json);
    sync();
  };
  return {
    sync,
    open() {
      if (!inProgress()) {
        info = {current: info.current, phase: 'checking', prompt: false};
        port.update('check');
      }
      showUpdate(syncNavigation);
    },
    /** @param {boolean} visible */
    visibility(visible) {
      foreground = visible;
      // 恢复前台后等原生推送新状态，避免按离开前的旧清单弹窗。
      if (!visible) info.prompt = false;
    },
  };
}
