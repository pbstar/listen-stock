package cn.pbstar.listenstock;

import android.content.Context;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;

// 语音开关可以先于监控开启，耳机监听不能依附于某一次播报的生命周期。
final class HeadsetMonitor extends AudioDeviceCallback {
    private final AudioManager audio;
    private final Runnable disconnected;
    private boolean active;

    HeadsetMonitor(Context context, Runnable disconnected) {
        audio = context.getSystemService(AudioManager.class);
        this.disconnected = disconnected;
    }

    void sync(boolean enabled) {
        if (active == enabled) return;
        active = enabled;
        if (enabled) audio.registerAudioDeviceCallback(this, new Handler(Looper.getMainLooper()));
        else audio.unregisterAudioDeviceCallback(this);
    }

    @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
        if (!active) return;
        for (AudioDeviceInfo device : removed) {
            int type = device.getType();
            if (device.isSink() && (type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
                    || type == AudioDeviceInfo.TYPE_WIRED_HEADSET || type == AudioDeviceInfo.TYPE_USB_HEADSET
                    || type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || type == AudioDeviceInfo.TYPE_BLE_HEADSET)) {
                disconnected.run();
                return;
            }
        }
    }
}
