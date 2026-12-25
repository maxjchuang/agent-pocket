# Agent Pocket v2.9 实施落地计划

- 设计标准：`prototype.html`（冻结） + `design-spec-v2.9.md`
- 代码基线：`main` @ `d363c90`（v2.8，versionCode 10，versionName 2.8）
- 目标版本：**v2.9**，versionCode 11
- 实施顺序：**先设计文档/原型入库 → 再代码**（本次 commit 只提交 docs/，代码改动另起 commit）
- 原则：每一阶段都对着一屏原型截图做验收；机会不确定的地方先探协议，不猜。

---

## 0. 现状（2.8）差距一览

| 设计稿 | 2.8 现状 | 差距 |
|---|---|---|
| 顶栏：≡ + Agent⌄ + 搜索 | 首页大标题「Codex」+ 已连接 pill；无抽屉；无搜索入口 | 新壳 |
| 主机在抽屉 | 主机切换在「我的」服务器列表；header 无主机 chips | 新抽屉 + hostScope |
| 首页 Inbox 三区 | 已有三区，但样式旧、无等待卡选项/审批快捷、无 FAB | 重写 |
| 会话：搜索/分组/排序/置顶/⋯ | 只有 置顶 分组 + 搜索?（检查：SessionsScreen 旧版） | 重写 |
| 状态筛选 chips | 有（旧） | **删除** |
| 对话：三档审批/排队/引导/停止/计划/diff | 只有 允许/拒绝 + send | 协议 + UI 升级 |
| 新会话 | 无 | 新增（thread/start）|
| 电脑：终端 + 屏幕 | 连接卡 + 其他电脑 + 串流/看门狗卡片 | 整个重做；旧内容进「我的」 |
| 我的：连接信息 + 外观 + 偏好 | 服务器列表/切换/更新 | 重排 |
| 设计 tokens | 旧蓝灰 Material 3 | 换新色板 |

---

## 1. 分期（Phase）

> 每期结束都：`assembleDebug` → adb 安装到 Xiaomi 13（c3c50c49）→ 截图对照 → logcat 无 FATAL。
> 每期一个 git commit；全部通过后发 GitHub Release v2.9。

### Phase 0 — 设计入库（本次）
- 提交：`docs/design-compare/` 全部（prototype、shots、official 调研、README、本 spec、本 plan）。
- 验收：`git push`；远端能看到 README 与原型 hash 链接。
- **冻结** `prototype.html`：实现期不改原型；要改先改文档。

### Phase 1 — 壳 / 设计 token / 抽屉 / Agent 主标题
**目标**：首页、会话、电脑共用新顶栏；≡ 抽屉可用；Agent 切换入口出现（仅 Codex 可用）。
- `Theme.kt`：按 spec §2.1 改 Light/Dark 色板（bg/surface/surface2/text/muted/faint/border/amber/blue/green/red）；
  StateColors 提供深浅两套（现在写死，浅色对比不足）；圆角/字号常量放 `Design.kt`（新）。
- `Components.kt`：新增 `RoundIconButton`、`StateIcon(state)`（Compose Canvas / Icons）、`SectionHeader`、
  `ChipPill`、`ModeSegment`。
  - 现有 `StateDot`/`StateChip` 可保留兼容或删掉。
- `App.kt`：
  - `AppState` 新增：`hostScope`、`agent`、`group`、`sort`、`drawerOpen`、`compTab`、`stream`、`fs`、
    `touchMode`、`plan`、`mode`、`searchOpen`、`search`、`pendingDraft` 已有。
  - 用 `Store` SharedPreferences 持久化：hostScope、agent、group、sort、theme。
  - 新 `MainScaffold`：用 `ModalNavigationDrawer`（或手写 Box + 遮罩）承接抽屉。
  - 顶栏抽成 `AppTopBar`，主标题按钮 → Agent sheet（AlertDialog/ModalBottomSheet）。
- 新建 `Drawer.kt`（或 App.kt 内 composable）：host 列表（在线点 + 当前 ✓ + 在线/离线）、设置/外观/帮助/关于。
  - host 数据 = `store.servers()` + 每台在线状态（refresh 成功/失败）。
  - 选主机 → `hostScope = base` 或 `all`；关抽屉；触发刷新。
- `MeScreen.kt` 的「切换」逻辑交给抽屉；`AppState.switchTo` 保留但由抽屉调用。
- **多主机数据**：`AppState` 增加 `hostStates: Map<base, StateData>` 与聚合 `scopeSessions()`。
  - `refreshState()` 按 `hostScope` 刷新：`all` → 对每个 server 调 `AppServerApi.state(s)`（并发 2，失败保留上次）；
    单台 → 只刷那台。
  - 给 `SessionItem` 增加 `host: String`（或包装成 `HostSession(server, item)`），行副标题用 host 显示名。
  - 复用 2.8 的去重（thread id）逻辑，聚合时跨 host 用 `hostBase + id` 作 key。
  - 刷新策略：每 5s；`all` 时轮流优先刷新等待/运行的 host；限制并发防止 3×60 次请求拖慢。
- **Agent**：本期 `AGENTS = [Codex]` 真实；Agent sheet 显示 Codex（当前）。
  其它 Agent（Claude Code / Gemini CLI）**先不显示**（避免假装支持）；文档标注为后续 ACP。→ 等产品决定。
- 验收：冷启动首页/会话顶栏与原型一致；≡ 打开抽屉；切主机后首页/会话/电脑范围变化；无崩溃。

### Phase 2 — 首页 Inbox
- `HomeScreen.kt` 重写：
  - 顶栏 → 内容直接开始；**不再有**主机 chips。
  - 三区：要你处理（waiting）/ 正在跑 / 最近完成（取前 5–6）。
  - 等待卡（新 `WaitingCard`）：
    - question：eyebrow → 标题 → 问题 → `opt` 按钮 A/B …（`pendingDraft = option` → openThread；不自动发）。
    - approval：`cmdmini` → `允许一次` / `拒绝` → 调 `app.answerPending(threadId?, requestId, decision)`（见 Phase 3 协议）；
      操作后乐观更新（用 `timeline/optimistic` 或直接刷新）。
  - 行（状态图标 + title + host·project + 时间/用时）。
  - FAB `＋`（右下，48dp）→ 新会话。
  - 空态 / loading / error banner / 下拉刷新（可选用 `PullToRefreshBox`）。
- 验收：点选项→对话+草稿；允许一次→卡片消失/状态 running；＋→新会话（Phase 5 未完成前先占位/隐藏 FAB 也可）。

### Phase 3 — 会话页（搜索 / 分组 / 排序 / 置顶 / ⋯）
- `SessionsScreen.kt` 重写：
  - 顶栏（Agent⌄ + 🔍）；搜索展开/关闭；无状态筛选。
  - `分组` tabs: 时间 / 项目 / 工作区（underline）；`最新↓/最早↑` 按钮；
  - `置顶` 区；`时间` buckets：今天(<24h)/昨天(<48h)/本周(<7d)/更早，用 `recencyAt/updatedAt`；
  - `项目`: group by `project`（cwd basename），组间按组内最新活跃降序；
  - `工作区`: group by host；顺序按 server 配置；
  - 行带 `⋯` → `ThreadActionsSheet`（置顶/取消置顶、重命名、标记未读、归档）。
- 置顶实现（**先探协议**）：
  - 现有 `SessionItem.pinned` 来自 `section`；要找 app-server 的设置方法：
    `thread/section/move`、`threadSection/create/list`、`thread/metadata/update`（官方 APK 里有）。
    用 `codex app-server` 的 schema / 直接 probe 验证。
  - 若协议不可用 → 先做**本地置顶**（Store prefs 存 id 集合，与服务器 pinned 合并；标明是本地）→ 后续再补服务器同步。
  - 重命名：`thread/name/set`；归档：`thread/archive`；标记未读：`thread/readState/update`（官方 APK 里见过）→ 先用 toast/隐藏，待 probe。
- 验收：三种分组、排序、置顶/取消（切分组后仍在置顶）、搜索；与原型一致。

### Phase 4 — 对话页 & 协议升级
优先级从高到低（每项：探协议 → 实现 → 真机验证）：
1. **三档审批**：查 `item/commandExecution/requestApproval` / `item/fileChange/requestApproval` 的 params schema 与
   decision 枚举（可能 accept / acceptForSession / decline / cancel / …），改 `AppServer.answerApproval`
   支持 3+1 个按钮。`item/permissions/requestApproval` 也看一下。
2. **停止**：`turn/interrupt`（需要 turnId / threadId）。
3. **引导 / 排队**：
   - `turn/steer`（running 中改方向）——params 需 threadId/turnId/text？按 schema；
   - `thread/queue/add|delete|list` 或等价（官方 APK 里看到 `thread/queue/*`）；若 0.172 不支持 → 前端做「排队」队列，
     当前 turn completed 后用 turn/start 发（行为一致）；文档注明。
4. **计划模式**：查 `turn/start` 的 collaborationMode / plan 字段（或 app-server 的 `/plan` 指令）；
   不确定就只做 UI toggle + 插入 `/plan` 文本（待验证）。
5. **Diff 全屏**：`fileChange` 的 diff 数据（`diff` 字符串/逐行）→ 新增 `DiffScreen.kt`（文件折叠、红绿行、统计）；
   数据不足时先 `turn/diff/updated` / 现有 diff 字段。
6. 其他：模型 chip（`model/list` 已有）、stats（已有 tokenUsage）、queued pill、steer 气泡、停止状态。
- 验收：逐项在真机/真实 app-server 上验证；原型里对应的 card 都能出现。

### Phase 5 — 新会话
- 新增 `NewThreadScreen.kt`：主机 chips（当前 scope 默认）、项目（从 `stateByHost` 所有 cwd 去重，可手输）、
  多行输入、模型/计划 chip、开始按钮。
- `AppServerApi.startThread(server, cwd, model): threadId`：
  - 先 `thread/start`（看 schema：cwd/model/approvalPolicy/sandbox 等）→ 再 `turn/start`（input text）→ 进入对话。
  - 成功后刷新 state、线程回顶层。
- 验收：从首页 FAB 进入 → 选项目 → 发一句 → 出现新线程并收到流式回复。

### Phase 6 — 电脑：终端 + 屏幕（两个独立可行性问题，先做 UI 壳）
**6a 终端（PTY）**：
- ~~app-server 的 `command/exec` 是一次性命令，不是交互式 shell；需要新通道。~~
  **实测更新（2026-12-25）**：0.172.0 的 `command/exec` 支持 `tty:true` + `streamStdin` +
  `streamStdoutStderr` + `command/exec/write|resize|terminate` + `command/exec/outputDelta`，
  已经可以直接做交互式终端（我们已用该通道实现；原「PTY 网关」方案**不再需要**）。
  下方方案 A/B 仅作为早期备选保留。
- 方案 A（推荐）：host 侧常驻 **PTY 网关**（放进本仓库新目录 `pty-gateway/`，与 watchdog 类似的服务）：
  WebSocket `ws://host:3200/pty`，Bearer token；协议 frames：`{type:input|output|resize}`；spawn `$SHELL -il`（cwd 可指定）。
  - Android 端：`TerminalSession`（OkHttp WS）+ 文本缓冲 + Compose 终端渲染（等宽、可滚动、自动到底）+
    快捷键行（Ctrl-C/Tab/↑/Esc）+ 输入行；支持 ANSI 基本清洗。
  - 需要 devbox/Mac 上安装并常驻该服务；文档里写清楚。
- 方案 B：Android 内置 SSH 客户端（需要密钥管理）→ 更重。
- 首版成本：实现 A 的 host 服务 + app 终端（这是一个小项目，预计独立 commit）。
**6b 屏幕（Moonlight）**：
- 嵌入式串流需要 moonlight-android 的 GameStream 协议/解码（native），工作量大；App 里只有「打开 Moonlight」。
- 方案 A（阶段 1）：屏幕 tab 的 `开始串流` → 用 Intent 拉起已安装的 Moonlight（传入 host/已有配置），
  App 内只做 idle/connecting 说明 + 跳转；全屏由 Moonlight 自己的横屏全屏承担。
- 方案 B（阶段 2）：引入 moonlight-android SDK 做内嵌 + 自定义触控板/全屏（设计稿的样子）。
- **决定 gate**：在 Phase 6 开工前，先把 B 的可行性/包体积评估给用户；本次落地先保证 UI（idle/connecting/offline/
  host picker）真实可用，串流能力按 A 过渡。
- 主机未选/离线占位、电脑页 hostline、只读（无切换）必须先做。
- 验收：未选主机 → 直接主机列表（点入终端）；离线 → 占位；终端交互；屏幕 idle/连接；全屏 overlay（如果内嵌）。

### Phase 7 — 我的 / 设置
- `MeScreen.kt` 重排（外观 / 电脑与连接 / 串流与看门狗 / 偏好 / 关于）。
  - 把旧 `ComputerScreen` 的连接卡 / host 列表 / watchdog / moonlight 状态迁进来。
  - host 列表只显示状态（不提供切换）；加「要切换连哪台电脑，请在左侧抽屉的「主机」里选」。
  - 断开/重连：沿用现有逻辑（AppServer.reset / refresh）。
  - 配对新电脑 → 现有 ConnectScreen / 二维码流程。
  - 检查更新保持 2.8。
- 验收：与原型 `#me` 对齐；「切换」在「我的」消失。

### Phase 8 — QA / 发布 2.9
- 全屏走查（对照原型截图逐个屏）；CDP 只用于原型，真机用 adb/uiautomator + screencap + logcat。
- 回归：启动不崩（2.8 的 dedupe 保留）；更新检查；连接；发送；审批；长会话滚动；多主机刷新。
- 版本：`versionCode 11` / `versionName "2.9"`；`assembleDebug` → adb install -r → 验证；
  commit + tag `v2.9` + GitHub Release + APK 资产（沿用 2.8 发布方式）。
- README 增补 2.9 介绍；保留 `docs/design-compare`。

---

## 2. 文件 / 模块影响

| 文件 | 动作 |
|---|---|
| `Theme.kt` | 新色板；StateColors 分浅/深；可加 `AppColors` CompositionLocal |
| `Components.kt` | 重写/新增通用组件（RoundIconButton, StateIcon, SectionHeader, ChipPill, ModeSegment） |
| `App.kt` | AppState 新字段/持久化；多主机聚合；MainScaffold + Drawer + Agent sheet + 顶栏 |
| `HomeScreen.kt` | 重写为 Inbox（WaitingCard / Row / FAB / 空态） |
| `SessionsScreen.kt` | 重写（搜索/分组/排序/置顶/⋯ sheet） |
| `ChatScreen.kt` | 保留大部；增加审批三档/排队引导停止/计划/diff 入口/主题样式 |
| `ComputerScreen.kt` | 重做为 终端 + 屏幕（旧内容移 MeScreen）；可拆 TerminalScreen.kt / ScreenMirrorScreen.kt |
| `MeScreen.kt` | 重排（外观/电脑与连接/串流与看门狗/偏好/关于） |
| `Models.kt` | SessionItem 加 host 字段/包装；FileChange/diff 数据；PendingRequest 扩展（审批选项） |
| `AppServerApi.kt` | 新增 thread/start、turn/steer、turn/interrupt、queue、answerApproval 三档、diff、改名/归档/置顶 |
| `Store.kt` | prefs：hostScope/agent/group/sort/theme；本地置顶集合（如果协议未就绪） |
| `ConnectScreen.kt` | 基本不动（新壳之下） |
| 新 `Design.kt` / `Drawer.kt` / `DiffScreen.kt` / `NewThreadScreen.kt` / `TerminalScreen.kt` / `ScreenMirror.kt` | 视需要新建 |
| `watchdog/` 或新 `pty-gateway/` | PTY 网关（host 侧，Phase 6a） |

---

## 3. 协议探针清单（写代码前先测）

用已有的探针方式（Python websocket 调 `ws://127.0.0.1:3199`，token 读 `~/.codex-monitor/app-token`，不打印 token）：
- `thread/start` 参数 & 返回（id/path）；`turn/start` 接着用。
- `turn/steer` / `turn/interrupt` 参数（threadId/turnId/input…）。
- `thread/queue/*` 是否存在（add/delete/list…）。
- `item/commandExecution/requestApproval` 的 decision 取值（accept/acceptForSession/decline/cancel…）与
  `item/permissions/requestApproval` 结构。
- `thread/section/move` / `threadSection/list`（置顶）；`thread/name/set`；`thread/archive`；`thread/readState/update`。
- `turn/diff/updated` 事件 / `fileChange` 的 diff 字段。
- Plan 模式：`turn/start` 是否有 collaborationMode / plan。
- 记录：把每个方法是否支持写进 `docs/design-compare/protocol-probe-v2.9.md`（新增）。

产物：一张「协议可用性表」，决定每个 UI 是「真数据」还是「临时占位/隐藏」。

---

## 4. 风险 / 取舍

| 风险 | 影响 | 处理 |
|---|---|---|
| 多主机聚合刷新慢（每线程 turns/list） | 首页卡顿/耗电 | 并发限制 + 缓存 + 只刷可见 host；5s 间隔可调；`all` 下可只拉 list 不逐个拉 turns，展开时再补 |
| 置顶无对应协议 | 无法改置顶 | 本地置顶（Store）+ 合并展示，标「本地」；后续换服务器 |
| 三档审批 decision 不被支持 | 只能 允许/拒绝 | probe；不支持就只用一次/拒绝，其余按钮隐藏 |
| queue/steer 协议不稳 | 运行中发消息 | 前端实现本地排队（turn/completed 后自动发）；steer 不支持就 toast |
| 终端没有后端 | 电脑页只能 UI | 先做 PTY 网关（独立小服务）；或阶段先显示「未安装网关」 |
| Moonlight 内嵌成本高 | 屏幕 tab 做不成设计样 | 阶段 A 外跳 Moonlight app；阶段 B 再 SDK；先确认用户体验 |
| 大改 UI 引入回归 | 崩溃/交互回退 | Phase 分 commit，每步真机装；保持 prototype 对照；logcat 看 FATAL |
| 设计漂移 | 做出来不像原型 | 每屏与 `prototype-shots/*.png` 并排比对；spec 先行 |

---

## 5. 验收清单（最终 v2.9）

- [ ] 顶栏：≡ 抽屉可用；中间主标题是 `Codex ⌄`（Agent sheet）；搜索按钮跳会话并展开搜索。
- [ ] 抽屉：主机列表（全部主机 + 3 台，在线点/离线/✓）；选主机后首页/会话/电脑范围正确。
- [ ] 首页：三区 + 等待卡（选项 → 草稿、允许一次/拒绝 → 生效）+ 行 + FAB + 空/错/加载态。
- [ ] 会话：搜索、分组（时间/项目/工作区）、排序、置顶/取消、置顶区、⋯ sheet、无状态筛选。
- [ ] 对话：三档审批、停止、排队/引导（或本地排队）、计划模式（至少 UI）、filecard → Diff、stats。
- [ ] 新会话：主机 → 项目 → 一句话 → thread/start + turn/start → 进对话。
- [ ] 电脑：未选主机直接列主机列表；终端 tab（至少 UI + 网关连通时交互）；屏幕 tab（idle/连接/全屏或外跳方案）；离线占位。
- [ ] 我的：外观切换持久化；连接卡/断开重连；主机状态（无切换）；串流/看门狗；偏好；关于/更新。
- [ ] 版本 2.9 / versionCode 11；release + APK；README 更新；docs 保留在仓库。
- [ ] 冷启动不崩（2.8 dedupe 保留）；logcat 无 FATAL。

---

## 6. 提交节奏

1. `docs: add v2.9 interactive design prototype, design spec and implementation plan`（本次）
2. `2.9: app shell - top bar, drawer, agent title, host scope`（Phase 1）
3. `2.9: home inbox redesign`（Phase 2）
4. `2.9: sessions search/group/sort/pin`（Phase 3）
5. `2.9: chat approvals/steer/queue/diff`（Phase 4）
6. `2.9: new thread flow`（Phase 5）
7. `2.9: computer terminal + screen mirror`（Phase 6）
8. `2.9: settings rework`（Phase 7）
9. `2.9: release`（Phase 8）

每个 commit 可单独回滚；不把全部 UI 压一个大 commit。
