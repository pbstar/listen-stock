import {background, speech} from './port.js';

const byId = id => document.getElementById(id);
const voice = text => { byId('voice').textContent = text; };

byId('speak').onclick = async () => {
  voice('正在播报');
  const result = await speech.speak('你好，这是语音播报示例。', Date.now());
  voice(result === 'done' ? '语音已关闭' :
    result === 'unavailable' ? '中文语音不可用，请检查系统语音引擎' : '播报已中断');
};
byId('stop').onclick = () => {
  speech.stop();
  voice('语音已关闭');
};

byId('background').onchange = async event => {
  if (event.target.checked) {
    const outcome = await background.start(JSON.stringify({example: true}));
    if (outcome !== 'ok') {
      event.target.checked = false;
      byId('service').textContent = '服务启动失败';
    }
  } else {
    await background.stop();
    byId('service').textContent = '服务未启动';
  }
};

// Java 侧的回调：服务状态、播放结果、系统中断和页面前后台切换。
window.portState = json => {
  const state = JSON.parse(json);
  byId('background').checked = Boolean(state.running);
  byId('service').textContent = state.running ? state.status : '服务未启动';
};
window.portInterrupt = reason => voice(reason);
window.portVisibility = visible => { if (!visible) voice('语音已关闭'); };

background.state().then(json => { if (json) window.portState(json); });
