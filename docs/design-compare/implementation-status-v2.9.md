# Agent Pocket v2.9 落地记录（Implementation Status）

- 日期：2026-12-25
- 标准：`prototype.html` + `design-spec-v2.9.md`
- 计划：`implementation-plan-v2.9.md`
- 状态：**代码已写完、`assembleDebug` 通过、真机（Xiaomi 13，c3c50c49）安装并走查通过**（见 §4；
  真机截图在 `implementation-shots/`）。

---

## 1. 这一轮已经落地的

### 1.1 设计 token / 主题
- `Theme.kt`：按设计稿换色（bg/surface/surface2/text/muted/faint/border + amber/blue/green/red），
  StateColors 分深浅两套（CompositionLocal `LocalAppDark`）。
- 外观：`Store.themeMode` = system/light/dark；`我的 → 外观` 浅/深切换即时生效；
  `CodexApp()` 里按偏好包 `CodexTheme(dark)`。MainActivity 不再写死主题。

### 1.2 Shell（顶栏 / 抽屉 / Agent / 主机范围）
- `Design.kt`：`RoundIconButton`、`StateIcon`、`SectionHeader`、`ChipPill`、`ModeSegment`、
  `AppTopBar`、`ToastOverlay`。
- 顶栏：≡ 打开 `ModalNavigationDrawer`；中间 `Codex ⌄` 打开 Agent 切换 sheet；首页/会话右侧 🔍。
- 抽屉：主机（全部主机 + 各台，在线点 / ✓ / 在线/离线）、设置、外观、帮助与反馈、关于、当前 AGENT 只读。
  选中主机 → `hostScope` 持久化（`Store.hostScope`），首页/会话/电脑同步；关闭抽屉。
- **多主机聚合**：`AppState.hostStates: Map<base, StateData>`，`refreshState()` 并发刷新所有已保存主机
  （25s 单台超时、失败保留上次状态并标离线）；`scopeSessions()` 合并成 `HostSession(server,item)`。
  打开别的主机的会话时会切 `server`（聊天/终端都跟着走）；`hostOnline` / `hostErrors` 供抽屉/我的/电脑用。
- Agent sheet：当前只有 Codex（真实能力）；注明「更多 Agent 在接入计划中」。
- `我的 → 电脑与连接` 的断开/重新连接接到 `paused` 状态：断开后刷新循环暂停，重新连接恢复。

### 1.3 首页 Inbox（`HomeScreen.kt` 重写）
- 顶栏下直接内容；无主机 chips。
- 三区：**要你处理**（等待卡）/ **正在跑** / **最近完成**（前 6）。
- 等待卡：
  - 问题卡：eyebrow「等你回答 · age」、标题、问题、选项 A/B… → `openThread(host, id, option)` 作为草稿（不自动发）。
  - 审批卡：命令预览 + 「允许一次 / 拒绝」→ 找 `AppServer.serverRequests` 里该 thread 的 approval 直接 `answerApproval`，
    操作后刷新；「查看 ›」进对话。
- 行：状态图标 + 标题 + `host · project` + age；FAB ＋ → 新会话。
- 空态 / loading / error banner（仅具体 hostScope 时）/ 点错误重试。

### 1.4 会话页（`SessionsScreen.kt` 重写）
- 顶栏 + 搜索（展开输入，title/project/host 过滤）。
- 分组：时间（今天/昨天/本周/更早，按 recencyAt）、项目（project）、工作区（host，在线点）。
- 排序：最新 ↓ / 最早 ↑（持久化）。
- 置顶区永远在最上、且不进入下面分组；置顶实现走 `thread/section/list` →
  找/建名为「置顶」的 `thread/section` → `thread/section/move`；取消 = sectionId null。
  失败时退回**本机置顶**（`Store.localPins`，标记「仅本机」）。
- 行尾 ⋯ sheet：置顶/取消置顶、重命名（`thread/name/set`）、标记未读（暂 toast）、归档（`thread/archive`）。
- **状态筛选 chips 已删除**。

### 1.5 对话（`ChatScreen.kt` 改造）
- Pending 卡片从 composer 上方移到 transcript 里，按设计稿样式（琥珀卡）：
  - 问题卡：选项点击填草稿；下方发送即 `answerQuestion`。
  - 审批卡三档：`允许一次`（accept）/ `本会话允许`（acceptForSession）/
    `始终允许`（仅当 `proposedExecpolicyAmendment` 存在 → decision
    `{acceptWithExecpolicyAmendment:{execpolicy_amendment:[…]}}`）/ `拒绝`（decline）。
- 运行中：live 行「正在思考… / 停止」→ `turn/interrupt`（需要 turnId：`StatusData.turnId` 新增）。
- 运行中发送：`排队 / 引导` 分段（持久在页面内）。
  - 引导 → `turn/steer`（expectedTurnId = 当前 turnId）；失败提示；
  - 排队 → 本地队列，轮询到状态不再 running 时自动发下一条；显示「已排队 N 条 · …」+ 移除。
- 改动卡（`ChangesCard`）点开 → `app.diff = changes` → **DiffScreen** 全屏（文件卡 + 红绿行 + 统计，
  数据来自 `fileChange.changes[].diff`，`FileChange.diff` 新增）；返回/系统返回回对话。
- composer 占位「给 Codex 发消息…」，model chip 保留；stats 行保留。

### 1.6 新会话（`NewThreadScreen.kt` 新增）
- 主机 chips（离线 toast）、项目 = 所选主机 `hostStates` 里出现过的 cwd 去重、
  没 cwd 时可手输 cwd；多行输入；`开始 →`。
- `thread/start`（cwd）→ `turn/start`。**关键坑**：刚 `thread/start` 的会话还没有 rollout，
  `thread/resume` 会报 `no rollout found for thread id`（实测），所以新会话发第一句时**跳过 resume**
  （`AppServerApi.send(..., resume = false)`）。之后正常消息仍然 resume。
- 创建成功 → 进该 host 的对话；返回后首页/会话能看到新线程。

### 1.7 电脑（`ComputerScreen.kt` 重写）
- `hostScope == all` → 「未选主机 · 选一台电脑开始」+ 直接主机列表（在线点/状态/›），点一台 = `chooseHostScope`。
  **没有「打开抽屉」按钮**。
- 具体主机：hostline（● 主机 · 在线/离线 + 右「在左侧抽屉切换主机」）、离线占位、终端/屏幕 ModeSegment。
- **终端 = 真功能**（不是假 UI）：
  - 用 app-server 内置的 `command/exec` **PTY** 协议：`tty:true`、`streamStdin`、`streamStdoutStderr`、
    `processId`、`sandboxPolicy dangerFullAccess`、`disableTimeout`、`size`、`cwd`（取该主机最近会话的 cwd）；
    shell 用 `/bin/bash -i`。
  - 输出：监听 `command/exec/outputDelta`，base64 累积到 `AppServer.execOutput[processId]`，
    终端区等宽 11sp 深色底、自动滚到底。
  - 输入：`command/exec/write`（base64）；回车/执行按钮；`Ctrl-C`、`Tab`、`↑ 上一条`、`Esc`；
    进程退出（`exitCode`）显示 + 「重开终端」；离开页面 `command/exec/terminate`。
  - 实测（macOS 本机 0.172.0 app-server）：`echo HELLO_PTY_PROBE` 经 write → outputDelta 回来成功；
    terminate → exitCode 1。
  - 因此原计划里的「host 侧 PTY 网关」**不需要做**：app-server 已经自带 PTY 通道。
- **屏幕 = 过渡方案**：卡片（Moonlight 串流 / 直接在这里查看并控制 X 的屏幕 / Sunshine · host / 开始串流）
  → 调起已安装的 Moonlight App（`com.limelight`，失败跳 Play）。
  **尚未接入**：内嵌串流画面、触控板/直接触控、横屏全屏、延迟状态行 —— 都是设计稿里有但本轮没有的。

### 1.8 我的（`MeScreen.kt` 重写）
- 顺序：外观 → 电脑与连接 → 串流与看门狗 → 偏好 → 关于。
- 电脑与连接：当前主机卡（ws base、已连接/未连接、断开/重新连接）、
  主机状态只读列表（无切换按钮）、提示「要切换连哪台电脑，请在左侧抽屉的『主机』里选」、＋ 配对新电脑。
- 串流与看门狗：Moonlight/Sunshine 卡（打开 Sunshine 管理页）；看门狗卡（查询 Mac 地址 / 更新 IP / 改地址）。
- 偏好：通知/审批默认/模型（说明性行，暂不可点）。
- 关于：版本 + 检查更新（沿用 2.8 的下载/安装）。
- 原 `ComputerScreen` 里的连接/看门狗/Moonlight 内容已全部搬过来。

### 1.9 其它
- 版本：`versionCode 11` / `versionName "2.9"`。
- `FileChange` 增加 `diff`；`StatusData` 增加 `turnId`；`ServerRequestItem` 增加 `amendment`。
- `BackHandler`：新会话 / Diff 返回；状态栏/导航栏 inset 补齐（NewThread / Diff）。
- README 顶部 2.9 章节 + 设计资料入口。

---

## 2. 协议探针结论（实测本机 app-server 0.172.0）

| 方法 | 结论 |
|---|---|
| `command/exec`（tty）/ `command/exec/write` / `outputDelta` / `terminate` | ✅ 实测可用（PTY 输出 / 输入 / 退出） |
| `thread/start {cwd}` | ✅ 返回 `thread.id` |
| 新 thread 后立刻 `thread/resume` | ❌ `no rollout found for thread id …` → 新会话第一句要跳过 resume |
| `turn/steer` / `turn/interrupt` | schema 有：steer 需要 `expectedTurnId`，interrupt 需要 `threadId+turnId`；代码已接 |
| 三档审批 | 响应 schema：`accept` / `acceptForSession` / `acceptWithExecpolicyAmendment` / `decline` / `cancel`；`acceptWithExecpolicyAmendment` 需 `proposedExecpolicyAmendment`（代码：有才显示「始终允许」） |
| 置顶 | `thread/section/list` / `thread/section/create` / `thread/section/move` 已接（section 名「置顶」）；失败本地兜底 |
| 改名 / 归档 | `thread/name/set`、`thread/archive` 已接 |
| `thread/queue/*` | **没有**（只有 ThreadQueueChangedNotification）→ 排队是客户端本地队列 |
| Plan 模式 | `TurnStartParams` 里没有 collaborationMode 字段（只在 ThreadResumeResponse 里回显）→ 本轮未做 |
| `turn/diff/updated` | 有通知；本轮 Diff 用 `fileChange.changes[].diff`（不依赖该通知） |

---

## 3. 本轮没做的 / 与设计稿的差距

| 设计稿 | 现状 | 计划 |
|---|---|---|
| 屏幕内嵌 Moonlight + 触控板 / 直接触控 / 横屏全屏 | 只有 idle 卡 + 打开外部 Moonlight App | Phase 6b：接 moonlight-android SDK；或后续讨论是否接受外跳 |
| 计划模式 chip | 没做（协议未支持） | 等 app-server 支持 / 或用指令方式验证 |
| 会话「标记未读」 | 只 toast | 查 `thread/readState/update` 等（schema 里有 ThreadReadStateChangedNotification，可再探） |
| 对话顶栏 ⋯ 菜单 / 对话 stats 的新样式 | 旧样式（StateChip + 刷新 + 2.8 stats 行） | 下一轮收尾 |
| 新会话里的模型 chip / 计划 chip | 没做（模型走默认） | 模型：`model/list` 已有，可下拉选择 |
| 多 Agent（Claude Code / Gemini CLI） | 只有 Codex；Agent sheet 里只有 Codex | ACP gateway 方案（另一个版本） |
| 首页/会话 更多细节（下拉刷新、空态插画等） | 基础版 | 打磨 |

---

## 4. 验证状态（2026-12-25 16:30 更新：真机已验）

- ✅ `JAVA_HOME=/opt/homebrew/opt/openjdk@17 ./gradlew assembleDebug` → BUILD SUCCESSFUL（versionName 2.9 / versionCode 11）。
- ✅ 协议实测：`command/exec` PTY（本机 app-server 0.172.0）；`thread/start` + 新会话不能 resume 的坑。
- ✅ **真机（Xiaomi 13，c3c50c49，1080×2400）**：`adb install -r app-debug.apk` 成功；冷启动到首页无 FATAL
  （logcat 无 AndroidRuntime/FATAL）。走查截图见 **`implementation-shots/`**：
  - `01-home.png`：首页（顶栏 ≡ / **Codex ⌄** / 🔍、最近完成 6 条、FAB、底部 4 tab）。
  - `02-sessions.png`：会话页（时间/项目/工作区 + 最新↓、`14 个会话 · 0 个在等你`、置顶 7 条、今天分组）。
  - `03-drawer.png`：左侧抽屉（全部主机 + 4 台，1 在线 3 离线，在线点 / ✓、设置/外观/帮助/关于、当前 AGENT）。
  - `04-terminal.png` / `05-terminal-pwd.png`：**真终端** —— bash prompt，输入 `pwd` / `ls` 回车收到真实输出
    （pwd 显示的是所选主机会话 cwd）；键盘弹出时 `imePadding` 正常。
  - `06-screen-tab.png`：屏幕 tab（迁就版本的外跳 Moonlight 卡 + 「当前版本先拉起已安装的 Moonlight App」说明）。
  - `07-me.png`：我的（外观 / 电脑与连接卡 / 主机只读列表 / 配对新电脑 / 串流与看门狗 / 偏好 / 关于）。
  - `08-new-thread.png`：新会话（主机 chips 自动换行、项目 cwd 列表、默认选中 open-api）。
  - `09-chat.png`：对话（新状态图标/顶栏、30 步过程、Markdown、模型 chip、stats 行）。
  - `10-new-thread-created.png`：**真新会话**：`thread/start` + `turn/start` 成功，对话里用户气泡 + 回复 “OK”、
    状态「已完成」。这个测试线程之后已 `thread/archive` 归档（不留在列表里）。

### 真机过程中发现并修掉的 bug
1. **新会话主机 chips 溢出**：原先用 `Row`，4 个 chip 超出屏幕，每个 Text 被挤成多行（最高 1160px），
   把「项目」区顶到屏幕外。→ 改 `FlowRow` + `ChipPill` 单行（maxLines=1）。
2. **新会话 cwd 竞态**：`cwd` 的 `remember(hostBase)` 初始为 `""`（页面首帧 hostStates 还没到），
   后来列表来了也不重算 → 「开始」永远禁用。→ `chosenCwd = cwd.ifBlank { cwds.firstOrNull() ?: "" }`，
   选中/启用/发送都用 chosenCwd。
3. （UI 顺带）主机没起名时展示 `IP:port` 太长 → `displayName` 改为只显示 host（IP）；完整 base 仍在连接卡里。

### 已知问题 / 没在真机上验到的
- **多主机首刷慢**：冷启动后 5s 首页仍显示「正在读取会话…」，约 10–13s 才出数据。
  原因：3 台离线主机连接超时 + 在线主机逐线程拉 turns；4 台是并发但整体仍慢。
  建议后续：先出当前/上次缓存、缩短离线探测超时、`all` 下只拉 thread/list 不逐线程拉。
- 真机**没有**触发到的路径：三档审批（当前没挂起审批）、排队/引导/停止（没在 running 的会话上发消息）、
  Diff 全屏（没找到带 fileChange 的会话）、会话置顶/重命名/归档的 UI（协议已按 schema 实现，置顶在真机会创建「置顶」section）。
- 长时间终端（>24h 的 command/exec timeout 设置）、终端切 tab 离开时 terminate 的确认 —— 代码已写，未逐项验证。
- 系统返回在首页/会话直接退到桌面（正常）；抽屉/对话/新会话/Diff 的返回已处理。

## 5. 下一步（按优先级）

1. 真机验证 + 修 run-time 问题（尤其多主机聚合刷新耗时）。
2. 屏幕的 Moonlight 内嵌（决定：接 SDK 还是先接受外跳）、触控板 / 全屏。
3. Plan 模式（等协议或指令方案）、标记未读。
4. Agent 多选（ACP）另开版本。
5. 打磨（对话顶栏 ⋯、每日细节、空态）。

> 设计标准仍在 `prototype.html`（已冻结）；本文件只是「实际做到哪」的记录，不改标准。

---

## 6. 视觉对齐（2026-12-25 晚，v2.9 最终实现）

- 本轮把最终实现的 App 逐屏截图（真机）与 `prototype.html` 的 390×844 手机画面对齐，并排对比见
  `parity/compare/*.png`；完整报告见 **`visual-parity-v2.9.md`**。
- 按原型 CSS 逐项修掉了偏差：顶栏 48dp/10padding/17-650；section 20/8；行 15.5/12.5/12 + 9dp 行高；
  FAB 48；等待卡的精确琥珀色；会话工具栏「分组」+ 13sp 下划线；分组头 15/700；
  抽屉顶部 76dp + 38dp logo + icons；对话居中头/34dp 发送圆/24 圆角输入/BasicTextField/
  `›` 过程块/34dp 图标文件卡/14.5 markdown；电脑 CTabs + 自定义 mono 输入条 + 52dp 图标虚线 idle 卡；
  我的按 renderMe 全重排（外观反白、主机行 pill、Sunshine 端口探测等）；新会话 flabel/带点 host chips/
  文件夹项目行/固定底部开始按钮；Agent sheet 图标行 + 全宽取消 + 灰色即将接入。
- 对齐后截图（最终构建，真机）在 `parity/device/`；`implementation-shots/` 是更早一轮的实机记录。
- 仍不是 100%：系统状态栏/20:9 vs 19.5:9、真实数据不同、屏幕 live / 计划模式 / 多 Agent 没做、
  waiting/approval/running/diff 因没有真实数据没截到 —— 详见 `visual-parity-v2.9.md` §3。

