// 每次只把一句交给系统。句间重新检查有效期，并让条件提醒先出队。
export class Playback {
  constructor(port, eligible, failed) {
    this.port = port;
    this.eligible = eligible;
    this.failed = failed;
    this.pending = [];
    this.current = null;
  }

  round(items) {
    this.pending = this.pending.filter(item => item.kind !== 'round');
    this.pending.push(...items);
    this.drain();
  }

  alert(item) {
    const next = this.pending.findIndex(entry => entry.kind === 'round');
    this.pending.splice(next < 0 ? this.pending.length : next, 0, item);
    this.drain();
  }

  cancel(match) {
    this.pending = this.pending.filter(item => !match(item));
    if (this.current && match(this.current)) {
      this.current = null;
      this.port.stop();
    }
    this.drain();
  }

  async drain() {
    if (this.current) return;
    let item;
    do { item = this.pending.shift(); } while (item && !this.eligible(item));
    if (!item) return;
    this.current = item;
    const result = await this.port.speak(item.text, item.created);
    if (this.current !== item) return;
    this.current = null;
    if (result !== 'done') {
      this.pending = [];
      this.failed(result);
      return;
    }
    this.drain();
  }
}
