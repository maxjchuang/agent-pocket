# Agent Pocket v2.9.1 功能补齐设计方案（功能缺口对齐）

- 状态：**方案稿，待确认后实施**
- 日期：2026-12-25
- 背景：v2.9 的视觉对齐已完成（`visual-parity-v2.9.md`，12 组并排对比），但仍有 3 个**功能缺口**没有对齐原型：
  1. **屏幕**：只有 idle 卡；live 串流 / 触控板 / 直接触控 / 横屏全屏都没做（当前点「开始串流」只是叫起外部 Moonlight——**而且手机现在根本没装 Moonlight**：`pm list packages` 无 `com.limelight`；Mac 上 Sunshine 在 47990 正常监听）。
  2. **计划模式**：对话与新建页缺「计划」chip + `planhint` + placeholder 切换。
  3. **多 Agent**：只有 Codex 是真的；Claude Code / DeepSeek Harness 还是灰色「即将接入」
     （**用户 2026-12-25 决定：不做 Gemini，第三个 Agent 用 DeepSeek Harness**）。
- 另有 5 组「小对齐」：主机别名、Codex 版本/延迟、主机 OS、过程用时、底部 tabbar / 对话 ⋯ 菜单。
- 已确认的宿主机事实（用于选型）：
  - `claude` 2.1.90 已装；`@zed-industries/claude-code-acp` npm 0.16.2 可获取；
  - DeepSeek Harness（DSH）本机是 **0.2.2-rc.1**，命令 `/Users/bytedance/Library/pnpm/dsh`；
    内置 **ACP** profile：`dsh --profile acp`（stdio）；
    已安装的 `@deepseek-ai/dsh-acp` README 确认：支持 `session/new`/`session/list`/`session/resume`/
    `session/prompt`/`session/cancel`/`session/set_config_option`/`session/update`/`session/request_permission`；
    不支持 `session/load`、历史 transcript 回放、plan/mode/命令/终端。
  - macOS `screencapture -x` 可截屏（~1MB PNG）；
  - Android SDK 里**没有 NDK**（只有 build-tools/platform-tools/platforms）；手机未装 Moonlight。
- 设计标准不改：`prototype.html` + `design-spec-v2.9.md` 仍是标准；本文件只给「怎么补齐」。

---

## 决策记录（2026-12-25 晚，用户已确认）

- **屏幕：走方案 A（内嵌 Moonlight）**——接受 GPLv3 + 安装 Android NDK。
- **多 Agent：本期只做 Codex + DeepSeek Harness**（DeepSeek Harness 走其内置 ACP：`dsh --profile acp`）。
  - Claude Code 允许宿主机 npm 装 `claude-code-acp`，但**本期先不支持**（下期）；
  - **Gemini 不做**（不实现、UI 不出现）。
- **计划模式：本期先不做**（`plan` chip / planhint 暂缓）。
- 优先顺序：**DeepSeek Harness 接入 → 屏幕（Moonlight 内嵌）**；小对齐（F4/F5）穿插。

---

## 0. 缺口 → 方案速览

| 编号 | 缺口 | 推荐方案 | 估算 | 依赖/风险 |
|---|---|---|---|---|
| F1 | 屏幕 live + 触控板/直接触控/全屏 | 内嵌 Moonlight 串流核心（方案 A）；备选 B 宿主截屏桥 | 5–8 人日 | GPLv3、NDK、配对 UX、Sunshine 兼容 |
| F2 | 计划模式 | 用 `thread/resume.developerInstructions` 做**协议级软模式**（无需污染输入文本） | 1 人日 | 0.172 协议无 collaborationMode；仍属「指令层」约束 |
| F3 | 多 Agent（Claude Code + **DeepSeek Harness**；不做 Gemini） | `AgentAdapter` 抽象 + 一套 ACP 客户端（经 `command/exec` 的 stdio 跑 `dsh --profile acp` / `claude-code-acp`） | 3–5 人日 | DSH 内置 ACP；Claude 需 npx；DSH 历史 transcript 不回放 → 本地缓存 |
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

## 3. F3 多 Agent：Codex + Claude Code + DeepSeek Harness

**决定（2026-12-25）**：**不做 Gemini**；第三个 Agent 是 **DeepSeek Harness（DSH）**。

**已确认**
- Codex：现有 codex app-server（真）。
- Claude Code：`claude` 2.1.90 已装；`@zed-industries/claude-code-acp` 0.16.2 可 npm 取。
- DeepSeek Harness：本机 DSH **0.2.2-rc.1**，命令 `/Users/bytedance/Library/pnpm/dsh`；安装里**自带 ACP 服务器**：
  `dsh --profile acp`（`dsh acp --help`：Serve automation clients over Agent Client Protocol stdio）。
  - 读安装版 `@deepseek-ai/dsh-acp` README，ACP 能力：
    `initialize`、`authenticate`、`session/new`（cwd）、`session/list`（持久会话，分页 + cwd 过滤）、
    `session/resume`、`session/close`、`session/prompt`、`session/cancel`、
    `session/set_config_option`（model / reasoning_effort）、`session/update`、
    `session/request_permission`（**一次性允许/拒绝**）。
  - 明确不支持：`session/load`、**历史 transcript 回放**、`mode`、命令、计划、终端、客户端文件系统、elicitation。
  - DSH 的 ACP 不支持 mode/plan → 计划模式不能靠 DSH 的 mode（见 §2 尾注）。
- 所以：**Claude Code 与 DeepSeek Harness 共用一套 ACP 客户端**；Codex 继续现有 app-server。

### 3.1 App 侧抽象

- `Agent` 枚举：`codex` / `claude` / `dsh`
  （顶栏展示：`Codex ⌄` / `Claude Code ⌄` / `DeepSeek Harness ⌄`）。
- `interface AgentAdapter`：
  `listSessions(host)`、`startThread(cwd)`、`send(sessionId,text,model,effort)`、`interrupt(sessionId)`、
  `approve(requestId,decision)`、`answerQuestion(...)`。
  - `CodexAdapter`：现有 `AppServerApi`（不动）。
  - `AcpAdapter`：新 ACP 客户端（Claude / DSH 共用；能力差异用 `AgentCapabilities` 声明）。
- 数据维度：`hostStates` / `scopeSessions()` 从 `(host)` 扩到 `(agent, host)`；首页、会话、新会话、搜索、
  tab 角标全部按 `state.agent` 过滤；Agent sheet 三行用各自 adapter 的真实会话计数并可切换。
- 「我的」/「新会话项目列表」对 DSH 的 cwd 同样取已有项目；新会话用当前 agent 的 adapter 创建。

### 3.2 ACP 怎么跑（不新增服务）

- `AcpSession` 复用现有 app-server 的 `command/exec`（**非 tty**，`streamStdin` + `streamStdoutStderr`）
  在宿主机起一个长驻子进程；stdout 按行分帧成 JSON-RPC（ACP），stdin 写请求；
  进程断开 → 清状态、重连；同时只有一个活跃 prompt（ACP 语义）。
  - DSH：`["dsh","--profile","acp"]`。**PATH 注意**：`dsh` 目前在 `/Users/bytedance/Library/pnpm/dsh`，
    非交互 `command/exec` 的 PATH 可能没有它 → 先用绝对路径，或 `env.PATH` 补上；以后给设置项。
  - Claude：`npx -y @zed-industries/claude-code-acp`（首次下载；宿主机 `claude` 授权可复用）。
  - 每个 adapter 一个 ACP 连接（可多 session），与 Codex 的 WS 连接共存。
- 方法 → UI：
  - `session/new {cwd}` → 新会话；
  - `session/list` → **DSH 真实历史列表**（ACP 有分页和 cwd 过滤）；Claude 无列表 → App 本地登记；
    Codex 继续 `thread/list`。标题：list 摘要有 title 就用；没有就本地用首句/目录名（可重命名）。
  - `session/prompt` → 发送；`session/cancel` → 停止；
  - `session/update`（committed assistant / thought / tool 生命周期 / config / usage）
    → 映射到 `TranscriptEntry` / `WorkEntry` / stats；
  - `session/request_permission` → 审批卡。DSH 是**一次性允许/拒绝** → DSH 只显示「允许一次 / 拒绝」；
    Codex 继续三档「允许一次 / 本会话 / 始终允许 + 拒绝」（按 adapter 能力决定按钮）。
  - `session/set_config_option`（model / reasoning_effort）→ 模型 chip 可真正切换（DSH / Claude）；
  - `session/resume` 不回放旧更新、`session/load` 不支持 → **历史 transcript 由 App 本地缓存**
    （Store 按 agent+sessionId 存已看到的 transcript）；没缓存就显示「历史消息未缓存」；
  - 离开 / 切换 / 断开时 `session/close` 我们的 DSH 会话。

### 3.3 分期（先 DSH 后 Claude，共用 ACP 客户端）

- **M1（2–3 人日）**：`AgentAdapter` + `AcpSession` + **DSH `--profile acp`** 跑通：
  session/new、session/prompt、session/update 流式回复、session/cancel、request_permission（允许一次/拒绝）、
  session/list。
- **M2（1 人日）**：Agent sheet 三行真实化（Codex / Claude Code / DeepSeek Harness）+ 顶栏切换 +
  数据按 agent 过滤 + 新会话（DSH）。
- **M3（1–2 人日）**：Claude Code（`claude-code-acp`）+ 本地会话登记 + 它的权限选项。
- **不做 Gemini**：Agent sheet 不再有 Gemini 行；原型的 Gemini 是历史评审稿（见下）。

### 3.4 风险 / 待验证

- `dsh` 不在非交互 PATH → 绝对路径 / 传 env；DSH ACP 的默认 provider/model 从 acp profile 来，
  需实测（也许要 `session/set_config_option` 才能选模型）。
- `session/list` 摘要字段（title/updatedAt?）要实测后定标题映射；DSH 历史不回放 → 本地缓存策略。
- 两个长驻 ACP 子进程 + Codex WS 的连接管理、进程清理、重连。
- 权限：DSH one-shot；Claude 的 permission options 以 ACP 返回为准。

> **设计变更说明**：原型 `#agents` 里画的是 Codex / Claude Code / Gemini CLI（v2.9 历史评审稿）。
> 按用户 2026-12-25 的决定，**Gemini 不实现，第三个 Agent 改为 DeepSeek Harness**；
> v2.9.1 实施时 Agent sheet 三行 = Codex / Claude Code / DeepSeek Harness（原型不追改，以本决定为准）。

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

## 7. 已拍板（2026-12-25 晚）

1. **屏幕**：走 A（内嵌 Moonlight，接受 GPLv3 + 安装 NDK）。
2. **多 Agent**：本期只做 **Codex + DeepSeek Harness**；Claude Code 允许 npm 安装但本期不做；Gemini 不做。
3. **计划模式**：本期先不做。
4. 按「DeepSeek Harness → 屏幕 A → 小对齐」开工；每个功能单独 commit + 真机截图 + 更新 `parity`。
