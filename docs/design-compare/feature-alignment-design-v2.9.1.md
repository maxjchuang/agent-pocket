# Agent Pocket v2.9.1 功能补齐设计方案（功能缺口对齐）

- 状态：**方案稿，待确认后实施**
- 日期：2026-12-25
- 背景：v2.9 的视觉对齐已完成（`visual-parity-v2.9.md`，12 组并排对比），但仍有 3 个**功能缺口**没有对齐原型：
  1. **屏幕**：只有 idle 卡；live 串流 / 触控板 / 直接触控 / 横屏全屏都没做（当前点「开始串流」只是叫起外部 Moonlight——**而且手机现在根本没装 Moonlight**：`pm list packages` 无 `com.limelight`；Mac 上 Sunshine 在 47990 正常监听）。
  2. **计划模式**：对话与新建页缺「计划」chip + `planhint` + placeholder 切换。
  3. **多 Agent**：只有 Codex 是真的；Claude Code / Gemini CLI 是灰色「即将接入」。
- 另有 5 组「小对齐」：主机别名、Codex 版本/延迟、主机 OS、过程用时、底部 tabbar / 对话 ⋯ 菜单。
- 已确认的宿主机事实（用于选型）：
  - `claude` 2.1.90 已装；`@zed-industries/claude-code-acp` npm 0.16.2 可获取；
  - `gemini` CLI **未安装**，npm 上 `@google/gemini-cli` 0.74.1 可获取；
  - macOS `screencapture -x` 可截屏（~1MB PNG）；
  - Android SDK 里**没有 NDK**（只有 build-tools/platform-tools/platforms）；手机未装 Moonlight。
- 设计标准不改：`prototype.html` + `design-spec-v2.9.md` 仍是标准；本文件只给「怎么补齐」。

---

## 0. 缺口 → 方案速览

| 编号 | 缺口 | 推荐方案 | 估算 | 依赖/风险 |
|---|---|---|---|---|
| F1 | 屏幕 live + 触控板/直接触控/全屏 | 内嵌 Moonlight 串流核心（方案 A）；备选 B 宿主截屏桥 | 5–8 人日 | GPLv3、NDK、配对 UX、Sunshine 兼容 |
| F2 | 计划模式 | 用 `thread/resume.developerInstructions` 做**协议级软模式**（无需污染输入文本） | 1 人日 | 0.172 协议无 collaborationMode；仍属「指令层」约束 |
| F3 | 多 Agent（Claude/Gemini） | `AgentAdapter` 抽象 + ACP 客户端（经 `command/exec` 的 stdio 跑 `claude-code-acp` / gemini ACP） | 3–5 人日 | Claude 已装；Gemini 需安装/验证 ACP；会话历史/授权 |
| F4 | 小对齐：主机别名/版本/延迟/OS/用时 | 见 §4 | 1–2 人日 | 无 |
| F5 | 小对齐：tabbar / 对话 ⋯ 全量 / 未读 | 见 §5 | 0.5–1 人日 | 未读先做本地 |
| F6 | 等待/审批/运行中/Diff 没有截图（数据缺口） | QA 种子：debug-only「演示数据」/真数据触发，不改产品 | 0.5 人日 | 仅验收用 |

建议节奏：**F2+F4+F5 → F1 → F3**（先把便宜的补齐，再啃屏幕，最后多 Agent）。
如果 F1 的 GPL 决策先不定，也可以 F2/F4/F5 先发 v2.9.1，F1 进 v2.9.2。

---

## 1. F1 屏幕：内嵌 Moonlight（最大缺口）

### 1.1 要对齐的设计（摘自 design-spec §4.6 / 原型 `#screen`）

- `idle`：全高虚线卡（52dp 图标块、Moonlight 串流、`直接在这里查看并控制 <host> 的屏幕`、
  `Sunshine 在线 · host · 1920×1080`、`开始串流`）；底部 `Moonlight / Sunshine` + `延迟 x ms`。
- `connecting`：同卡 + spinner `正在连接 Moonlight…`。
- `live`：
  - 16:10 串流画面；状态行 `● Moonlight · host` / `1080p · 60 fps · 12 ms`；
  - 控件：`[触控板 | 直接触控]` · `全屏` · `键盘` · `断开`；
  - **触控板模式**（默认）：画面只读；下方整块是触控板（点阵底、标题、`单指拖动移动光标 · 轻点 = 左键 / 双指轻点 = 右键 · 双指滑动 = 滚动`）。拖动移光标、轻点 = 左键（点击扩散动画 + toast「左键点击」）、双指轻点右键、双指滑动滚动；
  - **直接触控**：画面可点；下方变提示卡 `直接触控 · 在上方画面上点按 · 长按 = 右键 · 拖动 = 拖动`；
  - **全屏（横屏）**：铺满，顶 `← 退出全屏 · Moonlight · host · 1080p · 60 fps · 12 ms`，底
    `横屏全屏 · 直接触控 · 在画面上点按 / 拖动` + `键盘` + `锁定横屏`；进入自动切直接触控；
    退出 = 按钮 / Esc / 切页 / 断开 / 切主机；全屏锁滚动；未开始串流点全屏 → 提示「先开始串流再全屏」。
- 未选主机 / 主机离线 / Sunshine 离线要有占位或错误（电脑页已有 host picker / 离线占位；Sunshine 离线需要新状态）。
- 350–380 行原型代码 `screenHTML()` / `renderComputer()` 是 UI 标准。

### 1.2 三条技术路线

| | A. 内嵌 Moonlight 核心（推荐） | B. 宿主机截屏桥（自研） | C. 继续外跳 Moonlight |
|---|---|---|---|
| 做法 | 把 moonlight-android 的**串流核心**（`moonlight-common-c` JNI + 网络/解码 Java 类）拆成 `:moonlight-core` 模块；Compose 壳我们自绘。App 内自己配对 Sunshine。 | host 端小 helper 用 `screencapture` / ScreenCaptureKit 周期截屏成 JPEG，经 WebSocket（或 app-server `command/exec` 的 stdout）到 App → Bitmap 显示；控制用 CGEvent / xdotool 注入。 | 用 Intent 叫起 Moonlight App。 |
| 体验 | 真 Moonlight：1080p/60fps、低延迟、键鼠/手柄 | 2–4 fps、延迟 100–300ms、带宽大；只适合「看着操作」 | 需要手机装 Moonlight；**当前没装**；且在另一个 App 里，全屏/触控板不是我们的 UI |
| 成本 | 高：NDK/CMake、native 库、APK 变大、配对 UI | 中：helper + 帧协议 + 注入权限 | 低（但已经证明不可用） |
| 许可 | **GPLv3**（Moonlight Android 是 GPLv3）→ App 要按 GPL 发布源码/声明 | 自研，无 GPL | Moonlight 的许可不传染 |
| 主要风险 | NDK 没装；Moonlight 可嵌入性（它是 App 不是库）；配对数据不能复用 Moonlight App 的；Sunshine 兼容 | macOS 辅助功能/屏幕录制授权；帧率不是「Moonlight」；Linux 支持差 | 不符合设计目标 |

**推荐 A。** 理由：设计稿写的是 Moonlight / Sunshine / `1080p · 60 fps`；只有真 Moonlight 协议能做到。B 只作为
「GPL 不可接受」或「A 卡住」的 fallback。C 不再作为方案（手机没装 + 不是内嵌）。

### 1.3 推荐方案 A 的落地设计

**模块与依赖**
- 新增 `:moonlight-core`（Android library）：
  - native：`moonlight-common-c`（JNI `.so`，arm64-v8a + armeabi-v7a）+ 解码（MediaCodec H.264/HEVC）；
  - Java：网络/RTSP/控制通道、`Surface` 解码输出、输入注入（mouse move/click/scroll/key）；
  - 公开一个小接口 `MoonlightSession`：`connect(host, appName = "Desktop", cfg)`, `attach(surface)`,
    `sendMouseMoveRel(dx,dy)`, `sendMouseMoveAbs(x,y)`, `sendMouseButton(btn,down)`, `sendScroll(dy)`,
    `sendKey(keyCode)`, `disconnect()`，以及回调 `onState(connecting/live/error)` / `onStats(fps, rtt)`。
  - 许可：保留 GPLv3 文本与来源（About → 开源许可）；仓库需按 GPL v3 兼容处理（**要你拍板**）。
- 需要安装 Android NDK（`sdkmanager --install "ndk;27.x"`），CMake；构建耗时增加。
- App 侧新增 `ScreenStreamController` 接口 + `MoonlightScreenController` 实现（方便以后换 B 或做 UI 测试）。

**状态机**（与原型同名）
```
Idle --开始串流--> Connecting --onLive--> Live --断开/出错--> Idle/Error
```
- Idle 卡（已对齐）。
- Connecting：同一张卡里 spinner + 「正在连接 Moonlight…」+ host。
- Live：`ScreenLive()` 组合：`StreamSurface(AndroidView SurfaceView)` + 状态行 + 控件 + 触控板/直接触控区。
- Error：卡片显示原因（Sunshine 离线 / 配对失效 / 网络超时）+ 「重试 / 配对」。
- **配对**（设计稿没有，是新增必需步骤）：首次 `开始串流` 若没有配对记录 →
  弹 `PairingSheet`：说明「在 Sunshine 管理页（https://host:47990）生成 PIN → 输入」→ 6 位 PIN →
  `配对并开始`；成功则开始 connect；之后记住（`Store` 存 host 的配对凭证）。
  在「我的 → 串流与看门狗」显示「已配对/未配对」+「重新配对」入口。
- 状态：`idle / connecting / live / error`；`touchMode`；`fullscreen`；`stats`（fps/rtt）。

**输入（与原型交互 1:1）**
- 触控板：`pointerInput` 手势层（只在下方面板，拦截事件，画面不接收触摸）：
  - 单指 drag → 相对移动（灵敏度 1.4×，按 dp→px 归一）；轻点（位移 < 6dp）→ 左键；点击动画 0.3s + toast「左键点击」；
  - 双指 tap → 右键；双指 drag → 滚动（dy → scroll）；
  - 画面上画白色 14dp 光标 overlay（随本地 pointer 移动）。
- 直接触控：手势层在 `StreamSurface` 上，坐标按 letterbox 换算到 host 绝对坐标：
  tap → 左键、长按 → 右键、drag → 拖动；下方面板显示原型提示卡（不可拖）。
- 键盘：`键盘`按钮 → 打开 IME（`BasicTextField` 捕获文字/键），把文本/退格/Enter 发送；`ESC`、`Ctrl-C` 可用。
- 全屏：
  - 单独 Activity `ScreenFullscreenActivity`（或同 Activity + 全屏 Compose overlay，**推荐单独 Activity**：
    `requestedOrientation = SENSOR_LANDSCAPE`，`WindowInsetsControllerCompat.hide(systemBars)`，
    `FLAG_KEEP_SCREEN_ON`，`BackHandler` 退出，`onDestroy` 恢复）；
  - 布局按原型 `fs-*`；进入自动 `touchMode = touch`；退出恢复之前的模式；
  - 点「退出全屏」/Esc/back 退出；断开/切页/切主机自动退出全屏；
  - 未开始串流点全屏 → toast「先开始串流再全屏」。
- 串流参数：请求 1080p / 60fps / 10–20 Mbps（可按 Sunshine 设置协商）；状态行用真实 fps/rtt，未知显示 `—`。
- 性能：只保留一个解码 Surface；切到后台断开；出错重试 1 次。

**验收清单**
- [ ] idle 卡与原型逐像素一致；点开始 → connecting 文案/spinner → live 出现 host 画面（真机 + Sunshine）。
- [ ] live 控件、状态行、触控板/直接触控切换、断开。
- [ ] 触控板拖动 → host 光标移动；轻点 → 左键；双指 tap → 右键；双指滑动 → 滚动。
- [ ] 直接触控 tap → 精确点到 host 对应位置；长按右键。
- [ ] 全屏：横屏铺满、隐藏系统栏、顶部/底部 overlay、退出恢复、旋转不乱。
- [ ] 未配对/配对失败/Sunshine 离线/网络断开 都有可读的提示。
- [ ] 切主机/离开页面/断网时释放解码器与连接。

**排期（估计）**
0. License 决策 + 拉源码做 spike（0.5–1d）
1. 装 NDK、建 `:moonlight-core`、JNI/解码跑通（1–2d）
2. 连接 Sunshine + Surface 出画 + 状态机（1–2d）
3. 配对（0.5–1d）
4. 触控板/直接触控/键盘（1d）
5. 全屏 Activity + 旋转/insets（0.5–1d）
6. 错误/指标/真机回归（0.5–1d）
≈ **5–8 个工作日**（不含争议/踩坑）

**方案 B 的简要设计（备选）**
- host helper `scripts/screen-bridge/`（Py/Swift）：每 ~300ms `screencapture -x -t jpg -R ...` → JPEG → 分块 base64；
  经现有 app-server `command/exec`（非 tty、streamStdoutStderr）或独立 WS 发到 App。
- App：`BitmapFactory.decodeByteArray` → `Image(bitmap)` 缩放到 16:10；帧大小约 100–200KB → 2fps ≈ 0.2–0.4MB/s。
- 输入：mac `CGEventPost`（Swift helper；需「辅助功能」授权）、Linux `xdotool`；坐标换算同直接触控。
- 限制：帧率低、无音频、需 host 权限；文案要改成「电脑屏幕（局域网）」而不是 Moonlight。
- 估计 2–3 人日。

**要你拍板**
1. 接受 Moonlight 的 **GPLv3** 吗？（接受 → 走 A；不接受 → 走 B）
2. 允许安装 Android NDK（下载约几百 MB）并让 APK 变大吗？

---

## 2. F2 计划模式

**协议现状（已查 schema 0.172.0）**：`turn/start` 没有 `collaborationMode`；`ThreadResumeResponse` 里只回显。
但 `thread/resume` 与 `thread/start` **有 `developerInstructions` 参数**（`string?`）——这是干净的协议级注入点。

**设计**
- 状态：`planByThread: MutableMap<String, Boolean>`（`Store` 持久化；默认 false）。
- UI（对齐原型）：
  - 对话 composer 的 `cmeta`：模型 chip 之后加 **`计划`** chip（选中 = 黑底白字 `.chip.on`）；
  - 打开时在输入区上方显示蓝色 `planhint`：「计划模式 · 这一轮只出方案，不改文件」；
  - placeholder 变「描述你想做什么，这一轮先只出计划…」；
  - 新会话页 textarea 下同样有模型 chip + `计划` chip；打开时顶部显示「计划模式 · 先出方案，不改文件」。
- 行为（不改用户输入文本、不在对话里露馅）：
  - `send()` 正常调用 `thread/resume`；若 `planByThread[threadId] == true`，给 resume 参数加
    `developerInstructions`：
    > 你现在在 **计划模式**：不要修改文件/不要执行会改变状态的命令；先调查代码（只读）→ 给出分步骤实施计划（每步说明改哪些文件、为什么、怎么验证）→ 最后问是否开始。等用户关闭计划模式并确认后再动手。
  - 关闭计划模式 → 下一次 resume 传 `developerInstructions: null`（清空覆盖）。
  - 新建会话：`thread/start` 带同样的 developerInstructions。
  - **可选硬化**：计划模式下同时把 `sandbox` 设为 readOnly（需记录/恢复原值）；
    若觉得影响只读探索就先不加。推荐先只做 instructions（原型上的效果是「只出方案」）。
- 为什么不是纯 prompt 前缀：resume.developerInstructions 独立于用户消息，不污染 transcript，
  也不会在首页/会话显示成用户发的话。
- 验收：新会话 & 已有会话分别开关 `计划` → 发出「帮我改首页加载态」→ 只返回方案、不动文件；
  关掉再发 → 正常执行；重启 App 后 chip 状态仍在。
- 风险：这是指令层「软模式」，模型偶发可能动手 → 后续可叠 sandbox readOnly。
- 估算：0.5–1 人日。

---

## 3. F3 多 Agent（Claude Code / Gemini CLI）

**现状**
- 只有 Codex（codex app-server）。
- `claude` 2.1.90 已装；`@zed-industries/claude-code-acp` 0.16.2 可 npm 取；
- `gemini` CLI 没装；`@google/gemini-cli` 0.74.1 可 npm 取（安装后才能验 ACP）。

**方案：AgentAdapter 抽象 + ACP 客户端**

1. **App 侧抽象**
   - `Agent` 枚举/codename：`codex` / `claude` / `gemini`。
   - `interface AgentAdapter`: `listSessions(host): List<SessionItem>`、`openSession`、`send`、
     `interrupt`、`approve(requestId, decision)`、`answerQuestion`、`startThread(cwd, text)`。
   - `CodexAdapter` = 现有 `AppServerApi`（不动）。
   - `AcpAdapter` = 新 ACP 客户端（下面）。
   - `AppState.agent` 已有字段；所有 `hostStates/scopeSessions` 以 `(agent, host)` 为维度；
     首页/会话/新会话按当前 agent 过滤；Agent sheet 变成 JSON 结束的「有真实数据」三行；
     Agent 的 `count` 用对应 adapter 的会话数。
2. **ACP 客户端怎么跑**
   - 复用现有 app-server 的 `command/exec`（tty 或非 tty）在宿主机起子进程：
     - Claude：`npx -y @zed-industries/claude-code-acp`（stdio 上是 ACP JSON-RPC；首次会下载包；需要 Claude 授权）。
     - Gemini：`npx -y @google/gemini-cli --experimental-acp`（安装后先验证命令行是否支持 ACP；不支持则退到 `--output-format json` 的简化 adapter）。
   - 只需普通管道（不需要终端光标控制）：`command/exec` 设 `streamStdin` + `streamStdoutStderr`；
     收到的 stdout chunk 按 ACP 的 JSON-RPC 行协议 framing。
   - ACP 操作：`initialize` → `session/new {cwd}` → `session/prompt {sessionId, prompt:[{type:"text",text}]}` →
     监听 `session/update`（agent_message_chunk / tool_call / plan / usage…）→ 映射到我们的
     `TranscriptEntry` / `WorkEntry`；`session/request_permission` → 我们的审批卡；
     `session/cancel` → 停止。
   - 会话列表：ACP 没有「全量历史」，所以 Claude/Gemini 的会话由 App 本地登记（`Store`：id/title/cwd/时间/last update），
     `session/load` 可重放历史（如果 ACP 支持）。Codex 的真实 thread/list 继续用。
   - 新建会话：`session/new` → `session/prompt`；会话的 state 我们从 ACP 事件维护（running/waiting/done）。
3. **UI**
   - 仅把 Agent sheet 里 Claude Code / Gemini CLI 从灰色「即将接入」改成真实行（有计数 + 可切）。
   - 顶部标题 `Codex ⌄ / Claude Code ⌄ / Gemini CLI ⌄`；切了之后首页/会话/新建/搜索都换数据。
   - 其它界面不动（同一个 Inbox / Sessions / Chat 组件，数据源换成 ACP adapter）。
4. **分期**
   - M1（2–3 人日）：`AgentAdapter` 重构 + ACP over command/exec 跑通 `claude-code-acp`：
     新建 Claude 会话、发一句、流式回复、stop、审批（若 ACP 有）。
   - M2（1 人日）：Claude 历史会话列表（本地登记 + optional session/load）；Agent sheet 激活 Claude。
   - M3（1–2 人日）：安装/探测 Gemini CLI；若 ACP 可用就接，否则降级/报「未安装」。
   - 风险：`npx` 首次下载慢/需网络；Claude 授权状态（OAuth）继承宿主机 `claude`；ACP 版本协议可能变动。
   - **前置确认**：是否允许在宿主机 `npm i -g @zed-industries/claude-code-acp`（或让 app 每次 `npx`）？
     是否允许安装 Gemini CLI？

**备选（更重）**：自建 `agent-gateway` 服务，统一代理三家 —— 不建议现在做；先 ACP。

---

## 4. F4 小对齐（主机别名 / 版本 / 延迟 / OS / 用时）

| 差异 | 方案 |
|---|---|
| 主机名是 IP（原型是 devbox / MacBook Pro / iMac） | 给 `Server` 加「重命名」：**长按抽屉里的主机行** → 小弹窗重命名（或 我的 → 主机行 → 重命名）；写 `Store.rename`；displayName 用 name。也给首次连接时扫码/手动输入一个默认可改。这样用户可以把 4 台改成 devbox 等，截图即可对齐。 |
| 连接卡缺 `Codex 0.172.0 · 延迟 12 ms` | 记录 `initialize` 返回的 `userAgent`（或 `command/exec codex --version` 一次）→ 取版本号；latency 用 `thread/list`/`model/list` 的往返时间（刷新时测），显示 `Codex {ver} · 延迟 {ms} ms · 刚刚同步`；拿不到显示 `—`。 |
| 主机 meta「在线 · N 个会话」vs「Linux · 3 个会话」 | 在首次成功连接时用 `command/exec ["uname","-s"]` 取 OS（macOS/Linux）并缓存到 host；meta = `{OS} · {N} 个会话`；离线显示「离线 · 上次 2 小时前」（要存 lastSeen）。 |
| 过程块「N 步过程」vs「用时 x 分 x 秒」 | 用 `turn.durationMs` 或 `startedAt`+完成时间算；有 duration 显示 `用时 …`，没有才退 `N 步过程`。 |
| 我的里缺「Mark unread」 | 本地未读：`Store.unreadThreads`；⋯ 菜单点「标记未读」→ 行加小圆点/加粗；打开对话即清除。协议以后支持再同步。 |
| 预算 | 约 1–2 人日 |

---

## 5. F5 小对齐（tabbar / 对话 ⋯ / 其它）

- **底部 tabbar**：现在用 Material3 `NavigationBar`（水波纹/默认尺寸）。改成原型的手写 tabbar：
  高约 64（+ nav inset）、顶部 1px border、tab 10.5/650、选中：图标胶囊 44×28（surface2）、
  未选 muted、badge 16dp amber + 2dp bg 边框、`Home` 图标 22dp。约 0.5 天。
- **对话 ⋯ 菜单**：把会话页的 `ThreadMenuSheet`（置顶/重命名/归档/标记未读）抽成公共组件，在对话页 ⋯
  打开同一张 sheet；另加「刷新」。约 0.5 天。
- **对话 subtitle / stats**：subtitle 里已带 host · project · 状态 + 状态色点；stats 用真实数据（null 不显示）。
- **plan chip 等**在 F2 一并做。
- **未读**见 F4。

---

## 6. F6 数据状态验收（不是产品功能，是加密验收）

当前没有 waiting / approval / running / fileChange / diff 的真实数据可截，所以不能对照原型。方案：
- **Debug-only「演示数据」开关**（`BuildConfig.DEBUG`）：`adb shell am broadcast` / debug 深链注入一个
  `demoState`（waiting-question / waiting-approval / running-queued / diff），只影响本地 UI 状态，不进 release。
  用它截「要你处理」两张卡、「正在跑」+排队/引导、审批卡三档、Diff 全屏；再用 `parity` 同一脚本并排对比。
- 或者真数据触发：新会话设 `approvalPolicy=untrusted` / 问题激励…（不可控，不推荐作为验收）。
- 约 0.5 天；产物追加进 `parity/compare/`。

---

## 7. 待拍板

1. **屏幕**：走 A（内嵌 Moonlight，需要接受 GPLv3 + 安装 NDK）还是 B（截屏桥，2–4 fps、需系统授权）？推荐 A。
2. **多 Agent**：先做 Claude Code（ACP，`@zed-industries/claude-code-acp`），Gemini CLI 等装好再验？允许 npm 安装吗？
3. **计划模式**：接受用 `thread/resume.developerInstructions` 的「软约束」实现吗？（推荐；不污染用户文本）
4. 是否需要发 GitHub Release（当前 versionName 2.9 / versionCode 11 已在真机验收，未发 Release）？

确认后按 §0 的节奏开工；每个功能单独 commit + 真机截图 + 更新 `parity`。
