# v2.9.1 功能补齐真机验证（Xiaomi 13, 2026-12-25）

- `dsh-home.png`：Agent 切到 **DeepSeek Harness** 后的首页（真实 DSH 会话列表 + 从本机 DSH 日志读到的标题）。
- `dsh-chat-reply.png`：对一条旧 DSH 会话 `session/resume` 后发「hi」，流式回复「Hi! How can I help you today?…」；
  reasoning（thought）不显示；顶部显示 `host · project · 已完成`；底部模型 chip `DeepSeek-V4-Pro`。
- `screen-pairing.png`：屏幕 tab 点「开始串流」→ Sunshine PIN 配对画面（那次 PIN 4441；在 Sunshine 管理页输入后配对成功）。
- `screen-live.png`：内嵌 Moonlight 连接成功后的 **live 画面**（Mac 桌面真实画面，1280×720@60），状态行「Moonlight · 10.74.53.192 / 已连接」，
  触控板/直接触控切换、触控板说明、断开。实测触控板拖动/点按无崩溃。
- `screen-idle-after-disconnect.png`：点「断开」后回到 idle（开始串流）。
- 已真机验证：Agent sheet = Codex / DeepSeek Harness 两行；DSH session/list、new（Prompt→回复）、resume（旧会话续聊）、reasoning 过滤；
  Moonlight PIN 配对、证书保存、live、触控板、断开。
- 仍未完成：全屏（横屏/沉浸式）、键盘按钮、双指右键/双指滚动手势、延迟/fps 实时值；DSH 权限卡本轮没有触发到真实权限请求（代码已实现）。
