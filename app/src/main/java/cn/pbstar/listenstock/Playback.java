package cn.pbstar.listenstock;

enum Playback {
    SPEAK, DISPLAY, WAIT;

    // 初始化时先等待语音同步。通话或故障退避期间，有可见浮窗就由它单独消费这条消息。
    static Playback choose(boolean voice, boolean ready, boolean unavailable, boolean visible) {
        if (!voice) return DISPLAY;
        if (ready) return SPEAK;
        return unavailable && visible ? DISPLAY : WAIT;
    }
}
