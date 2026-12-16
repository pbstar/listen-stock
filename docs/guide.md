# 摸鱼听盘打包指南

[返回使用指南](../README.md)

## 开发环境

在项目根目录使用 JDK 17 或更高版本、Android SDK Platform 37 和 Build Tools 36.0.0。设置好 `JAVA_HOME` 和 `ANDROID_HOME`。首次构建需要联网下载依赖。

```sh
./gradlew :app:assembleDebug :app:lintDebug
```

调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。页面资源随 APK 打包。调试签名与正式签名不同，请勿用调试包覆盖正式版。

## 首次配置 CNB

1. [pbstar/listen-stock](https://cnb.cool/pbstar/listen-stock) 是独立的**公开分发仓库**。发布脚本会更新这个仓库的首页和 `latest.json`，不要指向源码仓库。默认分支 `main` 需要允许发布者正常快进推送。
2. 在「个人设置 → 访问令牌」创建仅授权该仓库的令牌。需要版本读写 `repo-release:rw` 和代码读写 `repo-code:rw`。在本机终端按提示输入，或由本机凭据工具注入 `CNB_TOKEN`。不要把令牌、签名文件或密码写进 Git、命令参数或聊天。
3. [cnb.properties](../cnb.properties) 已写入目标仓库。脚本与 Gradle 共用这份公开配置，环境变量 `CNB_REPO`、`CNB_HOSTS` 可分别覆盖同名配置。仓库路径省略域名和 `.git`。请勿在此文件存放令牌。
4. 准备 Python 3.9+、Git 2.31+ 和原正式签名文件 `~/.android/listen-stock-release/listen-stock-release.p12`。二维码由 `qrencode` 或 macOS 自带 Core Image 配合 Xcode 命令行工具生成。

在项目根目录执行下面的命令，按提示输入令牌。脚本仅对空仓库创建 `main` 和初始 `README.md`。已有仓库只做结构检查。这一步不会上传 APK。

```sh
./release.sh --init
```

### 先核对下载来源

若允许公开旧正式包，可以用以下命令初始化并探测。它会先验证包名、版本和签名，再把 **0.14 正式包公开上传**到 `probe` 预发布版本，不切换首页、不生成正式更新清单。如果仓库已经初始化，可以直接重复使用。请在首次构建前保留好 `app/build/` 下的历史包。

```sh
./release.sh --init --publish-probe app/build/outputs/apk/release/listen-stock-0.14-release.apk
```

已有可公开的测试附件时，直接用下载链接进行只读探测。下方路径为示例，实际以脚本打印的固定链接或 CNB 的附件入口为准。

```sh
./release.sh --probe 'https://cnb.cool/pbstar/listen-stock/-/releases/download/probe/listen-stock-0.14.apk'
```

该命令匿名读取首页和附件，输出文件大小与 SHA-256，需与本地原文件核对。内置域名为 `cnb.cool` 和 `api.cnb.cool`。如提示未允许的跳转域名，先确认它确属该仓库的附件或原始文件服务，再填入 `cnb.properties` 的 `CNB_HOSTS`。多个完整域名用英文逗号分隔，不填协议、路径或通配符。只需重新执行 `--probe`，无需再次上传。

**完成探测再打包。** 仓库和跳转域名会写入 APK。变更这些配置需要重新出包。首发后如域名发生变化，旧客户端可能需要通过固定首页手动升级。

## 发布正式版

在已提交、工作区干净的源码版本上执行。下面两种方式任选其一，版本号和文案仅为示例。脚本会读取发版记录，自动选取递增的 `versionCode`，不改写源码仓库的版本和 Git 历史。

### 一键发布

```sh
./release.sh 0.15 "新增应用内更新，盘中只显示更新标记"
```

### 先验收再发布同一份包

```sh
./release.sh 0.15 --build-only
./release.sh 0.15 --publish-only "新增应用内更新，盘中只显示更新标记"
```

- `--build-only` 需要联网读取 CNB 版本记录，但不会写入远端。按提示输入签名密码。产物在 `~/Downloads/listen-stock-releases/0.15/`，包括签名 APK 与 `build.json`。
- `--publish-only` 要求源码提交、仓库、域名配置和 APK 与构建记录一致。更新说明按换行分项，最多 100 条、8 KiB。首次尝试发布时生成 `publish.json`，重试请保留原文件并沿用相同说明。
- 完整发布会将 APK 上传至 CNB Release，经匿名回读校验后，在 CNB 的一次提交中更新首页和版本清单。发布者只需分享一次仓库首页或 `~/Downloads/listen-stock-releases/` 下的二维码。

## 复核与撤回

```sh
./release.sh --latest
```

核对公开首页、清单与 APK。遇到上传中断、推送结果未知或缓存未刷新时，先检查线上状态，确认无并发修改后用 `--publish-only` 复核同一版本。不要覆盖已有正式附件或强推分支。

如需撤回，在 CNB 发布仓库用新的提交恢复上个可用版本的 `README.md` 和 `latest.json`，将问题 Release 转为草稿，保留版本记录。若首版没有上一个可用版本，撤下下载入口和清单。已升级的设备需要发布更高版本号的修复包。
