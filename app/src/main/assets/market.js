export const indices = [['sh000001', '上证'], ['sz399001', '深成'], ['sz399006', '创业板']];
export const maxAge = 90_000;

export function symbol(input) {
  const value = input.trim().toLowerCase();
  if (/^(sh|sz)\d{6}$/.test(value)) return value;
  if (/^[569]\d{5}$/.test(value)) return 'sh' + value;
  if (/^[0123]\d{5}$/.test(value)) return 'sz' + value;
  return null;
}

export function fresh(quote, now) {
  return Boolean(quote && now >= quote.time && now - quote.time <= maxAge);
}

export function percent(value) {
  return (value > 0 ? '+' : '') + value.toFixed(2) + '%';
}

export function priceText(q) {
  const places = /ETF/i.test(q.name) || /^(sh5|sz1)/.test(q.code) ? 3 : 2;
  return q.price.toFixed(places);
}

export function sentence(q) {
  const movement = q.change === 0 ? '持平' :
    (q.change > 0 ? '上涨' : '下跌') + '百分之' + Math.abs(q.change);
  return q.name + '，' + priceText(q) + '元，' + movement + '。';
}

export function hit(rule, q, now) {
  if (!rule || !fresh(q, now)) return false;
  return rule.direction === 'above' ? q[rule.field] >= rule.value : q[rule.field] <= rule.value;
}

export function stamp(raw) {
  if (!/^\d{14}$/.test(raw)) return NaN;
  const date = raw.slice(0, 4) + '-' + raw.slice(4, 6) + '-' + raw.slice(6, 8);
  const clock = raw.slice(8, 10) + ':' + raw.slice(10, 12) + ':' + raw.slice(12);
  return Date.parse(date + 'T' + clock + '+08:00');
}

export function parseTencent(body, requested) {
  const result = [];
  for (const line of body.split(';')) {
    const match = /^v_((?:sh|sz)\d{6})="([^"]+)"$/.exec(line.trim());
    if (!match || !requested.includes(match[1])) continue;
    const fields = match[2].split('~');
    const [price, change] = [fields[3], fields[32]].map(Number);
    const time = stamp(fields[30]);
    if (!fields[1] || !(price > 0) || !Number.isFinite(price) ||
        !fields[32]?.trim() || !Number.isFinite(change) || !Number.isFinite(time)) continue;
    result.push({code: match[1], name: fields[1], price, change, time});
  }
  return result;
}

export class SampleSource {
  constructor() { this.reset(); }
  reset() { this.step = 0; this.time = Date.now(); }
  advance() { this.step = (this.step + 1) % 4; this.time = Date.now(); }
  now() { return Date.now() + (this.step === 3 ? maxAge + 1000 : 0); }
  async read(codes) {
    const values = [9.99, 10.00, 10.02, 10.03];
    const price = values[this.step];
    const rows = {
      sh600000: ['示例股票', price, [-0.10, 0, 0.20, 0.30][this.step]],
      sh510300: ['示例 ETF', 1.025, -0.60],
      sh000001: ['上证', 3200, 0.12], sz399001: ['深成', 10000, -0.21],
      sz399006: ['创业板', 2200, 0],
    };
    const time = this.time;
    return codes.filter(code => rows[code]).map(code => {
      const [name, price, change] = rows[code];
      return {code, name, price, change, time};
    });
  }
}
