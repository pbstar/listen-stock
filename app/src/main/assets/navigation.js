import {port} from './port.js';
import {el} from './ui.js';

export function activeDialog() {
  const dialogs = el('page').querySelectorAll('dialog[open]');
  return dialogs[dialogs.length - 1];
}

const stack = [];
let swipeStart;

export function navigation(current, show) {
  function syncNavigation() {
    const {screen, code, tab} = current();
    const quotes = screen === 'home' ? tab : screen === 'detail' ? code : screen;
    port.screen(stack.length > 0 || !!activeDialog(), quotes);
  }

  function go(next, symbol) {
    const {screen, code, ready} = current();
    if (!ready || next === screen) return;
    stack.push([screen, code, scrollY]);
    swipeStart = null;
    show(next, symbol);
  }

  function back() {
    const dialog = activeDialog();
    if (dialog instanceof HTMLDialogElement) return dialog.close();
    if (stack.length) show(...stack.pop());
  }

  window.portBack = back;
  window.portMessages = () => go('bell');
  return {syncNavigation, go, back};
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
  window.portBack();
}, {passive: false});
