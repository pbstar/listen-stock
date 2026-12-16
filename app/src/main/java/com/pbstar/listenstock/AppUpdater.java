package com.pbstar.listenstock;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONException;
import org.json.JSONObject;

// 只在主线程切换状态。下载归应用所有，前台页面重建时只重新绑定进度。
final class AppUpdater {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final UpdateHistory history;
    private final UpdateSource source;
    private final UpdateInstaller installer;
    private final File directory;
    private MainActivity page;
    private UpdateRelease release;
    private String phase = "idle", message;
    private long received;
    private volatile int downloadId;
    private boolean manual, awaitingPermission;

    AppUpdater(Context context) {
        history = new UpdateHistory(context);
        source = new UpdateSource(context);
        installer = new UpdateInstaller(context);
        directory = new File(context.getCacheDir(), "updates");
        release = history.cached();
        restore();
        File keep = "ready".equals(phase) ? file(release) : null;
        worker.execute(() -> clean(keep));
    }

    private File file(UpdateRelease item) { return new File(directory, item.sha256 + ".apk"); }

    private void clean(File keep) {
        File[] files = directory.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (!f.equals(keep)) f.delete();
        }
    }

    private void restore() {
        if (release == null) phase = "idle";
        else if (release.versionCode <= BuildConfig.VERSION_CODE) phase = "latest";
        else if (release.minSdk > Build.VERSION.SDK_INT) phase = "incompatible";
        else if (file(release).isFile()) phase = "ready";
        else phase = "available";
    }

    void attach(MainActivity activity) {
        page = activity;
        if (awaitingPermission) {
            awaitingPermission = false;
            install(false);
        } else if (!busy() && history.due() && !BuildConfig.CNB_REPO.isEmpty()) {
            check(false);
        } else {
            publish();
        }
    }

    void detach(MainActivity activity) {
        if (page == activity) page = null;
    }

    void action(MainActivity activity, String action) {
        if (page != activity || action == null) return;
        switch (action) {
            case "check": check(true); break;
            case "download": download(); break;
            case "cancel": cancel(); break;
            case "install": install(true); break;
            case "skip": case "later":
                if (!"available".equals(phase)) return;
                history.dismiss(release.versionCode, "skip".equals(action));
                manual = false;
                publish();
                break;
        }
    }

    private boolean busy() {
        return "checking".equals(phase) || "downloading".equals(phase) || "installing".equals(phase);
    }

    private void show(String next, String note) {
        phase = next;
        message = note;
        publish();
    }

    private void publish() {
        if (page == null) return;
        try {
            boolean available = "available".equals(phase);
            boolean hidden = available && !manual && (!history.fresh() || history.skipped(release.versionCode));
            JSONObject data = new JSONObject().put("current", BuildConfig.VERSION_NAME)
                    .put("phase", hidden ? "idle" : phase).put("message", message)
                    .put("prompt", available && !hidden && !manual && history.mayPrompt(release.versionCode));
            if (release != null && !hidden) {
                data.put("versionCode", release.versionCode).put("versionName", release.versionName)
                        .put("size", release.size).put("received", received).put("releaseNotes", release.releaseNotes);
            }
            page.updateState(data.toString());
        } catch (JSONException ignored) { }
    }

    private void check(boolean requested) {
        if (busy()) {
            if (requested && "checking".equals(phase)) manual = true;
            publish();
            return;
        }
        manual = requested;
        show("checking", null);
        worker.execute(() -> {
            try {
                UpdateRelease next = source.check();
                main.post(() -> checked(next));
            } catch (IOException | RuntimeException e) {
                main.post(() -> checkFailed(e));
            }
        });
    }

    private void checked(UpdateRelease next) {
        history.checked(next);
        release = next;
        received = 0;
        message = null;
        restore();
        File keep = "ready".equals(phase) ? file(next) : null;
        worker.execute(() -> clean(keep));
        publish();
    }

    private void checkFailed(Exception error) {
        history.failed();
        if (manual) show("error", problem(error));
        else {
            restore();
            publish();
        }
    }

    private String problem(Exception error) {
        return error instanceof IOException ? error.getMessage() : "更新失败，请稍后重试";
    }

    private void download() {
        if (!"available".equals(phase)) return;
        history.dismiss(release.versionCode, false);
        int id = ++downloadId;
        UpdateRelease target = release;
        received = 0;
        show("downloading", null);
        worker.execute(() -> fetch(id, target));
    }

    private void fetch(int id, UpdateRelease target) {
        File partial = new File(directory, "download-" + id + ".apk");
        try {
            if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("无法创建下载目录");
            source.download(target, partial, bytes -> main.post(() -> progress(id, bytes)), () -> downloadId != id);
            main.post(() -> complete(id, target, partial));
        } catch (IOException | RuntimeException e) {
            partial.delete();
            main.post(() -> {
                if (downloadId == id) show("error", problem(e));
            });
        }
    }

    private void progress(int id, long bytes) {
        if (downloadId != id) return;
        received = bytes;
        publish();
    }

    private void complete(int id, UpdateRelease target, File partial) {
        if (downloadId != id) {
            partial.delete();
            return;
        }
        if (partial.renameTo(file(target))) show("ready", null);
        else {
            partial.delete();
            show("error", "无法保存安装包，请重新下载");
        }
    }

    private void cancel() {
        if (!"downloading".equals(phase)) return;
        downloadId++;
        received = 0;
        show("available", null);
    }

    private void install(boolean mayRequest) {
        if (!"ready".equals(phase)) return;
        try {
            if (installer.allowed()) {
                UpdateRelease target = release;
                show("installing", "正在复核版本和签名，请稍候");
                worker.execute(() -> prepare(target));
            } else if (mayRequest) {
                awaitingPermission = true;
                installer.requestPermission(page);
            } else show("ready", "未获得安装权限，可稍后继续");
        } catch (RuntimeException e) {
            awaitingPermission = false;
            show("ready", "请在系统设置中允许摸鱼听盘安装应用");
        }
    }

    private void prepare(UpdateRelease target) {
        File apk = file(target);
        try {
            // 在授权、离线等待或稍后安装期间，发布者可能已经撤回了这个版本。
            UpdateRelease current = source.check();
            if (current.versionCode != target.versionCode || !current.sha256.equals(target.sha256)) {
                main.post(() -> checked(current));
                return;
            }
        } catch (IOException | RuntimeException e) {
            main.post(() -> show("error", problem(e)));
            return;
        }
        try {
            source.verify(target, apk);
        } catch (IOException | RuntimeException e) {
            apk.delete();
            main.post(() -> show("error", problem(e)));
            return;
        }
        try {
            int id = installer.stage(apk);
            main.post(() -> commit(id));
        } catch (IOException | RuntimeException e) {
            main.post(() -> show("ready", "无法准备安装，请检查剩余空间后重试"));
        }
    }

    private void commit(int id) {
        try {
            if (page != null && installer.allowed()) {
                installer.commit(id);
                show("installing", "请在系统安装页确认更新");
                main.postDelayed(() -> {
                    if (installer.expired(id)) show("ready", "安装确认超时，可重新尝试");
                }, 5 * 60_000L);
                return;
            }
        } catch (IOException | RuntimeException ignored) { }
        installer.abandon(id);
        show("ready", "未能启动安装，请回到应用后重试");
    }

    void installResult(Intent intent) {
        String error = installer.result(page, intent);
        if (error != null) show("ready", error);
    }
}
