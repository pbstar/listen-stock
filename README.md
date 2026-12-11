# 摸鱼听盘 · 基础架构

Android 外壳（WebView）+ 本地页面 + JS 桥接 + 系统 TTS + 前台服务的最小骨架。页面只演示两件事：播报一句话、启停后台服务。具体业务按文末方式接入。

## 构建

用 Android Studio 打开仓库根目录，或使用 JDK 17 及以上、Android SDK Platform 36、Build Tools 36.0.0 和仓库自带的 Gradle Wrapper。命令行构建前将 `ANDROID_HOME` 指向 SDK 目录。

```sh
./gradlew :app:assembleDebug :app:lintDebug
```

调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。原型面向 Android 9 及以上，页面依赖支持 ES 模块的 Android System WebView。

## 结构

| 位置 | 职责 |
| --- | --- |
| `MainActivity.java` | WebView 容器、随包资源加载、JS 桥接、通知权限 |
| `SpeechOutput.java` | 系统 TTS 封装：音频焦点、逐句完成/失败/中断回调 |
| `ListenService.java` | 前台服务封装：常驻通知、15 秒周期任务、配置同步、状态广播 |
| `assets/index.html`、`app.js` | 最小示例页面：语音按钮和后台开关 |
| `assets/port.js` | 页面调用 Java 的通用通道 |
| `assets/style.css` | 示例样式 |

## 桥接接口

页面通过 `port.js` 的 `call` 调用 `AndroidPort` 方法：每次调用带一个 id，Java 用 `window.portResult(id, value)` 回传结果。

| JS 调用 | Java 方法 | 说明 |
| --- | --- | --- |
| `speech.speak(text, created)` | `speak` | 交给系统 TTS，返回 `done` / `error` / `unavailable` / `interrupted` |
| `speech.stop()` | `stop` | 停止当前播报 |
| `background.start(config)` | `backgroundStart` | 启动前台服务，`config` 为任意 JSON 字符串 |
| `background.stop()` | `backgroundStop` | 停止服务 |
| `background.sync(config)` | `backgroundSync` | 更新服务配置 |
| `background.state()` | `backgroundState` | 读取最近一次状态，服务未运行返回 `null` |

Java 回调页面：

- `window.portResult(id, value)`：桥接调用结果。
- `window.portState(json)`：服务状态 `{running, ticks, time, status, config}`。
- `window.portInterrupt(reason)`：音频焦点丢失或耳机断开。
- `window.portVisibility(visible)`：页面前后台切换；转入后台时页面应停播。

## 前台服务

`ListenService` 声明为 `dataSync` 类型，`startForeground` 后每 15 秒推进一次周期任务并广播状态，配置和状态存 SharedPreferences。通知常驻，点「停止」结束服务。Android 15 起 `dataSync` 类型每天最多运行 6 小时；Doze 和部分国产系统的后台管理仍可能延迟或中断任务，需要时把应用加入电池优化白名单。

## 语音

使用系统中文 TTS，音色、是否需要联网和准确度取决于设备安装的引擎。播放前申请瞬时音频焦点，逐句回调完成、失败、不可用或中断；音频焦点丢失或耳机断开时停止播报。

## 接入业务

- 行情等网络请求：在页面模块或 Java 侧新增数据源，保持「原始数据 → 统一状态 → 渲染/播报」的分层。
- 后台任务：在 `ListenService` 的周期任务中替换示例计数逻辑；需要后台播报时，在服务内创建 `SpeechOutput`。
- 新增桥接方法：在 `MainActivity.Bridge` 中加 `@JavascriptInterface` 方法，并在 `port.js` 中加对应封装。
