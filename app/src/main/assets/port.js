const TIMEOUT_MS = 15000;
const callbacks = new Map();
let sequence = 0;

// null 是原生返回的失败，undefined 表示未收到确认，写操作不可直接重试。
function call(send) {
  return new Promise(resolve => {
    const id = String(++sequence);
    const timer = setTimeout(() => finish(id, undefined), TIMEOUT_MS);
    callbacks.set(id, value => {
      clearTimeout(timer);
      resolve(value);
    });
    try {
      send(id);
    } catch {
      finish(id, null);
    }
  });
}

function finish(id, value) {
  const resolve = callbacks.get(id);
  callbacks.delete(id);
  if (resolve) resolve(value);
}

window.portResult = finish;

export function parseResult(value) {
  if (value == null) return null;
  try {
    return JSON.parse(value);
  } catch {
    return null;
  }
}

function notify(send) {
  try {
    send(window.AndroidPort);
  } catch {
    window.portError('无法连接应用，请重新打开听盘');
  }
}

export const port = {
  ready: () => notify(bridge => bridge.ready()),
  /** @type {Window['AndroidPort']['screen']} */
  screen: (handleBack, view) => notify(bridge => bridge.screen(handleBack, view)),
  /** @param {boolean} enabled */
  autoMonitor: (enabled, confirmed = false) => notify(bridge => bridge.autoMonitor(enabled, confirmed)),
  notifications: enabled => notify(bridge => bridge.notifications(enabled)),
  floating: enabled => notify(bridge => bridge.floating(enabled)),
  refresh: () => notify(bridge => bridge.refresh()),
  /** @type {Window['AndroidPort']['update']} */
  update: action => notify(bridge => bridge.update(action)),
  readMessages: async () => parseResult(await call(id => window.AndroidPort.change(id, 'read', ''))),
  change: (action, data) => call(id => window.AndroidPort.change(id, action,
    typeof data === 'string' ? data : JSON.stringify(data))),
  query: async (type, key) => parseResult(await call(id => window.AndroidPort.query(id, type, key))),
};
