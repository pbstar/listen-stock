import {Book} from './book.js';
import {fresh, indices, SampleSource, symbol} from './market.js';
import {Playback} from './playback.js';
import {live, speech} from './port.js';
import {byId, displayAlerts, renderBook} from './view.js';

const sample = new SampleSource();
let source = live;
let book;
let generation = 0;
let busy = false;
let resumed = true;
let foreground = !document.hidden;
let nextRound = 0;
let ruleCode;
let messages = [];
const now = () => source === sample ? sample.now() : Date.now();
const storageKey = () => source === sample ? 'watch.sample.v1' : 'watch.live.v1';
const voice = text => { byId('voice').textContent = text; };

const playback = new Playback(speech, item =>
  foreground && book.stocks.some(s => s.code === item.code) &&
  book.valid(item.code, now()) && fresh(item, now()), result => {
    silence(result === 'interrupted' ? '播报已中断，可手动恢复' : '中文语音不可用，请检查系统语音引擎');
  });

function silence(label = '语音已关闭') {
  byId('periodic').checked = false;
  byId('alerts').checked = false;
  nextRound = 0;
  playback.cancel(() => true);
  voice(label);
}

function save() {
  localStorage.setItem(storageKey(), JSON.stringify(book.stocks));
}

function switchSource() {
  generation++;
  busy = false;
  silence();
  source = byId('source').value === 'sample' ? sample : live;
  const saved = localStorage.getItem(storageKey());
  book = new Book(saved ? JSON.parse(saved) :
    source === sample ? [{code: 'sh600000'}, {code: 'sh510300'}] : []);
  sample.reset();
  messages = [];
  displayAlerts(messages);
  byId('advance').hidden = source !== sample;
  renderBook(book, now());
  refresh();
}

function deliver(items) {
  if (!items.length) return;
  save();
  messages.unshift(...items.map(item => item.text));
  messages = messages.slice(0, 10);
  displayAlerts(messages);
  if (byId('alerts').checked) items.forEach(item => playback.alert(item));
}

async function refresh() {
  if (busy || !foreground) return;
  busy = true;
  const version = generation;
  const codes = [...new Set([...indices.map(([code]) => code), ...book.stocks.map(s => s.code)])];
  let quotes = [];
  let status;
  try {
    quotes = await source.read(codes);
    status = source === sample ? '样例 ' + (sample.step + 1) + '/4 · ' +
      ['低于目标价', '等于目标价', '高于目标价', '报价已过期'][sample.step] :
      quotes.length < codes.length ? '部分证券暂无报价' : '行情每 15 秒更新';
  } catch {
    status = '暂时取不到行情，保留上次报价';
  }
  if (version !== generation) return;
  busy = false;
  byId('status').textContent = status;
  deliver(book.apply(quotes, now()));
  renderBook(book, now());
  if (byId('periodic').checked && Date.now() >= nextRound) round();
}

function reload() {
  generation++;
  busy = false;
  refresh();
}

function round() {
  nextRound = Date.now() + 60_000;
  const items = book.round(now());
  playback.round(items);
  voice(items.length ? '已请求播报 ' + items.length + ' 只自选' : '暂无可播报的新报价');
}

function openRule(code) {
  ruleCode = code;
  const rule = book.stocks.find(s => s.code === code).rule;
  byId('rulename').textContent = (book.quotes.get(code)?.name || code) + ' · 提醒';
  byId('direction').value = rule?.direction || 'above';
  byId('field').value = rule?.field || 'price';
  byId('threshold').value = rule?.value ?? '';
  byId('clear').hidden = !rule;
  byId('rulehint').textContent = '首次命中后自动停用';
  byId('rulebox').showModal();
}

function changeRule(rule) {
  const stock = book.stocks.find(s => s.code === ruleCode);
  if (!stock) return;
  if (rule) stock.rule = rule;
  else delete stock.rule;
  save();
  byId('rulebox').close();
  renderBook(book, now());
  reload();
}

byId('ruleform').onsubmit = event => {
  event.preventDefault();
  const field = byId('field').value;
  const value = byId('threshold').valueAsNumber;
  if (!Number.isFinite(value) || (field === 'price' && value <= 0)) {
    byId('rulehint').textContent = '请输入有效阈值，目标价须大于零';
    return;
  }
  changeRule({field, direction: byId('direction').value, value});
};
byId('clear').onclick = () => changeRule(null);
document.querySelectorAll('[data-close]').forEach(button => {
  button.onclick = () => button.closest('dialog').close();
});

byId('stocks').onclick = event => {
  const {action, code} = event.target.dataset;
  if (action === 'rule') openRule(code);
  if (action === 'remove') {
    book.stocks = book.stocks.filter(stock => stock.code !== code);
    playback.cancel(item => item.code === code);
    save();
    renderBook(book, now());
    reload();
  }
};

byId('add').onclick = () => {
  byId('code').value = '';
  byId('addhint').textContent = source === sample ? '样例提供 sh600000 和 sh510300' : '';
  byId('adddialog').showModal();
  byId('code').focus();
};
byId('addform').onsubmit = event => {
  event.preventDefault();
  const code = symbol(byId('code').value);
  if (!code || book.stocks.some(s => s.code === code)) {
    byId('addhint').textContent = code ? '已在自选中' : '请输入沪深证券代码';
    return;
  }
  book.stocks.push({code});
  save();
  byId('adddialog').close();
  renderBook(book, now());
  reload();
};

byId('source').onchange = switchSource;
byId('advance').onclick = () => { sample.advance(); reload(); };
byId('refresh').onclick = refresh;
byId('once').onclick = round;
byId('stop').onclick = () => silence();
byId('periodic').onchange = event => {
  if (event.target.checked) round();
  else { playback.cancel(item => item.kind === 'round'); voice('定时播报已关闭'); }
};
byId('alerts').onchange = event => {
  if (!event.target.checked) playback.cancel(item => item.kind === 'alert');
  voice(event.target.checked ? '触线时将朗读提醒' : '条件语音已关闭');
};

window.portInterrupt = reason => silence(reason + '，可手动恢复');
function updateVisibility() {
  const visible = resumed && !document.hidden;
  if (visible === foreground) return;
  foreground = visible;
  if (!visible) {
    generation++;
    busy = false;
    silence('已暂停，可手动恢复');
  } else refresh();
}
window.portVisibility = visible => { resumed = visible; updateVisibility(); };
document.addEventListener('visibilitychange', updateVisibility);
switchSource();
setInterval(refresh, 15_000);
