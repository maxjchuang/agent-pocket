# Agent Pocket v2.9 视觉对齐报告（真机 vs 设计稿）

- 日期：2026-12-25（晚）
- 设计标准：`prototype.html`（冻结） + `design-spec-v2.9.md`
- 对比对象：**真机 Xiaomi 13（c3c50c49，1080×2400，440dpi ≈ 392.7×872.7dp）** vs 原型手机（390×844 CSS px）
- 产物目录：[`parity/`](parity/)
  - `parity/proto/<模块>.png`：从原型 `#phone` 精确裁出（390×844）
  - `parity/device/<模块>.png`：真机截图缩到 390 宽（高 867，保留 20:9 比例）
  - `parity/compare/<模块>.png`：左「PROTOTYPE」右「DEVICE」的并排对比
- 真机截图均为**最终实现版本（versionName 2.9 / versionCode 11）**安装后重新截取；
  同轮 `adb logcat` 无 `FATAL EXCEPTION`。

共 12 组并排对比：home、sessions-time、sessions-project、sessions-workspace、
drawer、agents、computer-terminal、computer-host-pick、screen-idle、me、new、chat-done。
另有一张无原型对应的 `device/computer-offline-extra.png`（离线占位态）。

---

## 1. 对齐结论（总览）

| # | 模块 | 对比图 | 结果 | 残留差异 |
|---|---|---|---|---|
| 1 | 首页 Inbox | `compare/home.png` | ✅ 对齐 | 当前数据没有 waiting/running 任务；只截到「最近完成 5」；主机显示 IP（原型写 devbox）；数据条数/标题不同 |
| 2 | 会话 · 时间分组 | `compare/sessions-time.png` | ✅ 对齐 | 14 条 vs 13 条；置顶 7 条 vs 2 条（真实数据）；主机 IP |
| 3 | 会话 · 项目分组 | `compare/sessions-project.png` | ✅ 对齐 | 同上；分组数量不同（真实项目） |
| 4 | 会话 · 工作区分组 | `compare/sessions-workspace.png` | ✅ 对齐 | 只有 1 台在线主机有数据，所以只有 1 个「工作区」组；原型演示 3 台 |
| 5 | 左侧抽屉 | `compare/drawer.png` | ✅ 对齐 | 真机保存了 4 台主机（1 在线 3 离线）vs 原型 3 台；在线数 1 vs 2；当前选中项不同 |
| 6 | 切换 Agent | `compare/agents.png` | ◐ 视觉对齐 | 只有 Codex 可用；Claude Code / Gemini CLI 显示为灰色「即将接入」（原型可切换）；数字 15 vs 13 |
| 7 | 电脑 · 终端 | `compare/computer-terminal.png` | ✅ 对齐 | 终端内容是真实 shell 输出（bash 3.2 的 zsh 提示 + 无颜色），原型是假数据；线色/字号/间距/容器一致 |
| 8 | 电脑 · 未选主机（主机列表） | `compare/computer-host-pick.png` | ✅ 对齐 | 4 台真机主机 vs 3 台原型；其余（标题/说明/行/箭头）一致 |
| 9 | 电脑 · 屏幕 idle | `compare/screen-idle.png` | ✅ 对齐（仅 idle） | **live 串流 / 触控板 / 直接触控 / 横屏全屏没实现**（本轮只对齐 idle 卡；点「开始串流」会叫起外部 Moonlight App） |
| 10 | 我的 | `compare/me.png` | ✅ 对齐 | 4 台主机（3 离线）把下半屏顶下去；主机 meta「在线 · N 个会话」vs「Linux · N 个会话」；连接副标题「Codex app-server · 刚刚同步」vs「Codex 0.172.0 · 延迟 12 ms · 刚刚同步」 |
| 11 | 新会话 | `compare/new.png` | ✅ 对齐 | 真实项目 12 个（列表更长）；主机 IP；原型里的「计划」chip 未做（模型 chip 已按真实模型目录显示） |
| 12 | 对话（已完成态） | `compare/chat-done.png` | ◐ 结构对齐 | 内容/标题不同（真实长会话）；「59 步过程」vs「用时 2 分 30 秒」；没有 filecard 数据可截；**审批 / 提问 / 排队引导 / Diff / 运行中**这些状态当前无真实数据可截 |

图例：✅ = 可对齐的布局/字号/间距/圆角/颜色已按 CSS 逐项对齐；◐ = 视觉结构对齐但能力/数据不完整；⬜ = 未实现（只列在 §3）。

---

## 2. 这一轮实际修掉的「像素级」偏差

对照原型 CSS 逐项改的（都在本轮代码里）：

**全局 / 顶栏**
- `AppTopBar` 高度 52→**48dp**、左右 padding 8→**10dp**、Menu 图标 22→21、Search 21→20；
  标题 `17sp / 650`、标题按钮 padding 12×8、圆角 999→12、chevron 透明度 .55。
- 我的页面按原型去掉 ≡（左右各 40dp 占位），标题居中 17/650。

**首页**
- `finished` 截取 6→**5**；「最近完成」补上计数（原型 `.sec` 都有 count）。
- section 间距按 `.sec`：上下 **20 / 8dp**（原来 10~18 / 2~4）。
- 行：标题 14.5→**15.5sp**、副标题 12→**12.5sp**、时间 11.5→**12sp + faint 色**，
  行左右 padding 16→**22/20**（bodypad 16 + row 6）、上下 7→**9**。
- 等待卡：底/边框换成原型精确色 `#FFF3DD / #F0D6A6`（深色 `#33260F / #5A4320`）；
  eyebrow 12/700、标题 16/650/1.35、问题 14 muted、选项 = 透明底 + amber-line 边框 + 19dp 字块/13.5sp；
  命令框 12sp/圆角 9/padding 7×9 + 边框；「拒绝」从描边按钮改成红色文字按钮；「查看 ›」12.5/650；
  卡片外边距 `0 16 10`。
- FAB 56→**48dp**、图标 22。

**会话**
- 工具栏补上原型就有的「**分组**」标签（11.5/700/faint/letterSpacing .4），
  分组按钮 13sp（选中 700）+ 2dp 下划线（宽度=文字宽度），间距 14；
  「最新 ↓」12.5/650；meta 用 `18dp` 左右内边距、12sp。
- 分组头（置顶/今天/项目名/工作区）从 12.5 muted 改成 **15/700 主文字** + 12/600 计数；
  上下 16/8（原 16/3）。
- 行：标题 **15.5**、副标题 **12.5**、时间 **12/faint**、左右 padding 16/8→**18/12**、上下 7→**9**；
  `⋯` 按钮 32→**30dp**、图标 19→17、faint 色。
- 置顶/状态等数据不变。

**抽屉**
- 顶部 padding 26→**76dp**（原型 header 从 ~84px 开始；之前 AP 顶到状态栏下面，是最大的一处偏差）。
- Logo 34→**38dp/圆角 12**，字 15/800；副标题 11→11.5；dsec 标签加粗/字距 1.2sp/14 上 6 下；
- 全部主机加 grid 图标；设置/外观/帮助/关于按原型加图标（Settings / DarkMode / HelpOutline / Info）；
  行 14.5、左右 10+10、圆角 12；选中背景 surfaceVariant。

**对话**
- 顶栏从 Material TopAppBar 重做成原型式：返回 40 / 居中标题 **15.5/650** / 副标题
  `host · project · 状态` + 状态色点 5dp / 右 `⋯`；补 `statusBarsPadding`（之前标题被系统状态栏压住）。
- Composer：去白色 Surface → **bg 背景**；输入框改 BasicTextField + 圆角 24 边框 + padding 16/8/8/8；
  发送按钮改 **34dp 黑圆 + 17dp 箭头**（禁用 alpha .28）；模型 chip 移到输入框**下方**（原型 cmeta 顺序）；
  chip 12sp surfaceVariant/圆角 999；stats 移到右侧 10.5sp faint；输入框占位「给 Codex 发消息…」。
- 用户气泡：圆角 18→**20/20/6/20**，底色 surfaceVariant，文字 14.5sp。
- 过程块：`› 用时 …` 前缀三角（展开旋转 90°）+ 左竖线（1.5dp）；12.5/600；
- 改动卡：34dp 图标块（±）+ 「改了 N 个文件 +A −D」同行彩色计数 + 副行文件名 + chevron；
  padding 11/12、圆角 16、底边距 12。
- Markdown 正文 15→**14.5sp/23.5**（原型 14.5/1.62），行内 code 13→12.5。
- 新增 `⋯` 菜单（刷新/提示）；顶部状态 chip 等旧元素去掉。

**电脑**
- 用 `CTabs`（圆角 14 轨道/3 padding/圆角 11 选中白块 + 1dp 阴影/13.5 650）替代通用 ModeSegment；
- hostline 12sp、padding 18 左右/8 下、右侧 hint 11sp faint；
- 终端容器：左右 12（termwrap 0 12 6）、圆角 16、padding 12/12/12/10、正文 11.2sp/19sp、`#0C0E11`；
- 快捷键：11.5/600、圆角 8、padding 5×9、gap 6、上下 8/6；
- 输入条：改自定义 BasicTextField（`$` 提示 + 12sp mono + 圆角 12/padding 6 6 6 12 + 11.5 执行按钮），
  高约 42dp；「执行」永远黑底（不再置灰 alpha）。
- 屏幕 idle 卡：重做成原型同款（铺满剩余高度、虚线边框、52dp 图标块、17/700 标题、
  12.5 muted 说明、开始串流胶囊、底部 Moonlight / Sunshine + 延迟）。
  **live 态（串流画面/触控板/全屏）仍未实现**（不是对齐问题，是能力缺口）。

**我的**
- 整页按 `renderMe()` 重写：段落顺序（外观 → 电脑与连接 → 串流与看门狗 → 偏好 → 关于）与
  `.card/.sec/.flabel/.pill/.setrow/.c-row` 规格；外观分段改原型反白样式并去掉固定宽；
  主机行改「点 + 名称 + meta + 右侧 pill」（不再是一张大卡片里两行）；
  「＋ 配对新电脑」加右 ›；新增 Sunshine 端口探测（显示 Sunshine 在线/离线/检测中）；
  看门狗/偏好/关于都改成原型式卡片行。

**新会话**
- flabel 12/700 muted/字距 .4、上下 14/8；主机 chips 改带在线圆点的小胶囊（离线变淡）；
  项目行 = 文件夹图标 + 13.5/650 名称 + 11.5 faint `~` 路径同一行 + 选中边框/绿勾（不再两行）；
  文本输入改原型式 BasicTextField 圆角 16（14.5/1.55 / padding 12×14）；占位「用一句话描述任务…」；
  新增模型 chip（从真实 model/list 取默认模型/强度）；开始按钮移到固定底栏、圆角 14、15/650；
  顶栏 48dp、标题 17/650。

---

## 3. 不能/没有做到 100% 的部分（如实记录）

### 3.1 客观不可对齐（设计稿是模拟的手机壳）
1. **系统状态栏**：原型里是假的状态栏（10:26 + 手绘信号/电池）；真机是 MIUI 状态栏（时间、网速、5G、电池、充电）。
   位置/内容/高度都不一样，且 App 不能改。这是每组对比图顶部的第一差异。
2. **屏幕比例**：原型 390×844（19.5:9），真机 392.7×872.7dp（20:9）→真机多 24dp 高度；
   对比图统一按宽度 390 缩放（真机高 867），底部 tabbar 的位置天然多约 22px。
3. **数据不同**：真机是当前用户真实数据（14 条会话、7 条置顶、4 台主机、只有 1 台在线、
   标题和时间都是真实内容）。所以对比图里列表条数、组数、置顶区长度不同属正常；
   字号/间距/颜色等**样式**是对齐的。

### 3.2 未实现 → 对应截图/状态缺失
- **屏幕 live**（串流画面、触控板/直接触控、横屏全屏）未实现 → 只对比了 idle；
  `proto-screen.png`（live）保留在 `parity/proto/` 之外（`prototype-shots/screen-stream.png` 等已有）。
- **首页 waiting 卡（问题/审批）、正在跑**：当前没有 waiting/running 的真实会话，**没有截到**；
  代码已实现（上一轮的状态逻辑仍在）。
- **对话的 提问/审批/排队引导/运行中/文件改动卡/Diff**：当前没有对应数据，**没截到**；
  已实现的 UI 在代码里。
- **置顶/重命名/归档的 ⋯ sheet**、**全部主机选中态**、**空搜索**等：没有单独截；
  其中置顶/重命名/归档在上一轮真机上操作过会话列表；本轮未重做。
- **多 Agent**：Claude Code / Gemini CLI 只显示灰色「即将接入」，没有真实能力（ACP 未做）。
- **计划模式 chip**（对话/新会话）：协议没有 collaborationMode，本轮没做；对比图中缺这个 chip。
- **我的 → 高度**：因为 4 台主机（3 台离线）列表比原型多一行，下面「串流与看门狗/偏好/关于」
  需要滚动才能看到；对比图只对比了首屏。

### 3.3 仍可再抠的小差异
- 真机主机名是 IP（服务名空）——原型是可爱名 devbox/MacBook Pro/iMac；我们还没有「给主机改名」UI。
- 真机「我的 · 连接卡」缺 Codex 版本号 + 延迟（可从 initialize/userAgent 和 ping 里取，还没取）。
- 真机「我的 · 主机 meta」是「在线 · N 个会话」，原型是「Linux · 3 个会话」（OS 信息没有）。
- 对话里「N 步过程」vs 原型「用时 X」（当前数据没给 durationMs）。
- 底部 NavigationBar 用的是 Material3 默认（带 indicator pill/水波纹），原型的 tabbar 是手写
  （选中胶囊 44dp、`10.5sp` 字体、上边框）；整体观感接近，但不是逐像素。
- 对话顶部 ⋯ 当前只弹了「刷新/提示」菜单，不是原型的完整线程操作（置顶/重命名/归档仍在会话列表的 ⋯）。

---

## 4. 复现 / 验收方式

1. 原型：`prototype.html#home` 等 hash（CDP `Page.captureScreenshot` 裁 `#phone` 390×844）。
2. 真机：`adb install -r app-debug.apk` → 启动 → 按模块截图（`adb exec-out screencap -p`）；
   文本点击定位可用 `uiautomator dump`。
3. 本目录的 `parity/compare/*.png` 是最终并排图；`parity/proto|device/` 是原始素材。

> 结论：**布局/字号/间距/圆角/配色这些「可对齐的部分」已按原型 CSS 对到接近逐像素**；
> 剩余差异主要是数据、系统状态栏/屏幕比例，以及 3 个未实现的能力（屏幕 live、计划模式、多 Agent）。
> 设计和实现的差距继续以 `implementation-status-v2.9.md` 为准。
