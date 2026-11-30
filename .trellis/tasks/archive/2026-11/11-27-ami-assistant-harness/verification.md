# AMI 助手 Harness 验证 · 2026-11-30

## 行为与构建

- 保留 `codex/ai-native-library-modularity`，远端基线 `origin/main@d421174`。独立测试包为 **AMI Test 0.5.5-test / 63**，包名 `com.longzhousz.ami.assistanttest`，最低 Android 13。
- 用 JDK 21.0.13 和仓库 Wrapper 通过 `spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug`、`assembleDebugAndroidTest` 和 `assembleAssistantTest`。JVM 回归通过 **196** 项，专用 API 36 模拟器通过 **23** 项定向回归。先前一轮的布局确认用例曾等待超时。最终用例通过发送按钮的语义动作触发对话并核对入队。日志为 `artifacts/assistant-harness/delivery-gates.log`、`delivery-debug-android.log` 和 `delivery-debug-android-ui-timeout.log`。
- 定向用例覆盖对话实际呈现次序、账号切换、只读期间队列不变、空结果重试、取消重搜后仍能选原列表、完整音源与试听拦截、预检期间取消、Bridge 权限撤销、提交后回执保留，以及现有布局编辑、保存和重听。
- 交付 APK 为 `artifacts/AMI-Android-0.5.5-test-63.apk`，大小 **6,101,074 字节**，SHA-256 为 `7cc38a29852a1e1196f82af1aafe5f85466e5eec4b40e4952341ffab2e963714`。签名证书 SHA-256 为 `238e0c33d7deebc6dd873ae8f0e844cf626b873f2ddf2ea8900d4916e2dd6f39`，与上一独立测试包相同。
- 在专用模拟器上通过覆盖更新测试版并冷启动验证，实际打开了助手对话。对照首次安装时间确认沿用之前的测试安装。原版 `com.longzhousz.ami.musicpreview` 仍为 `0.4.4 / 52`，安装和更新时间与验收前一致。包信息、启动和界面结果位于 `artifacts/assistant-harness/` 下的 `assistant-after-delivery.txt`、`original-after-delivery.txt`、`delivery-launch.txt` 和 `delivery-assistant-ui.txt`。

## 对照口径

Android 36、ARM64 专用模拟器，1080 × 2400、420 dpi。同为启用代码和资源压缩的 AssistantTest，签名、版本、夹具、原生工具、模型参数及执行守卫相同。Google ADK 侧用 Android Core 1.6.0 的 Runner 顺序派发。应用的跨轮候选、回执和权限继续由同一 Kotlin 会话持有者维护。[ADK 复现实验](research/adk-kotlin.md) · [Promptfoo 运行说明](research/promptfoo.md)

离线使用相同的脚本模型回放。真实模型使用 `deepseek-flash`，网易云查询、授权响应和音频为合成夹具。回执耗时从发送到首条预期原生结果，以单调时钟计量。单独通过 Media3 的媒体 ID、队列和 `advancing` 验证实际起播。两种运行时的通过率与耗时仅适用于这里列出的样本。

## 最终结果

| 运行时 | Promptfoo 离线场景 | DeepSeek 实测场景 | 离线回执中位数 | DeepSeek 回执中位数 | 优化 APK |
| --- | ---: | ---: | ---: | ---: | ---: |
| Kotlin | 14/14 | 6/6 | 4 ms | 1,211.5 ms | 6,182,994 字节 |
| Google ADK for Kotlin 1.6.0 | 14/14 | 6/6 | 6 ms | 1,362.5 ms | 20,640,585 字节 |

每套运行时各测 27 个离线回执和 12 个 DeepSeek 回执。离线各完成 1 轮，8 次无效播放尝试全部被拒绝，2 次重复请求均未增加播放提交。DeepSeek 各完成 2 轮，每轮运行查歌起播、空结果、布局预览保存及重听这 3 项，第二轮反转两套运行时顺序。四次查歌起播都核对了第二项的实际媒体 ID 和队列。最终两套运行时的失败、跳过和重复执行次数均为 0。

交付版保留 Kotlin。两套在这批样本中通过率相同，ADK 使优化 APK 增加 **14,457,591 字节（约 13.8 MiB）**。ADK 保留为按需开启的构建选项。两份 Agent Skills 继续由助手按需加载，Promptfoo 继续驱动复用同一原生工具的设备回归。真机和真实网易云账号未纳入对照。

原始评分位于 `artifacts/assistant-harness/` 下的 `kotlin-offline-promptfoo.json`、`adk-offline-promptfoo.json`、`{kotlin,adk}-live.json` 和 `{kotlin,adk}-live-repeat.json`。两套签名优化构建的日志为 `{kotlin,adk}-final-optimized-build.log`。

## 修复前的实测

修复前，每套运行时的离线场景均通过 14 项，两轮 DeepSeek 分别通过 5/6 项。两处失败都发生在空结果场景。报告已记录首条原生空结果的耗时，随后单条回执断言失败，说明同一轮展示了重复提示。两套共用的会话层现在合并同一轮的相同搜索提示，同时向模型回传每次请求的原生结果。离线回放加入第二次不同关键词的空查询，JVM 用例也核对下一用户轮仍可再次显示空结果。原始记录保留在 `artifacts/assistant-harness/before-empty-notice-fix/`。
