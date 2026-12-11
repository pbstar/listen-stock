import {fresh, hit, sentence} from './market.js';

// 自选顺序和规则由调用方持久化。最新一批缺失的证券只保留上次报价供查看。
export class Book {
  constructor(saved) {
    this.stocks = saved;
    this.quotes = new Map();
    this.available = new Set();
  }

  apply(quotes, now) {
    this.available.clear();
    for (const q of quotes) {
      const previous = this.quotes.get(q.code);
      if (previous && previous.time <= now && (q.time > now || previous.time > q.time)) continue;
      this.quotes.set(q.code, q);
      this.available.add(q.code);
    }
    const alerts = [];
    for (const stock of this.stocks) {
      const q = this.quotes.get(stock.code);
      if (this.available.has(stock.code) && hit(stock.rule, q, now)) {
        alerts.push({kind: 'alert', code: q.code, time: q.time, created: now,
          text: '条件提醒，' + sentence(q)});
        delete stock.rule;
      }
    }
    return alerts;
  }

  valid(code, now) {
    return this.available.has(code) && fresh(this.quotes.get(code), now);
  }

  round(now) {
    return this.stocks.filter(s => this.valid(s.code, now)).map(s => {
      const q = this.quotes.get(s.code);
      return {kind: 'round', code: q.code, time: q.time, created: now, text: sentence(q)};
    });
  }
}
