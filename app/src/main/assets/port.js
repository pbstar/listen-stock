// 页面调用 Java 的通用通道：每次调用带一个 id，Java 通过 window.portResult 回传结果。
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

export const speech = {
  speak: (text, created) => call('speak', text, created),
  stop: () => window.AndroidPort.stop(),
};

export const background = {
  start: config => call('backgroundStart', config),
  stop: () => call('backgroundStop'),
  sync: config => call('backgroundSync', config),
  state: () => call('backgroundState'),
};
