package com.pbstar.listenstock;

import android.content.Context;
import android.os.SystemClock;
import android.os.storage.StorageManager;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;
import org.json.JSONException;

final class UpdateSource {
    private final Context context;

    UpdateSource(Context context) {
        this.context = context.getApplicationContext();
    }

    UpdateRelease check() throws IOException {
        if (BuildConfig.CNB_REPO.isEmpty()) throw new IOException("当前安装包未配置更新地址");
        String url = "https://cnb.cool/" + BuildConfig.CNB_REPO + "/-/git/raw/main/latest.json";
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        new Transfer(64 * 1024, 15_000, ignored -> {}, () -> false).fetch(url, bytes);
        try {
            ByteBuffer data = ByteBuffer.wrap(bytes.toByteArray());
            return UpdateRelease.parse(StandardCharsets.UTF_8.newDecoder().decode(data).toString());
        } catch (IOException | JSONException | RuntimeException e) {
            throw new IOException("版本清单格式错误，请稍后重试");
        }
    }

    void download(UpdateRelease release, File destination, LongConsumer progress, BooleanSupplier cancelled)
            throws IOException {
        Transfer transfer = new Transfer(release.size, 180_000, progress, cancelled);
        boolean complete = false;
        try {
            save(transfer, release, destination);
            transfer.checkActive();
            verify(release, destination);
            transfer.checkActive();
            complete = true;
        } finally {
            if (!complete && destination.exists()) destination.delete();
        }
    }

    private void save(Transfer transfer, UpdateRelease release, File destination) throws IOException {
        if (!hasSpace(release.size)) throw new IOException("可用空间不足，请清理后重试");
        try (OutputStream output = new FileOutputStream(destination)) {
            transfer.fetch(release.apkUrl, output);
        } catch (Failure e) {
            throw e;
        } catch (IOException | SecurityException e) {
            throw new IOException("无法保存安装包，请检查存储空间");
        }
    }

    private boolean hasSpace(long bytes) {
        StorageManager storage = context.getSystemService(StorageManager.class);
        if (storage == null) return true;
        try {
            return storage.getAllocatableBytes(storage.getUuidForPath(context.getCacheDir())) >= bytes;
        } catch (IOException | RuntimeException ignored) {
            // 部分机型没有实现空间查询，此时以实际写入结果为准。
            return true;
        }
    }

    void verify(UpdateRelease release, File file) throws IOException {
        UpdateVerifier.verify(context, release, file);
    }

    // 只把本地定义的错误传到页面，网络库的异常可能包含临时签名地址。
    private static final class Failure extends IOException {
        private static final long serialVersionUID = 1L;
        Failure(String message) { super(message); }
    }

    private static boolean allowed(URI uri) {
        if (!UpdateRelease.secure(uri)) return false;
        String host = uri.getHost();
        if (UpdateRelease.cnbHost(host)) return true;
        for (String candidate : BuildConfig.CNB_HOSTS.split(",")) {
            if (host.equalsIgnoreCase(candidate.trim())) return true;
        }
        return false;
    }

    private static final class Transfer {
        private final long limit, deadline;
        private final LongConsumer progress;
        private final BooleanSupplier cancelled;

        Transfer(long limit, long timeout, LongConsumer progress, BooleanSupplier cancelled) {
            this.limit = limit;
            this.deadline = SystemClock.elapsedRealtime() + timeout;
            this.progress = progress;
            this.cancelled = cancelled;
        }

        private void checkActive() throws Failure {
            if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new Failure("已取消下载");
            if (SystemClock.elapsedRealtime() >= deadline) throw new Failure("更新请求超时，请重试");
        }

        void fetch(String address, OutputStream output) throws Failure {
            try {
                URI uri = URI.create(address);
                for (int hop = 0; hop <= 5; hop++) {
                    checkActive();
                    if (!allowed(uri)) throw new Failure("更新地址异常，已停止请求");
                    uri = request(uri, output);
                    if (uri == null) return;
                }
                throw new Failure("更新地址跳转过多");
            } catch (Failure e) {
                throw e;
            } catch (IOException | RuntimeException e) {
                checkActive();
                throw new Failure("无法连接更新服务，请检查网络后重试");
            }
        }

        private URI request(URI uri, OutputStream output) throws IOException {
            HttpURLConnection http = (HttpURLConnection) uri.toURL().openConnection();
            http.setInstanceFollowRedirects(false);
            http.setUseCaches(false);
            http.setConnectTimeout(5000);
            http.setReadTimeout(8000);
            http.setRequestProperty("Cache-Control", "no-cache");
            http.setRequestProperty("Accept-Encoding", "identity");
            try {
                int code = http.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String location = http.getHeaderField("Location");
                    if (location == null) throw new Failure("更新地址无效");
                    return uri.resolve(location);
                }
                if (code != 200) throw new Failure("更新服务暂不可用（" + code + "）");
                read(http, output);
                return null;
            } finally {
                http.disconnect();
            }
        }

        private void read(HttpURLConnection http, OutputStream output) throws IOException {
            String type = http.getContentType();
            if (type != null && type.toLowerCase(Locale.ROOT).contains("html")) throw new Failure("更新地址返回了网页");
            if (http.getContentLengthLong() > limit) throw new Failure("更新文件大小异常");
            try (InputStream input = http.getInputStream()) {
                byte[] buffer = new byte[32 * 1024];
                long total = 0, nextReport = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    checkActive();
                    total += count;
                    if (total > limit) throw new Failure("更新文件大小异常");
                    write(output, buffer, count);
                    // 小块回包时合并进度，避免每次读取都唤醒前台 WebView。
                    long now = SystemClock.elapsedRealtime();
                    if (now < nextReport && total < limit) continue;
                    nextReport = now + 100;
                    progress.accept(total);
                }
                checkActive();
            }
        }

        private void write(OutputStream output, byte[] buffer, int count) throws Failure {
            try {
                output.write(buffer, 0, count);
            } catch (IOException e) {
                throw new Failure("无法保存安装包，请检查存储空间");
            }
        }
    }
}
