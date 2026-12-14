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
  /** @type {Window['AndroidPort']['screen']} */
  screen: (handleBack, view) => window.AndroidPort.screen(handleBack, view),
  /** @param {boolean} enabled */
  screenOff: (enabled, confirmed = false) => window.AndroidPort.screenOff(enabled, confirmed),
  notifications: enabled => window.AndroidPort.notifications(enabled),
  refresh: () => window.AndroidPort.refresh(),
  readMessages: async () => JSON.parse(await call('change', 'read', '')),
  change: (action, data) => call('change', action, typeof data === 'string' ? data : JSON.stringify(data)),
  query: async (type, key) => JSON.parse(await call('query', type, key)),
};
