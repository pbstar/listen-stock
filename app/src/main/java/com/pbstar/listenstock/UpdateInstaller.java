package com.pbstar.listenstock;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;

final class UpdateInstaller {
    private final Context context;
    private final PackageInstaller installer;
    private int active = -1;

    UpdateInstaller(Context context) {
        this.context = context;
        installer = context.getPackageManager().getPackageInstaller();
    }

    boolean allowed() {
        return context.getPackageManager().canRequestPackageInstalls();
    }

    void requestPermission(Activity activity) {
        Uri app = Uri.fromParts("package", context.getPackageName(), null);
        activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, app));
    }

    // 仅在工作线程写入已验证的私有文件，避免向外部应用暴露下载目录。
    int stage(File apk) throws IOException {
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(context.getPackageName());
        params.setSize(apk.length());
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
        }
        int id = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(id);
             FileInputStream input = new FileInputStream(apk);
             OutputStream stream = session.openWrite("base.apk", 0, apk.length())) {
            byte[] buffer = new byte[32768];
            int count;
            while ((count = input.read(buffer)) != -1) stream.write(buffer, 0, count);
            session.fsync(stream);
            return id;
        } catch (IOException | RuntimeException e) {
            abandon(id);
            throw e;
        }
    }

    void commit(int id) throws IOException {
        Intent result = new Intent(context, Result.class);
        // 系统须填入安装状态和用户确认 Intent，回调仅发送给本应用的非导出组件。
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
        PendingIntent callback = PendingIntent.getBroadcast(context, id, result, flags);
        try (PackageInstaller.Session session = installer.openSession(id)) {
            active = id;
            session.commit(callback.getIntentSender());
        }
    }

    void abandon(int id) {
        if (id == active) active = -1;
        try {
            installer.abandonSession(id);
        } catch (RuntimeException ignored) {
            // 系统可能已关闭本次会话。
        }
    }

    // 厂商安装界面可能被关闭而不回调，用户回到应用后仍能重试。
    boolean expired(int id) {
        if (active != id) return false;
        abandon(id);
        return true;
    }

    String result(Activity activity, Intent result) {
        int id = result.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1);
        if (id < 0 || id != active) return null;
        int status = result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            return confirm(activity, id, result);
        }
        active = -1;
        switch (status) {
            case PackageInstaller.STATUS_SUCCESS: return null;
            case PackageInstaller.STATUS_FAILURE_ABORTED: return "已取消安装";
            case PackageInstaller.STATUS_FAILURE_STORAGE: return "存储空间不足，清理后再试";
            case PackageInstaller.STATUS_FAILURE_BLOCKED: return "系统阻止了安装，请检查安装权限";
            case PackageInstaller.STATUS_FAILURE_CONFLICT: return "安装包与现有应用冲突，请保留原应用";
            default: return "系统未完成安装，请稍后重试";
        }
    }

    private String confirm(Activity activity, int id, Intent result) {
        try {
            Intent prompt = result.getParcelableExtra(Intent.EXTRA_INTENT);
            if (activity != null && prompt != null) {
                activity.startActivity(prompt);
                return null;
            }
        } catch (RuntimeException ignored) {
            // 部分系统可能没有可用的安装确认页。
        }
        abandon(id);
        return "未能打开系统安装页，请返回应用继续安装";
    }

    public static final class Result extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            ((ListenApp) context.getApplicationContext()).updater.installResult(intent);
        }
    }
}
