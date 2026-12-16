import {el, field, icon, openDialog} from './ui.js';

export function picker(id, title, choice, extra = '') {
  return `<button type="button" id="${id}" class="picker line" data-act="pick" data-code="${id}"
    title="${title}" value="${choice.value}" aria-haspopup="dialog">
    <span>${choice.title}</span>${extra}${icon('down')}</button>`;
}

export function sheetTitle(title) {
  return `<div class="line"><h2>${title}</h2>
    <button type="button" data-act="back" aria-label="关闭">${icon('close')}</button></div>`;
}

function choiceRow(item, current) {
  const selected = item.value === current;
  return `<button class="line" value="${item.value}" aria-pressed="${selected}" ${selected ? 'autofocus' : ''}>
    <span>${item.title}</span>${selected ? icon('check') : ''}</button>`;
}

export function openPicker(id, items, choose) {
  const trigger = field(id);
  const dialog = document.createElement('dialog');
  dialog.className = 'sheet-dialog';
  dialog.setAttribute('aria-label', trigger.title);
  dialog.innerHTML = `<form method="dialog" class="sheet">
    ${sheetTitle(trigger.title)}
    <div class="choices">${items.map(item => choiceRow(item, trigger.value)).join('')}</div>
  </form>`;
  dialog.onclose = () => {
    dialog.remove();
    const item = items.find(item => item.value === dialog.returnValue);
    if (trigger.isConnected && item && item.value !== trigger.value) choose(item);
  };
  el('page').append(dialog);
  openDialog(dialog);
  dialog.querySelector('[aria-pressed="true"]')?.scrollIntoView({block: 'nearest'});
}
