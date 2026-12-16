# 摸鱼听盘打包指南

[返回使用指南](../README.md)

## 开发环境

在项目根目录使用 JDK 17 或更高版本、Android SDK Platform 37 和 Build Tools 36.0.0。设置好 `JAVA_HOME` 和 `ANDROID_HOME`。首次构建需要联网下载依赖。

```sh
./gradlew :app:assembleDebug :app:lintDebug
```

应用最低支持 Android 13（API 33）。默认本地构建显示为 `dev`，不自动检查正式版更新。调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。页面资源随 APK 打包。调试签名与正式签名不同，请勿用调试包覆盖正式版。

[Gradle 配置](../app/build.gradle) 中的 `applicationId`、`namespace` 和 Java 包名统一为 `cn.pbstar.listenstock`。

### 离线回归测试

准备好 JDK、Python 和下文的二维码工具后，在项目根目录运行以下命令。测试使用本地样例，不启动应用或访问发布仓库。

```sh
python3 -B -m unittest discover -s tests
```

维护板块时，同步修改 [market.json](../app/src/main/assets/market.json) 的 `sectors` 和摸鱼看盘的 `src/sectors.json`。两个仓库放在同一目录下时，运行 `python3 -B -m unittest discover -s tests -k sector -v` 即可核对板块顺序、名称、ETF 和美股代表股。单独检出听盘时会跳过跨仓库比对。

## 发布正式版

发布者需要 Python 3.9+、Git 2.31+、正式签名文件和发布权限。生成和校验二维码可用 `qrencode` 或 macOS 的 Xcode 命令行工具。跨环境复核时，非 macOS 系统建议配合 `zbarimg` 解码。请勿将令牌、签名文件或密码提交到 Git。

确认源码已提交且工作区干净后，在项目根目录执行 [release.sh](../release.sh)。脚本会自动递增 `versionCode`。先输入未使用的点分数字版本号和更新说明，再任选一种发布方式。

```sh
printf "新版本号 > "
read -r VERSION
printf "更新说明 > "
read -r NOTES
```

### 一键发布

```sh
./release.sh "$VERSION" "$NOTES"
```

### 先验收再发布

```sh
./release.sh "$VERSION" --build-only
./release.sh "$VERSION" --publish-only "$NOTES"
```

- `--build-only` 联网读取版本记录，在本机生成签名 APK 和 `build.json`，保存到 `~/Downloads/listen-stock-releases/<版本号>/`，不上传安装包。
- `--publish-only` 复用已验收的签名包。源码提交、分发配置和 APK 必须与构建记录一致。重试时请保留 `publish.json` 并沿用原更新说明。
- 更新说明按换行分项，最多 100 条、8 KiB。用户可在应用内查看，下载页只提供安装信息。

## 复核下载入口

```sh
./release.sh --latest
```

该命令会核对下载页、版本清单、二维码指向和 APK 校验值。发布中断时先复核线上状态，再决定是否使用 `--publish-only` 重试同一版本。

[项目首页](../README.md)的二维码指向固定下载页，适合长期分享。下载页内的二维码直接下载对应版本的 APK，发布新版时自动替换。

如需撤回，请恢复上一版下载页、二维码和版本清单，并撤下有问题的版本。已安装该版本的设备需要发布更高版本号的修复包。
