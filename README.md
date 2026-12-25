# Agent Pocket

原生 Android 客户端：把跑在电脑上的 coding agents 装进手机口袋 —— 现在直连 **Codex**（codex app-server，WebSocket），未来接 DSH、Claude、Antigravity 等。

- 包名 `io.github.maxjchuang.agentpocket`，应用名 **Agent Pocket**
- versionName **2.9**，versionCode 11，minSdk 24，targetSdk 34
- Kotlin + Jetpack Compose + Material 3，底部 4 个 tab：首页 / 会话 / 电脑 / 我的

## 设计资料（v2.9）

- 设计标准：可交互原型 [docs/design-compare/prototype.html](docs/design-compare/prototype.html)（浏览器打开）
- 设计交互文档：[docs/design-compare/design-spec-v2.9.md](docs/design-compare/design-spec-v2.9.md)
- 实施落地计划：[docs/design-compare/implementation-plan-v2.9.md](docs/design-compare/implementation-plan-v2.9.md)
- 官方 Codex 手机端调研 / 截图对照 / 索引：[docs/design-compare/README.md](docs/design-compare/README.md)

## 2.9：按设计稿重做（Inbox / 抽屉 / 会话分组 / 终端 / 屏幕）

- **Shell**：顶栏 ≡ 抽屉 + 当前 Agent ⌄ + 搜索；抽屉里选主机（全部主机 / 各台，在线点 + ✓），
  首页/会话是跨主机聚合视图；Agent 切换 sheet 目前只有 Codex。
- **首页 Inbox**：要你处理（等待卡：选项 → 对话草稿；允许一次 / 拒绝）+ 正在跑 + 最近完成 + ＋新会话。
- **会话**：搜索、时间 / 项目 / 工作区分组、最新 / 最早排序、置顶、⋯（置顶、重命名、归档）。
- **对话**：三档审批（允许一次 / 本会话允许 / 始终允许[有 execpolicy amendment 时] + 拒绝）、
  运行中「排队 / 引导 / 停止」、改动卡 → 全屏 Diff（红绿行）。
- **新会话**：主机 → 项目（cwd）→ 一句话 → `thread/start` + `turn/start`。
- **电脑**：只做两件事 —— **终端**（app-server `command/exec` PTY：可输入、Ctrl-C/Tab/↑/Esc、自动滚动）
  和 **屏幕**（本期先拉起已安装的 Moonlight App；内嵌串流 / 触控板 / 横屏全屏还没接）。
  未选主机 → 直接列主机列表；离线 → 占位。
- **我的**：外观（浅/深）、电脑与连接（断开 / 重新连接）、主机状态（只读）、配对新电脑、
  Moonlight/Sunshine、看门狗、偏好、关于/检查更新。
- 设计标准与实施计划见 `docs/design-compare/`；本轮落地记录见
  [docs/design-compare/implementation-status-v2.9.md](docs/design-compare/implementation-status-v2.9.md)。

## 2.2：改名（codex-monitor → Agent Pocket）

- 仓库/目录 `codex-monitor-native` → `agent-pocket`；app 名「Codex 监控」→「Agent Pocket」；
  applicationId/namespace `com.codexmonitor.app` → `io.github.maxjchuang.agentpocket`；
  settings 里 rootProject 也改了。
- **新包名 = 新 App**：装过 2.1 的手机会多一个 Agent Pocket。要让新包沿用旧配置，可以先启动一次新包再退出，然后
  `adb exec-out run-as com.codexmonitor.app cat shared_prefs/codex_monitor.xml > /tmp/p.xml`
  `adb shell "run-as io.github.maxjchuang.agentpocket sh -c 'mkdir -p shared_prefs && cat > shared_prefs/codex_monitor.xml'" < /tmp/p.xml`
  （电脑地址、token、看门狗地址都在里面）。
- 之后的数据层就是 2.1 的直连 codex app-server 那一套，见下文。

## 应用内更新（2.3+）

不用再插线 adb：App 自己去 GitHub Releases 看有没有新版，下载 APK 并拉起系统安装器。

- 启动时静默 `GET https://api.github.com/repos/maxjchuang/agent-pocket/releases/latest`，
  若 tag 版本号比当前 `versionName` 新 → 弹「发现新版本 vX」对话框 →「下载并安装」。
  失败（网络抖动）隔 15s 重试，最多 3 次；`我的` → 关于 →「检查更新」可手动查（会提示「已是最新版本（X）」/错误）。
- 下载：先试 `assets[].url`（api.github.com + `Accept: application/octet-stream`，302 到对象存储），
  不行再退回 `browser_download_url`；存 `filesDir/updates/`，对话框里有进度；
  同版本 APK 已经下完整（size 相等）就复用，不重复下载（授权后重试即时）。
- 安装：`FileProvider`（authority = `${applicationId}.fileprovider`，`res/xml/file_paths.xml` → `files-path updates/`）
  + `ACTION_VIEW` + `application/vnd.android.package-archive`；Manifest 里加了 `REQUEST_INSTALL_PACKAGES`。
  第一次要「安装未知应用」权限：会自动跳到系统设置页，打开开关回来再点一次即可（之后不再需要）。
- 超时：connect 15s / read 60s / call 90s。

### 实测（小米 13）

- **2.3 → 2.4 完整走通**：弹窗「发现新版本 v2.4」→ 点「下载并安装」→ 进度 0→100% → 系统安装器
  「版本 2.3 → 2.4 / 安装来源：Agent Pocket」→ 安装 → 变成 2.4，数据还在、已连接。
  首次触发了「安装未知应用 → 危险提示」授权流程（之后不用）。
- 2.4 → 2.5 时 GitHub 网络抖动（`failed to connect to github.com:443`）连续失败，改用 adb 装 2.5；
  2.5 起加了下载 fallback / 复用已下载的 APK / 超时放宽。
- 2.7 实测启动自动检查：logcat `AgentPocketUpdate: check start manual=false → latest=v2.7 current=2.7`；
  手动检查显示「已是最新版本（2.7）」。注：GitHub API 在刚发 release 的头几十秒可能还返回旧版本，属正常延迟。

## 修复：启动闪退（2.8）

- 现象：一启动就闪退。logcat：`IllegalArgumentException: Key "01a2a25c-…" was already used. If you are using LazyColumn/Row…`。
- 原因：codex app-server 的 `thread/list` 把同一个 thread（「豆包 Base SDK GridView 技术文档」，置顶分组）**返回了两次**；
  `HomeScreen` 的 `items(..., key = { it.id })` / `SessionsScreen` 遇到重复 key 直接抛异常 → 崩溃。
  （不是 App 自己数据错乱，但客户端必须容忍这种重复。）
- 修：`AppServerApi.state()` 里按 thread id 去重（`seenIds`），12 条 → 11 条会话；会话列表恢复正常、不再闪退。
- 真机（小米 13）：2.8 覆盖安装后冷启动正常，首页/会话 tab 都能打开。

## 路线图：多 agent

现在只接了 Codex：`AppServer.kt`（WebSocket JSON-RPC 2.0）+ `AppServerApi.kt`（协议 → 界面模型）。
下一步把「协议/后端」抽成 `AgentBackend` 接口，Codex 是第一个实现，之后：

- Codex：`codex app-server`（ws://…:3199）✅
- DSH、Claude、Antigravity：待接（各写一个 adapter）

---

## 2.1：直连 codex app-server（淘汰 SQLite 桥）

用 Kotlin + Jetpack Compose + Material 3 重写的 Codex 监控 App。
不再用 WebView 装 DSH 插件页面；**2.1 起数据直连电脑上的 `codex app-server`（官方 App Server 协议，WebSocket）**。

- 包名 `com.codexmonitor.app`（和 1.0 同包名同 debug 签名，可直接覆盖安装，SharedPreferences 保留）
- versionName **2.1**，versionCode 3，minSdk 24，targetSdk 34
- 界面：底部 4 个 tab —— **首页 / 会话 / 电脑 / 我的**

## 2.1：直连 codex app-server（淘汰 SQLite 桥）

手机端不再调用 `codex_ctl.py app` 的 `/codex-monitor/*` HTTP 接口（那套读 `~/.codex/*.sqlite` 猜状态），
改说官方 **Codex App Server 协议**：WebSocket + JSON-RPC 2.0。

### 电脑端

- launchd `local.codexmonitor.appserver`（KeepAlive）常驻：
  `codex app-server --listen ws://0.0.0.0:3199 --ws-auth capability-token --ws-token-file ~/.codex-monitor/app-token`
  （口令沿用 app-token；`/healthz` `/readyz` 返回 200）。
- `local.codexmonitor.app`（`codex_ctl.py app`，3082）已 `launchctl bootout`，plist 改名 `.disabled`。
  `codex_ctl.py` 本身仍留给 DSH 插件 / CLI。
- 看门狗 `sunshine-watch.sh` 的 Codex 分支改成探 `http://127.0.0.1:3199/healthz`。
- Mac 上报给 devbox 的端口改成 `codex: 3199`（原来 3082）。

### 手机端（`AppServerApi.kt` / `AppServer.kt`）

- `Server.base` 变成 `ws://<ip>:3199`；旧版存的 `http://…:3082` 升级后自动改写成 `ws://…:3199`（token 不变）。
- 一条 OkHttp WebSocket 长连接：握手带 `Authorization: Bearer <token>` → `initialize(clientInfo)` →
  `initialized` → 正常 JSON-RPC；断线后下一次调用自动重连。
- `thread/list`（limit 60, archived=false）→ 会话列表；每条再 `thread/turns/list`（limit 1）看最后一轮状态：
  `active` + `activeFlags`（waitingOnUserInput / waitingOnApproval）→ 等你回答；`active` → 正在跑；
  否则按最后一轮 `turn.status`：inProgress→running、completed→done、failed→failed、interrupted→stopped、无→idle。
  `pinned = thread.section != null`；`project = cwd` 最后一段；`question/lastAction` 来自最后一轮的 items。
- `thread/read` + `thread/turns/list`（limit 6, desc, itemsView full）→ 会话详情 transcript：
  userMessage → 用户气泡；agentMessage → Markdown（`questions` → 选项 chips）；其余
  commandExecution / mcpToolCall / webSearch / reasoning / fileChange / imageView / plan … → 折叠过程块；
  `nextCursor` 当「加载更早的消息」的游标。
- `turn/start`（先 `thread/resume`）→ 发消息；`model/list` → 模型目录；`thread/resume` 同时让 app-server 接管该会话。
- 顶栏芯片、状态点、排序、搜索、筛选、置顶分组都沿用原来的 UI 模型。

### 继续迁移（第二轮，2.1 修订）

- **token 用量统计回来了**：`AppServer` 监听 `thread/tokenUsage/updated` 通知（threadId → tokenUsage），
  `status()` 第一次看到某线程时 `thread/resume` 一次（60s 限频）把线程载入，之后通知就到；
  底部统计行显示 `548K tok · 上下文 6% · 缓存命中 85%`
  （tokensUsed = total.totalTokens；上下文 = last.totalTokens / modelContextWindow；缓存 = cachedInputTokens / inputTokens）。
  app-server 没给总轮次/步数，所以「N 轮 M 步」不显示了（UI 里 turns/steps=0 就跳过）。
- **server→client 请求开始处理**（`AppServer.serverRequests` 是 Compose 的 SnapshotStateList）：
  - `item/tool/requestUserInput` → 聊天页输入框上方出现「提问卡片」（header、question、选项按钮），
    点选项或直接在输入框里打字回车即可作答 `{answers:{questionId:{answers:[text]}}}`（有 pending 提问时 send() 走回答而不是 turn/start）；
  - `item/commandExecution/requestApproval` / `item/fileChange/requestApproval` → 卡片显示命令/原因 + 「允许 / 拒绝」
    （decision = accept / decline）；
  - 其它（permissions / elicitation / tool call…）仍回 `-32601`。
  - 当前 Mac 的 `approval_policy = "never"`，审批请求实际不会出现；`request_user_input` 工具只在 Plan mode 可用，
    目前 App 还不能切 Plan mode，所以这两张卡片尚未在真机上被真实请求触发过（代码已编译进 APK）。
- 会话列表是 app-server 的 `thread/list`：现在 9 个（7 置顶 + 2 个 new-chat），比旧 SQLite 桥的 20 个少
  （旧桥是读 state_5.sqlite 前 20 条，把子 agent 线程也算了进去）。
- 轮询仍保留作兜底（5s / 2.5s）；实时性靠通知（见下两节）。

### 通知驱动刷新（第三轮）

- `AppServer.eventTick`（Compose `mutableIntStateOf`）：收到 `turn/started`、`turn/completed`、`thread/status/changed`、
  `thread/name/updated`、`thread/archived|unarchived|created|deleted|started` 通知时 +1。
- 列表：`CodexApp` 的轮询 `LaunchedEffect` 以 `eventTick` 为 key —— 事件一来立刻重拉一次 `thread/list`，
  之后照旧 5s 兜底。
- 聊天页：`ChatScreen` 的 `LaunchedEffect(threadId, tick, eventTick)` 同理，2.5s 轮询作兜底。
  `item/*` 的 delta（流式文字）不触发，太频繁；`thread/tokenUsage/updated` 只写缓存不触发刷新。
- 顺手修了发送后的滚动：`firstLoadDone` 记「首屏已滚到底」，`wantBottom` 表示「自己刚发的消息」——
  只有这两种情况或本来就在底部才自动滚到底，翻看旧消息时不会被通知触发的刷新拽走。
- 真机：发 `Reply with just: OK notify test` → 回复 `OK notify test`；再发 `OK scroll test` → 回复出现且视图自动滚到新消息。

### 流式回复（第四轮）

- `AppServer.streaming`（Compose SnapshotStateMap，key `threadId|itemId`）累加 `item/agentMessage/delta` 的 `delta`；
  `item/started`（agentMessage）→ putIfAbsent；`item/completed`（agentMessage）→ 移除草稿 + `eventTick++`；
  `turn/completed` → 清空该线程的草稿。
- `ChatScreen`：把 streaming 文本合成成一条临时的 agent 条目（如果 entries 里已有同文本或前缀就不重复），
  `LaunchedEffect(streamingText.length)` 每次增长都 `scrollToItem` 到它——流式时跟着滚。
- 又修了发送后的滚动：`send()` 成功后再 `wantBottom = true`（API 返回前轮询可能已把它消费掉）。
- 实测（logcat `CodexStream`）：app 收到 46–50 个 delta、累计 575 字符，随后 `agentMessage completed`；
  但 app-server 的 delta 实际集中在最后约 0.1–0.5s 一次吐出来（probe：turn 共 9.3s，第一个 delta 在 8.8s），
  所以肉眼看到的是「快速闪现」，不是逐字显示。

### 2.1 真机验证（2025-12-24，小米 13）

- 覆盖安装 2.1：旧 `http://192.168.31.45:3082` 自动迁移成 `ws://192.168.31.45:3199`，首页「已连接」。
- 会话页：9 个 · 0 运行中 · 0 等你，置顶 7；打开「总结富文本与 Markdown 转换工作」→ 轮次、用户气泡、
  用时块、Markdown 都正常。
- 在「回复用户问候」发 `Reply with just: OK direct appserver test` → 状态变「正在跑」→ 收到
  `OK direct appserver test` → 「已完成」。
- `kill -9` app-server → launchd 秒起新进程（pid 变），App 下一次轮询自动重连，「已连接」。

## 交互（对应 docs/mobile-native-design.md 的 P0/P1）

- **首页 Inbox**：`要你处理`（问题 + Codex 给的选项 chips，点一下填进输入框）/ `正在跑` / `最近完成`
- **会话**：搜索、筛选 chips（全部 / 等你 / 运行中 / 已完成）、按项目分组或按最近
- **会话详情**：对话流（用户气泡、Codex Markdown：标题/列表/代码块/表格/链接/引用）；
  `work` 过程块默认折叠（"用时 X 秒 / N 步过程"），点开看命令与阶段说明；文件改动汇总卡片；
  "加载更早的消息"；输入框 + 模型/推理强度选择（bottom sheet，来自 `/codex-monitor/models`）；
  有提问时输入框上方出现选项 chips；发送成功/失败 Snackbar；底部显示轮次/步数/token/上下文。
- **电脑**：当前电脑连接状态、打开 Moonlight（`com.limelight`）、打开 Sunshine 管理页
- **我的**：电脑列表（切换 / 删除）、添加电脑（扫码 / 粘贴地址）、关于

## 连接

- 扫码：复用旧版的 `ScanActivity`（ZXing），扫电脑打印的二维码（`http://<ip>:3082/?token=…`）。
- 手动：粘贴同样的地址。
- 口令通过 `Authorization: Bearer <token>` 发送（服务端独立模式支持），不依赖 WebView cookie。
- 首次打开会从旧版 WebView App 的 SharedPreferences（`last_url`）迁移上次的电脑地址。
- 电脑 IP 变了（家里/公司切换）就重新扫一次电脑上新打印的二维码。

## 构建

```bash
cd codex-monitor-native
export JAVA_HOME=/opt/homebrew/opt/openjdk@17; export PATH="$JAVA_HOME/bin:$PATH"
# Gradle 8.11.1（~/.gradle/wrapper/dists 里已有）+ AGP 8.9.3 + Kotlin 2.1.21 + Compose BOM 2025.06.01
~/.gradle/wrapper/dists/gradle-8.11.1-bin/*/gradle-8.11.1/bin/gradle :app:assembleDebug
cp app/build/outputs/apk/debug/app-debug.apk codex-monitor-2.1.apk
```

依赖：`app/libs/zx.jar`（旧工程里编译好的 ZXing 类）、Compose BOM、material3、material-icons-extended、
activity-compose 1.10.1、lifecycle-runtime-compose 2.8.7、core-ktx 1.15.0、okhttp 4.12.0（WebSocket）。
`local.properties` 里写 `sdk.dir=/Users/bytedance/Library/Android/sdk`。

## 真机验证（2025-12-23，小米 13 / 2211133C，Android 16，ADB）

- 覆盖安装 1.0 → 2.0 成功；启动后从旧 prefs 的 `last_url` 迁移了旧电脑（IP 已过期，显示"未连接" + 错误条）。
- 「我的 → 添加电脑」粘贴新地址 `http://192.168.31.45:3082/?token=…` → 连接成功，首页显示
  "没有要你处理的…" + 最近完成列表；状态灯 已连接。
- 会话 tab：20 个会话、置顶分组、搜索框、筛选 chips、计数都正常；点开一个会话进入详情。
- 会话详情：Markdown 渲染（标题/列表/代码块/行内代码/链接/表格/引用）、用户气泡、状态 chip、
  模型 chip 打开底部模型选择器（12 个模型）；模型目录加载后 chip 显示 "GPT 6.2 Sol / 中"。
- **发送验证**：在 "回复用户问候" 会话里发 "Reply with just: OK (codex monitor 2.0 send test)"
  → 气泡出现、状态变 "正在跑"、草稿清空；几秒后 Codex 回复 "OK (codex monitor 2.0 send test)"，
  状态回 "已完成"，统计更新（2 轮 2 步 · 129K tok · 上下文 3%）。
- 修了三个联调发现的小问题：切换电脑时旧请求的迟到错误会盖掉新电脑（已加 server 校验 + 重置 busy）、
  「添加电脑」子页系统返回键直接退出 App（已加 BackHandler）、模型 chip 一开始只显示 id（已提前拉目录）。

## 修复：「打开 Moonlight」没反应（2.0 修订）

- 原因：Android 11+ 的包可见性。清单里没有 `<queries><package android:name="com.limelight"/></queries>`，
  `getLaunchIntentForPackage("com.limelight")` 返回 null → App 以为没装，弹 "没装 Moonlight" 并跳去浏览器搜。
- 修复：清单加 `<queries>` 声明；启动 intent 再加一个显式 `com.limelight/.PcView` 兜底；失败时开 Play 商店网页。
- 另外小米 HyperOS 第一次跨应用启动会弹「启动应用 — Codex 监控 想要打开 Moonlight，是否允许？」，
  选「始终允许」后不再弹。真机上已选，之后点按钮直接进 Moonlight。

## 网络变化后 Moonlight 连不上（已修）

- 现象：切网络后 Moonlight 点主机没反应。查下来 Sunshine 进程还在，但没在监听 47990 —— 它卡在
  启动的编码器探测里（`sample` 栈：`video::validate_config → av_display_t::dummy_img` 等帧的 semaphore）。
  `brew services restart` 第一次也没起来，强制 `pkill -9` 后再启动就好了。
- 修完后 Moonlight 直接能连（主机条目按名字 `KM61XPGFV6` 解析，不依赖旧 IP），串流正常。
- 加了看门狗：`~/Library/LaunchAgents/local.codexmonitor.sunshine-watch.plist`（每 60 秒跑一次
  `~/.config/sunshine/sunshine-watch.sh`，日志 `~/.config/sunshine/watchdog.log`）：
  - 用 HTTP 探活，不只看端口：`GET http://127.0.0.1:3082/codex-monitor/ping` 要含 `codex-monitor`，
    `GET https://127.0.0.1:47990/` 要返回 401/200；
  - 3082 挂了 → `launchctl kickstart -k gui/<uid>/local.codexmonitor.app`；
  - 47990 挂了 → `pkill -9` Sunshine 再 `launchctl kickstart -k gui/<uid>/sh.brew.sunshine`；
  - 故障演练过：kill 掉 Sunshine 后，下一次看门狗（≤60s）自动拉起，日志会写一行
    `sunshine (47990) not responding (http=000) -> restart`，端口恢复监听、Web UI 回到 401。
  脚本放 `~/.config/sunshine/`（放 Documents 里 launchd 的 zsh 读不到，TCC 限制）；工程里同步一份在
  `scripts/sunshine-watch.sh`。

## 还没做（下一步）

- 系统通知（前台服务轮询 / SSE 推送）、动态快捷方式、分享
- 语音按钮（现在用系统输入法语音）、相册/拍照附件（upload 接口已留）
- 平板双栏、主题设置页
- 消息里的图片（transcript images 是 data URL，还没加图片加载库）

## 地址看门狗（devbox，固定 IP 10.37.79.129:3090）

目标：公司内网里 Mac 的内网 IP 会变，但 devbox 的 IP 固定；让 devbox 当「Mac 现在在哪」的公告板。
手机上的 Codex 监控连不上 Mac 时自动来这里查最新地址，也可以手动查 / 改。

**devbox**：`~/codex-monitor-watchdog/server.py`，systemd user service `codex-monitor-watchdog`
（enabled、Restart=always，监听 0.0.0.0:3090）。状态 `~/codex-monitor-watchdog/state.json`，
口令 `~/codex-monitor-watchdog/token`（= Mac 的 `~/.codex-monitor/app-token`）。

| 接口 | 用途 |
|---|---|
| `GET /ping` | 健康检查（免鉴权） |
| `POST /report` | Mac 上报：`{name, ip, hostname, ports:{codex,sunshine}}` |
| `GET /lookup?name=mac` | 手机查询：`{ip, updatedAt, ageSec, ports, source}` |
| `POST /update` | 手机手动改：`{name, ip}` → source=phone |
| `GET /list` | 所有记录 |

除 /ping 外都要 `Authorization: Bearer <token>`。

**Mac 上报**：`~/.config/codex-monitor/watchdog-report.sh` + LaunchAgent `local.codexmonitor.report`
（每 60 秒：`ipconfig getifaddr en0` → POST /report，端口 codex 3082 / sunshine 47990）。
配置 `~/.config/codex-monitor/watchdog.conf`（url / name）。

**手机 App**（2.0 的「电脑」tab「地址看门狗（devbox）」卡片，默认 `http://10.37.79.129:3090`）：
- 「查询 Mac 地址」→ /lookup，若 IP 与当前不同就切过去；
- 「更新 IP…」→ /update 后切到那个地址；
- 「改看门狗地址」；查询结果旁有「复制 IP」（Moonlight 主机地址连不上时用它重新添加/更新）；
- **自动恢复**：连不上 Mac（网络层失败，非 401/500）时，每 30 秒最多查一次看门狗，IP 变了自动切换并重连。

**家里 Wi-Fi**：Mac 的 MAC 已绑定固定 IP（192.168.31.45），直接用；家里手机连不上 devbox 不影响
（看门狗请求失败会被静默忽略）。

### 真机验证（2025-12-23）

- devbox `/ping` ok；/report、/lookup、/update 通，未鉴权 401。
- Mac reporter：lookup 的 updatedAt 每分钟刷新，source=mac。
- 手机（在家，借临时 SSH 隧道连到 devbox 测）：查询 → “192.168.31.45 · 刚刚上报 · Mac 报的”；
  「更新 IP…」填 192.168.31.99 → App 切到 192.168.31.99:3082 显示未连接、devbox source=phone；
  再让 Mac 上报真实 IP → 约 30 秒后 App 自动查看看门狗 → 切回 192.168.31.45:3082 → 已连接。
  测完把 App 里的看门狗地址改回 `http://10.37.79.129:3090`、关掉隧道。
- Moonlight 自身按主机名（mDNS）`KM61XPGFV6` 找 Mac，换 IP 后仍能连；Sunshine 挂死由
  `local.codexmonitor.sunshine-watch` 每分钟重启。若某网络下 mDNS 不通，用卡片里的「复制 IP」在
  Moonlight 里重新添加主机（+ → 填 IP；同一台 Mac 证书相同，配对按证书/uuid 关联）。
