# Third-party notice: Moonlight (moonlight-android)

Agent Pocket 的「电脑 → 屏幕」在 v2.9.1 起内嵌了 Moonlight 的串流核心（方案 A）。

- 来源：https://github.com/moonlight-stream/moonlight-android （GNU GPL v3.0）
- 取用版本：main @ 2026-12-25（含 moonlight-common-c 子模块 b926036…，enet/nanors 子模块）
- 使用范围：
  - `app/src/main/java/com/limelight/nvstream/**`：串流核心（原样，仅移除 okhttp 5-only 的 fastFallback 调用）
  - `app/src/main/java/com/limelight/binding/video/**`、`binding/crypto/AndroidCryptoProvider.java`、`preferences/PreferenceConfiguration.java`、`LimeLog.java`
  - `app/src/main/jni/moonlight-core/**`（moonlight-common-c JNI）
  - 预编译依赖 `libs/{openssl,opus,libexpat}`（来自 moonlight-mobile-deps v4）
- 修改：MediaCodecDecoderRenderer 的 UiHelper 调用改为 Activity.getDisplay()；R.string 用 stub（perf overlay 未启用）；
  NvHTTP fastFallback 调用删除（适配项目 OkHttp 4.12）；其余仅加注释/不改逻辑。
- 许可：Moonlight 以 GPLv3 发布；本仓库如分发该 APK，须遵守 GPLv3（提供对应源码与许可声明）。
- 完整许可文本见同目录 `Moonlight-LICENSE.txt`。
