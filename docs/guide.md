# 摸鱼听盘打包指南

[返回使用指南](../README.md)

在项目根目录执行以下命令（macOS / Linux）。准备 JDK 17 或更高版本、Android SDK Platform 37 和 Build Tools 36.0.0，设置好 `JAVA_HOME` 和 `ANDROID_HOME`。首次构建需要联网下载依赖。

## 本地调试

```sh
./gradlew :app:assembleDebug :app:lintDebug
```

调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。页面资源随 APK 一起打包，无需单独构建前端。

## 打正式包

1. 在 [app/build.gradle](../app/build.gradle) 中更新 `versionName`，并将 `versionCode` 加 1。
2. 准备好原正式版的签名文件。**覆盖安装需要沿用原签名**，密钥和密码不要提交到仓库。
3. 如果 `app/build/` 下有需要保留的旧包，先移到其他目录。执行下方命令，按提示输入签名密码。新包保存在 `~/Downloads`。

```sh
(
  set -e
  ./gradlew :app:assembleRelease :app:lintRelease

  tools="$ANDROID_HOME/build-tools/36.0.0"
  out="app/build/outputs/apk/release"
  key="$HOME/.android/listen-stock-release/listen-stock-release.p12"
  version=$(awk -F"'" '/versionName/ {print $2; exit}' app/build.gradle)
  mkdir -p "$HOME/Downloads"
  apk="$HOME/Downloads/listen-stock-${version}-release.apk"

  "$tools/zipalign" -f -p 4 "$out/app-release-unsigned.apk" "$out/aligned.apk"
  "$tools/apksigner" sign --ks "$key" --v4-signing-enabled false --out "$apk" "$out/aligned.apk"
  "$tools/zipalign" -c -p 4 "$apk"
  "$tools/apksigner" verify --verbose --print-certs "$apk"
  "$tools/aapt" dump badging "$apk" | grep '^package:'
  echo "$apk"
)
```

发布前核对包名 `com.pbstar.listenstock`、版本号和签名证书的 SHA-256 指纹。指纹应与上一版一致。只分发最后输出的签名 APK。
