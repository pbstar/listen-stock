import {parseTencent} from './market.js';
const callbacks = new Map();
let sequence = 0;

function call(method, ...args) {
  return new Promise(resolve => {
    const id = String(++sequence);
    callbacks.set(id, resolve);
    window.AndroidPort[method](id, ...args);
  });
}

window.portResult = (id, value) => {
  const resolve = callbacks.get(id);
  callbacks.delete(id);
  if (resolve) resolve(value);
};

export const live = {
  async read(codes) {
    const result = [];
    for (let i = 0; i < codes.length; i += 80) {
      const batch = codes.slice(i, i + 80);
      const raw = await call('quotes', batch.join(','));
      if (raw === null) throw new Error('暂时取不到行情');
      result.push(...parseTencent(raw, batch));
    }
    return result;
  },
};

export const speech = {
  speak: (text, created) => call('speak', text, created),
  stop: () => window.AndroidPort.stop(),
};
