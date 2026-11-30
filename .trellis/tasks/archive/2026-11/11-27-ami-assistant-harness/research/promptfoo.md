# Promptfoo 与 AssistantTest 对照

Promptfoo 使用 `exec:` 提供器，把固定的套件标识交给 `instrument.py`。提供器在明确指定的专用模拟器上启动 `AssistantHarnessInstrumentation`，读取 `ami_harness_report`，将原生评分交给断言。`evaluateOptions.cache: false` 和 `--no-cache` 确保每次都执行设备上的用例。并发固定为 1。 [脚本接口](https://www.promptfoo.dev/docs/providers/custom-script/) · [缓存配置](https://www.promptfoo.dev/docs/configuration/caching/)

## 构建和执行

在仓库根目录分别构建两对 APK。每轮构建完成后先归档两份文件，再切换运行时。目标应用名为 `com.longzhousz.ami.assistanttest`，仪器测试包名为 `com.longzhousz.ami.assistanttest.test`。

```sh
./gradlew -PamiAssistantHarnessInstrument=true -PamiAssistantAdk=false assembleAssistantTest assembleAssistantTestAndroidTest
./gradlew -PamiAssistantHarnessInstrument=true -PamiAssistantAdk=true assembleAssistantTest assembleAssistantTestAndroidTest
```

目标应用产物在 `app/build/outputs/apk/assistantTest/`，仪器测试 APK 在 `app/build/outputs/apk/androidTest/assistantTest/`。安装同一轮产出的两个匹配 APK。以下示例使用已核对包名和签名的归档文件。将序列号替换为已授权的专用模拟器。

```sh
export AMI_HARNESS_EMULATOR=emulator-5554
export AMI_HARNESS_RUNTIME=kotlin
export AMI_HARNESS_MODE=offline
adb -s "$AMI_HARNESS_EMULATOR" install -r "artifacts/assistant-harness/$AMI_HARNESS_RUNTIME-platform/app.apk"
adb -s "$AMI_HARNESS_EMULATOR" install -r -t "artifacts/assistant-harness/$AMI_HARNESS_RUNTIME-platform/instrumentation.apk"
python3 qa/assistant-harness/instrument.py assistant-harness > "artifacts/assistant-harness/$AMI_HARNESS_RUNTIME-$AMI_HARNESS_MODE.json"
```

也可用 Promptfoo 0.126.0 驱动相同的用例。以下命令生成的 JSON 含每个场景评估结果。切换到 ADK 时先安装匹配 APK，再将 `AMI_HARNESS_RUNTIME` 改为 `adk`。

```sh
export PROMPTFOO_CONFIG_DIR="$PWD/artifacts/assistant-harness/promptfoo"
export PROMPTFOO_DISABLE_TELEMETRY=1
(
    cd qa/assistant-harness
    npm exec --yes --package=promptfoo@0.126.0 -- promptfoo eval \
        -c promptfooconfig.yaml --no-cache --no-share \
        -o "../../artifacts/assistant-harness/$AMI_HARNESS_RUNTIME-$AMI_HARNESS_MODE-promptfoo.json"
)
```

## 口径

- 离线用例通过脚本模型依次运行。它们覆盖有序候选、跨轮选歌、空结果与重试提示、越界、不可播、播放权限变更、批次刷新、账号换轮、同轮选歌、已有候选时只看、模型传错序号、提交前取消、重复请求、布局预览与保存、即时重听和 Bridge 动作入口。播放器用 Media3 实际解码合成音频。在状态出现选中歌 ID、可播放队列及 `advancing` 后才记作起播。
- 实时模型模式用 `AMI_HARNESS_MODE=live` 单独运行。它用同一套查歌起播、空结果和布局重听用例，以及同一套合成网易云数据。只有模型请求走配置好的 DeepSeek 服务。提前在该测试安装内配置密钥，仪器测试在运行中读取。如果密钥缺失，报告会将这组用例记为跳过。
- `latencyMs` 按发送顺序记录从 `send` 前到助手状态发布所需原生候选或回执的单调时钟毫秒数。等待取消的播放轮没有回执样本，套件仍记录该用例的查歌轮。`latencySamples` 是样本数。`playAttempts` 是模型发出的选歌调用数，`invalidAttempts` 是助手发布的选歌拒绝数，`duplicateAttempts` 是同轮重复提交同一批次和序号的调用数，`duplicateExecutions` 是同轮第一个成功提交以外的成功提交数。
- 报告只输出固定用例 ID、结果码、计数、耗时及合成媒体是否起播。直接运行提供器时，进程退出状态表示是否收到格式正确且模式、运行时匹配的报告。结果以报告里的 `passed`、`failed`、`skipped` 为准，Promptfoo 断言同时检查这三项。
- 两套 APK 体积用同一 `assistantTest` 构建类型和同一签名分别归档后量取字节。用于安装的仪器测试 APK 另行保存。真机音频输出与真实网易云账号未包含在这套夹具测量中。
