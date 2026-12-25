# 官方 ChatGPT Android APK 解包笔记（Codex 手机端）

- 来源：GitHub 镜像 `ShadowSUTS/chatgpt-mirror` 的 release `1.2026.321`
  - `ChatGPT_1.2026.321_2632128.xapk`（203,931,599 bytes）
  - sha256 `ba426498542342cd9d165499cf6229c7a9a3307d2ac93ff2d9065428742316ad`
  - 2026-11-22 构建；包名 `com.openai.chatgpt`；versionName **1.2026.321** / versionCode 2632128
  - minSdk 32，targetSdk 37
- 解包目录：`/tmp/chatgpt-apk/`（base.apk、classes*.dex、resources-dump.txt、res-strings.txt）
- 方法：`aapt2 dump strings/resources/xmltree` + 自写 Python 扫 dex 字符串（未做完整反编译）

## 结构

- 10 个 dex（83 MB）+ resources.arsc（1.4 MB）。
- 设计系统：`com.openai.kmp.platform.design.resources`（Compose Resources，KMP），有 `ds_codex_regular_24` 等图标。
- 另有 `com.openai.valdi.*`（OpenAI 自有跨端 UI 框架）模块：widgets / web_platform / visualization_renderer 等。
- Codex 相关代码在 `com.openai.feature.codex` 与 `com.openai.feature.codexremote`。
- 清单里 Codex 专属组件：
  - `CodexRemoteSessionForegroundService`（foregroundServiceType=dataSync）
  - `AgentVoiceForegroundService`（microphone|camera）
  - `CodexRemoteBubbleActivity`（悬浮气泡，不占最近任务）
  - `CodexRemoteWidgetReceiver` / `CodexRemoteWidgetActivity`（桌面小组件 `codex_remote_widget`，4×3）
  - deep link：`com.openai.chat://codex/open`、`/codex/pair`、`/codex/remote/thread/…`

## 协议面（dex 里能搜到的 app-server 方法）——比我们宽很多

我们已有：thread/list、thread/read、thread/resume、thread/turns/list、turn/start、model/list、item/completed、item/…/requestApproval、item/tool/requestUserInput 等。

官方还有（节选）：

- **线程**：`thread/start`、`thread/fork`、`thread/delete`、`thread/archive|unarchive`、`thread/name/set`、
  `thread/search`、`thread/items/list`、`thread/turns/listLive`、`thread/readState/update|changed`（未读）、
  `thread/section/move`、`threadSection/create|list`、`thread/settings/update`、`thread/metadata/update`、
  `thread/goal/get|set|clear`（+ `thread/goal/updated|cleared`）、`thread/queue/add|delete|list|reorder|start|update`
  （+ `thread/queue/changed`）、`thread/inject_items`、`thread/unsubscribe`、`thread/stop`、`thread/closed`
- **回合**：`turn/start`、`turn/steer`（运行中改方向）、`turn/interrupt`、`turn/diff/updated`（实时 diff）、
  `thread/tokenUsage/updated`
- **item 增量**：`item/agentMessage/delta`、`item/reasoning/textDelta|summaryTextDelta|summaryPartAdded`、
  `item/plan/delta`、`item/commandExecution/outputDelta`、`item/fileChange/outputDelta`、
  `item/mcpToolCall/progress`、`item/tool/call`、`item/tool/requestUserInput`、
  `item/fileChange/requestApproval`、`item/commandExecution/requestApproval`、`item/permissions/requestApproval`
- **其他**：`model/list`、`account/rateLimits/read`、`config/read`、`skills/list`、`mcpServer/elicitation/request`、
  `thread/realtime/start|stop|sdp|appendText|appendSpeech`（语音真实时）

## UI 组件清单（类名/测试 tag，能看出屏幕怎么拆）

- **首页**：`CodexRemoteHomeScaffoldContent`、`HomeTopBarContent`、`HomeHostSelector`、`TopBarThreadPill`、
  `TopBarStatusAction`、`TopBarModelMenuText`、`NewThreadButton`、`ThreadListScreen`、`ThreadListSurface`、
  `ThreadRowContent`、`ThreadSectionLabel`、`ProjectThreadsScreen`、`ThreadPriorityLabel`、`ThreadPriorityDiff`、
  `ThreadUnreadMarker`、`PendingReplyPill`、`ThreadActionsMenu`、`NewThreadEmptyState`
  - 列表分区 tag：`remote-thread-list-priority-header` / `-pinned-header` / `-projects-header` / `-recents-header` / `-date-…` / `-empty` / `-footer`
  - 文案：`Needs attention`、`Ready to review`、`Review request`、`Auto-review`、`Unread`、`Mark as unread`
- **线程页**：`ThreadScreenContent`、`ThreadMessagesScreen`、`ThreadTranscriptList`、`StandardTranscriptRow`、
  `ActivityRowContent`、`ActivityMessageBody`、`InlineToolCallRow`、`ContextCompactionRow`、
  `ThreadDiffScreen`、`ThreadErrorBanner`、`ThreadGoalPanel`、`ThreadRenameDialog`、`ThreadRemovalDialog`、
  `ThreadTrailingContent`、`PendingRequestDivider`、`PendingReplyContainer`
- **输入区**：`PromptComposerContent`、`ThreadReplyComposer`、`ComposerModelControl`、`ComposerModelMenu`、
  `ComposerReferenceIcon`、`PlanModeActiveChip`、`PlanModeSuggestion`、`NewThreadComposer`、`NewChatComposer`、
  `PendingReplyOverlay`、`RealtimeDraftComposer`
  - 文案：`Tell Codex what to do`、`Ask Codex`、`Reply queued`、`Queue`、`Steer`、`Steer instead`、`Stop response`、
    `Set a goal that Codex will keep working towards`、`Turn off Plan Mode for the next turn.`、
    `Switch the next turn to Plan Mode.`、`Remote reasoning effort`、`Select reasoning level`、
    `Remote model settings: %s`、`Fast` / `Ultrafast`
- **审批/提问**：`ApprovalRequestCard`、`ApprovalActionRow`、`ApprovalFeedbackRow`、`AsyncQuestionCard`、
  `UserInputPrompt`、`RequestInputField`、`ElicitationPrompt`、`ProtectedSurface`
  - 文案：`Allow Codex to run this command?`、`Allow Codex to change files?`、`Allow`、`Deny this request`、
    `Always allow`、`Allow for this session`、`Allow once`、`For this session`、
    `Codex uses the permission defined in config.toml`、`Allow this tool request?`、
    `This version of Codex can’t show this request yet`
- **Plan**：`PlanFullScreenDialog`、`PlanMessageCard`、`PlanActionButton`、`PlanModeActiveChip`
  - 文案：`Copy plan`、`Download plan`、`Open full plan`、`Implement this plan?`、`Yes, implement this plan`、`Clear plan mode`
- **Review / Diff**：`ReviewFindingCard`、`ReviewFindingsChip`、`ThreadDiffScreen`
  - 文案：`Open latest diff. Added lines: %1$d. Deleted lines: %2$d`、`This diff is too large to display.`、
    `No diff available for this chat yet.`
- **Side chat**：`SideChatActions/CloseButton/Header/Indicator/Pill/Sheet/Tray`（`Ask in side chat`）
- **主机/配对**：`PairingScreenContent`、`PairingCameraContent`、`PairingScanFrame`、`ManualPairingDialog`、
  `PairManuallyButton`、`HostEditBottomSheet`、`HostIconPickerRow`、`HostConnectionContent/Icon/Title/ReconnectContent`、
  `ConnectComputerTab`、`HostActionsMenuHost`
  - 文案：`Scan QR code to pair`、`Pair manually`、`Get pairing code`、`I have a pairing code`、
    `Pairing code`、`Enter the pairing code shown on your desktop`、`Pairing successful`、
    `This computer is not connected or available`、`Sections are unavailable on this computer`、
    `Connect this computer before changing pins`、`This computer is disabled`
- **状态/概览**：`OverviewContent`、`OverviewCardContent`、`StatusListContent`、`StatusBottomSheetRow`、
  `DismissibleStatusRow`、`RunningStatusIcon`、`ReadyStatusIcon`、`FailedStatusIcon`
- **文件预览**：`FilePreviewDialog`、`TextFilePreview`、`HtmlFilePreview`、`FileDownloadButton`、`FileActionButton`
- **语音**：`Codex voice`、`Voice with Codex`、`Codex Voice needs microphone access to start a voice call`
- **宠物**：`CodexRemotePetEditorDialog`、`PetSettingsScreen`、`PetConfirmationDialog`（桌面端自定义宠物同步到手机）
- **通知文案**：`Codex finished`、`Codex needs your attention`、`Codex is working`、`Codex task`、
  `%1$d Codex task finished`、`%1$d Codex task needs attention`、`%1$d Codex task running`
- **安全**：`Use your screen lock or biometrics to unlock Codex Remote.`（ProtectedSurface）
- **Worktree**：`Worktree`、`Creating worktree…`、`Could not create Codex worktree.`
- **Cloud**：`Cloud`、`Manage cloud environments`、`No cloud environments`、`Cloud environment`
- **错误**：`This chat is unavailable. Reconnect or start a new chat.`、
  `The connection to Codex was lost. Check your connection and try again.` 等

## 一个实现细节：对话里的文件改动卡片是 WebView 渲染的

dex 里有一整段 HTML/CSS 模板（classes4.dex 约 12245xxx 偏移），CSS 变量：

```
--codex-fg / --codex-bg / --codex-muted / --codex-surface / --codex-border / --codex-chevron
--codex-green: #00a240;  --codex-red: #e02e2a;
```

类名：`.file-card`、`.file-control-row`（min-height 36px）、`.file-body`、`.file-toggle`、
`.file-title-wrap`、`.file-card.is-collapsed`、`.render-root`、`.shell`、`.input-row`、`.placeholder`。
等宽字体 12px/18px，参数用 CSS 变量按浅/深色注入。

含义：**对话里的 diff / 文件改动卡片是原生 Compose 壳 + WebView 内容**（HTML 渲染可折叠文件卡）。
我们可以学的是它的卡片形态（折叠时箭头旋转、整行可点、文件名单行省略、圆角/边框/背景 token），
不必照抄 WebView。

## 对我们（Agent Pocket）的启发

1. **输入区马上能补的三件事**：`Steer`（运行中改方向）、`Queue`（append 的消息排队）、
   `Stop response`（turn/interrupt）。
2. **Home 分区**：官方是 priority / pinned / projects / recents(+date) / empty / footer。
   我们的「要你处理 / 正在跑 / 最近完成」= priority 区；可以学它的 pinned/projects 分区和
   `Needs attention` / `Ready to review` 状态文案。
3. **未读与 pending reply**：`thread/readState/*`、unread marker、pending reply pill。
4. **Goal / Plan**：`thread/goal/*`（"Set a goal that Codex will keep working towards"）、
   `/plan` Plan Mode、`item/plan/delta` + `PlanFullScreenDialog`（Copy plan / Download plan / Open full plan）。
5. **审批有级别**：Allow once / Allow for this session / Always allow — 我们现在只有允许/拒绝。
6. **Diff**：`turn/diff/updated` + `ThreadDiffScreen` + "Open latest diff. Added lines: N. Deleted lines: M."。
7. **语音 / Side chat / 小组件 / 悬浮气泡 / 宠物** 是官方生态的加分项，不急。
8. 官方也承认限制：`Saved messages are not available for this task on the host.`、
   `Another Codex session is using this task.`、`Codex on this environment is out of date.`
   —— 说明手机端和主机端是**互斥占用**的，跟我们的多端同时读并存模型不同（我们更宽松）。

## 复现命令

```bash
# 下载
curl -L -o /tmp/chatgpt-1.2026.321.xapk \
  https://github.com/ShadowSUTS/chatgpt-mirror/releases/download/1.2026.321/ChatGPT_1.2026.321_2632128.xapk
cd /tmp/chatgpt-apk && unzip -o ../chatgpt-1.2026.321.xapk base.apk split_config.en.apk split_config.zh.apk
AAPT2=~/Library/Android/sdk/build-tools/35.0.0/aapt2
$AAPT2 dump strings base.apk | grep -i codex
$AAPT2 dump resources base.apk > resources-dump.txt
```
