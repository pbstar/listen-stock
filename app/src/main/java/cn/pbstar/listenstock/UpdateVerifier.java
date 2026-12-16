package cn.pbstar.listenstock;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

final class UpdateVerifier {
    private static void digest(UpdateRelease release, File file) throws IOException {
        if (!file.isFile() || file.length() != release.size) throw new IOException("安装包不完整，请重新下载");
        String actual;
        try (FileInputStream input = new FileInputStream(file)) {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[32 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) sha.update(buffer, 0, count);
            actual = hex(sha.digest());
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new IOException("无法校验安装包，请重新下载");
        }
        if (!actual.equals(release.sha256)) throw new IOException("安装包校验失败，请重新下载");
    }

    private static String hex(byte[] digest) {
        StringBuilder result = new StringBuilder(64);
        for (byte value : digest) {
            result.append(Character.forDigit((value & 255) >>> 4, 16));
            result.append(Character.forDigit(value & 15, 16));
        }
        return result.toString();
    }

    static void verify(Context context, UpdateRelease release, File file) throws IOException {
        digest(release, file);
        PackageManager manager = context.getPackageManager();
        PackageManager.PackageInfoFlags flags = PackageManager.PackageInfoFlags.of(
                PackageManager.GET_SIGNING_CERTIFICATES);
        try {
            PackageInfo current = manager.getPackageInfo(context.getPackageName(), flags);
            PackageInfo archive = manager.getPackageArchiveInfo(file.getAbsolutePath(), flags);
            if (archive == null || !current.packageName.equals(archive.packageName)) {
                throw new IOException("安装包不属于摸鱼听盘");
            }
            if (archive.getLongVersionCode() != release.versionCode || !release.versionName.equals(archive.versionName)
                    || archive.applicationInfo == null || archive.applicationInfo.minSdkVersion != release.minSdk
                    || archive.getLongVersionCode() <= current.getLongVersionCode()) {
                throw new IOException("安装包版本异常，请重新检查更新");
            }
            if (!sameSigners(current, archive)) throw new IOException("安装包签名不一致，已停止安装");
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            throw new IOException("无法读取安装包信息，请重新下载");
        }
    }

    // 当前版本仅支持原签名覆盖安装，证书轮换需要单独的迁移方案。
    private static boolean sameSigners(PackageInfo current, PackageInfo archive) {
        if (current.signingInfo == null || archive.signingInfo == null) return false;
        Signature[] installed = current.signingInfo.getApkContentsSigners();
        Signature[] incoming = archive.signingInfo.getApkContentsSigners();
        return installed != null && installed.length > 0 && Arrays.equals(installed, incoming);
    }
}
