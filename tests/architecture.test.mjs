import {test} from 'node:test';
import assert from 'node:assert/strict';
import {Book} from '../app/src/main/assets/book.js';
import {fresh, hit, maxAge, parseTencent, SampleSource, sentence, stamp, symbol} from '../app/src/main/assets/market.js';
import {Playback} from '../app/src/main/assets/playback.js';

const code = 'sh600000';
const time = stamp('20261211143000');
const goal = {field: 'price', direction: 'above', value: 10};
const quote = {code, name: '示例股票', price: 10, change: 0, time};
function raw(q) {
  const fields = Array(33).fill('');
  [fields[1], fields[3], fields[30], fields[32]] = [q.name, q.price, '20261211143000', q.change];
  return 'v_' + q.code + '="' + fields.join('~') + '";';
}

test('样例源和腾讯报文经过同一条业务链，仅在 10.00 触发；过期帧保留显示', async () => {
  const sample = new SampleSource();
  const books = [new Book([{code, rule: goal}]), new Book([{code, rule: goal}])];
  const spoken = [[], []];
  const players = spoken.map(log => new Playback({
    async speak(text) { log.push(text); return 'done'; },
  }, () => true, () => assert.fail('播放失败')));
  for (let step = 0; step < 4; step++) {
    const [q] = await sample.read([code]);
    const frames = [[q], parseTencent(raw(q), [code])];
    for (let i = 0; i < books.length; i++) {
      const clock = i === 0 ? sample.now() : time + (step === 3 ? maxAge + 1 : 0);
      const book = books[i];
      for (const alert of book.apply(frames[i], clock)) players[i].alert(alert);
      assert.equal(book.quotes.get(code).price, q.price);
      assert.equal(book.round(clock).length, step === 3 ? 0 : 1);
      assert.equal(spoken[i].length, step === 0 ? 0 : 1);
    }
    sample.advance();
  }
  assert.deepEqual(spoken[0], ['条件提醒，示例股票，10.00元，持平。']);
  assert.deepEqual(spoken[0], spoken[1]);
  assert.equal(books[0].stocks[0].rule, undefined);
});

test('乱序、缺失和过期行情只供查看，仍可等待有效报价', () => {
  const book = new Book([{code}]);
  book.apply([quote], time);
  book.stocks[0].rule = goal;
  for (const [batch, clock] of [[[], time], [[{...quote, time: time - 1}], time], [[quote], time + maxAge + 1]]) {
    assert.deepEqual(book.apply(batch, clock), []);
    assert.equal(book.round(clock).length, 0);
    assert.equal(book.quotes.get(code), quote);
    assert.equal(book.stocks[0].rule, goal);
  }
  assert.deepEqual(book.apply([{...quote, time: time + 86400000}], time), []);
  assert.equal(book.apply([quote], time).length, 1);
  const empty = new Book([{code, rule: goal}]);
  assert.deepEqual(empty.apply([{...quote, time: time + 86400000}], time), []);
  assert.equal(empty.apply([quote], time).length, 1);
});

test('沪深代码、北京时间、精度和涨跌幅方向', () => {
  assert.equal(symbol(' 600000 '), code);
  assert.equal(symbol('000001'), 'sz000001');
  assert.equal(symbol('SH000001'), 'sh000001');
  assert.equal(symbol('123'), null);
  assert.equal(new Date(time).toISOString(), '2026-12-11T06:30:00.000Z');
  assert.equal(fresh(quote, time - 1), false);
  const etf = {...quote, code: 'sh510300', name: '示例 ETF', price: 1.025, change: -0.6};
  assert.equal(sentence(etf), '示例 ETF，1.025元，下跌百分之0.6。');
  assert.equal(hit({field: 'change', direction: 'below', value: -0.6}, etf, time), true);
  assert.deepEqual(parseTencent(raw({...etf, change: ''}), [etf.code]), []);
  assert.deepEqual(parseTencent(raw(etf), [code]), []);
});

test('提醒在句间插播，过期和已取消的条目不补读', async () => {
  const log = [];
  const callbacks = [];
  const player = new Playback({
    speak(text) {
      log.push(text);
      return new Promise(resolve => callbacks.push(resolve));
    },
    stop() { callbacks.shift()('interrupted'); },
  }, item => item.text !== '过期', () => assert.fail('主动停止不应清空下一轮'));
  const item = text => ({text, kind: 'round'});
  player.round(['第一只', '过期', '第二只'].map(item));
  player.alert({text: '提醒', kind: 'alert'});
  assert.deepEqual(log, ['第一只']);
  callbacks.shift()('done');
  await Promise.resolve();
  assert.deepEqual(log, ['第一只', '提醒']);
  callbacks.shift()('done');
  await Promise.resolve();
  assert.deepEqual(log, ['第一只', '提醒', '第二只']);
  player.cancel(() => true);
  player.round([item('新一轮')]);
  await Promise.resolve();
  assert.equal(player.current.text, '新一轮');
});
