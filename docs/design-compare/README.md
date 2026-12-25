# Agent Pocket 设计资料 · v2.9（设计评审稿 / 标准）

> 这个目录是 Agent Pocket **v2.9 的设计标准**。实现 Android App 时以此为准；
> 如果实现和原型不一致，先改文档/原型，再改代码。

## 标准：可交互原型（已冻结）

- **[prototype.html](prototype.html)** — 单文件、无外部依赖；浏览器直接打开。
  - 左边是评审面板（浅/深色、快速跳转、说明），右边是一台 390×844 的手机模型。
  - **URL hash 可直达某屏**：
    `#home` `#sessions` `#sessions-project` `#sessions-workspace` `#question` `#approval`
    `#running` `#done` `#diff` `#new` `#host` `#drawer` `#agents` `#claude`
    `#computer` `#computer-none` `#screen` `#me`
  - 深色：`prototype.html?theme=dark#home`
  - 数据全是假的，交互是真的（审批、排队/引导、屏幕串流、触控板、全屏等都可点）。
  - 原型 v2.9 接受评审后就**冻结**，不再随手改；后续改设计请走文档 → 新版本原型。
- **[prototype-shots/](prototype-shots/)** — 原型各屏幕的截图存档（home-light / home-dark /
  sessions / sessions-project / sessions-workspace / agents / claude-home / question? …）。

## 设计与实施文档

- **[design-spec-v2.9.md](design-spec-v2.9.md)** — 设计交互文档：信息架构、设计 token、
  逐屏交互、文案、状态与数据映射。
- **[implementation-plan-v2.9.md](implementation-plan-v2.9.md)** — 实施落地计划：分期、文件、
  验收标准、后端依赖与风险。
- **[implementation-status-v2.9.md](implementation-status-v2.9.md)** — 实际落地到哪了、真机验证结果、
  已知差距与下一步。
- **[visual-parity-v2.9.md](visual-parity-v2.9.md)** — 真机 vs 原型逐屏视觉对齐报告（12 组并排对比、
  修掉的偏差、仍无法 100% 的原因）。
- **[feature-alignment-design-v2.9.1.md](feature-alignment-design-v2.9.1.md)** — **功能缺口对齐设计方案**：
  屏幕 live（内嵌 Moonlight vs 截屏桥）、计划模式（thread/resume developerInstructions）、
  多 Agent（ACP）、以及主机别名/版本/延迟/OS 等小对齐的选型、交互、排期与待拍板项。
- **[parity/](parity/)** — 视觉对齐素材：`proto/`（原型 390×844）、`device/`（真机缩到 390 宽）、
  `compare/`（左原型右真机并排图）。
- **[implementation-shots/](implementation-shots/)** — v2.9 真机（Xiaomi 13）截图：首页 / 会话 / 抽屉 /
  终端（真实 PTY）/ 屏幕 tab / 我的 / 新会话 / 对话 / 新建成功。

## 调研记录（官方 Codex 手机端参考）

- **[official-apk-analysis.md](official-apk-analysis.md)** — 拆 OpenAI 官方 ChatGPT Android
  APK（versionName `1.2026.321` / versionCode 2632128）得到的 Codex 手机端：UI 组件清单、
  app-server 协议方法、界面文案、WebView diff 卡片等。
- **[official-assets/](official-assets/)** — 从 openai.com/codex 产品页拿到的官方手机端 UI 素材
  （Cloud_Mobile / figma-cloudMobile / Built_mobile / figma-builtMobile / Scale_Mobile 等）。
- `compare-*.png`、`ours-*.png`、`oa-cover.png`、`official-review.png` — 官方 vs Agent Pocket
  的对照图与取色。

## 设计决策一览（都是评审时定下来的）

1. **Agent 是顶层**：首页 / 会话的顶栏中间是当前 Agent 名（`Codex ⌄`），点开是 Agent 列表；
   不再单独放一条 Agent 分段，也不放无意义的「Agent Pocket」静态标题。
2. **主机是低频操作，放左侧抽屉**（≡）里：全部主机 / devbox / MacBook Pro / iMac（在线点 + ✓）；
   首页 / 会话不再有主机 chips。电脑页未选主机时直接列主机列表，不放「打开抽屉」按钮。
3. **首页是 Inbox**：要你处理 / 正在跑 / 最近完成；等待卡片可以直接点选项或允许/拒绝。
4. **会话页**：搜索、分组（时间 / 项目 / 工作区）、排序（最新/最早）、置顶、行尾 ⋯ 菜单；
   **去掉**「全部 / 等你 / 运行中 / 已完成」状态筛选（要你处理在首页）。
5. **电脑页只做两件事**：终端 + Moonlight 屏幕串流（含触控板、直接触控、横屏全屏）；
   连接详情 / 断开重连 / 看门狗 / Moonlight 状态都放「我的（设置）」。
6. **我的（设置）**：外观、电脑与连接、串流与看门狗、偏好、关于。
7. **三档审批**：允许一次 / 本会话允许 / 始终允许 + 拒绝。运行中有：排队 / 引导 / 停止。
8. **改动卡片 → 全屏 Diff**；新会话 = 主机（默认当前）→ 项目 → 一句话开始。

## 来源 / 版权

- `official-assets/`、`compare-*.png`、`oa-cover.png`、`official-review.png` 来自 OpenAI 官方产品页 /
  公告，仅作内部设计对照，不属于我们的产品资源。
- 其余（prototype.html、prototype-shots、文档、`ours-*.png`）为本项目原创。
