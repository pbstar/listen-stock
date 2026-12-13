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

export const port = {
  ready: () => window.AndroidPort.ready(),
  screen: (name, needsUs) => window.AndroidPort.screen(name, needsUs),
  refresh: () => window.AndroidPort.refresh(),
  readMessages: async () => JSON.parse(await call('change', 'read', '')),
  change: (action, data) => call('change', action, typeof data === 'string' ? data : JSON.stringify(data)),
  query: async (type, key) => JSON.parse(await call('query', type, key)),
};
