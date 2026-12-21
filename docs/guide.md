# 摸鱼听盘构建与发版

[返回使用指南](../README.md)

以下命令均在项目根目录执行。应用包名为 `cn.pbstar.listenstock`，最低支持 Android 13（API 33），详见 [Gradle 配置](../app/build.gradle)。

## 本地构建

安装 JDK 17+、Android SDK Platform 37 和 Build Tools 36.0.0，设置 `JAVA_HOME` 和 `ANDROID_HOME`。首次构建需联网下载依赖。

```sh
./gradlew :app:assembleDebug :app:lintDebug
```

调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。默认版本为 `dev`，未配置正式版更新地址。调试签名不同，无法覆盖安装正式版。

## 离线测试

需要 Python 3.9+、JDK 和二维码工具。macOS 可用 Xcode 命令行工具，其他系统可用 `qrencode` 生成二维码，建议同时安装 `zbarimg` 解码。

```sh
python3 -B -m unittest discover -s tests -v
```

测试使用本地样例，不启动应用或访问发布仓库。维护板块时，请同步修改 [market.json](../app/src/main/assets/market.json) 的 `sectors` 和摸鱼看盘的 `src/sectors.json`。若存在同级仓库 `../watch-stock`，测试会比对板块顺序、名称、ETF 和美股代表股。

## 发布正式版

除上述工具外，还需 Git 2.31+、正式签名文件和发布权限。先提交源码，确保工作区干净。令牌、签名文件和密码请勿提交到 Git。

[发版脚本](../release.sh) 自动递增 `versionCode`。版本名使用未发布过的点分数字。更新说明按换行分项，最多 100 条、8 KiB。应用内可查看更新说明，下载页只展示安装信息。

```sh
printf "新版本号 > "
read -r VERSION
printf "每行输入一条更新说明，末行回车后按 Ctrl+D 结束\n"
NOTES=$(cat)
```

选择一种发布方式。

**一键发布**

```sh
./release.sh "$VERSION" "$NOTES"
```

**先验收再发布**

```sh
./release.sh "$VERSION" --build-only
# 验收签名 APK 后再执行下一行
./release.sh "$VERSION" --publish-only "$NOTES"
```

- `--build-only` 联网读取版本记录，将签名 APK 和 `build.json` 保存到 `~/Downloads/listen-stock-releases/<版本号>/`，不上传。
- `--publish-only` 复用验收包，核对源码提交、分发配置、签名和摘要。重试时保留 `publish.json` 并沿用原更新说明。

## 复核与撤回

```sh
./release.sh --latest
```

发布中断时，先用此命令核对下载页、版本清单、二维码和 APK，再决定是否用 `--publish-only` 重试。

[项目首页](../README.md)的二维码指向固定下载页，适合长期分享。下载页内的二维码直达对应版本的 APK，随版本更新。

撤回时，恢复上一版下载页、二维码和版本清单，再撤下问题版本。已升级的设备需要更高版本号的修复包。
