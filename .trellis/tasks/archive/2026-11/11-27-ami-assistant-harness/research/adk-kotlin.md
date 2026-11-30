# Google ADK for Kotlin 运行时对照

## 版本与工具链

- 固定使用 Google 的 `v1.6.0` 与 Maven Central 的 `com.google.adk:google-adk-kotlin-core-android:1.6.0`。该制品以 Apache License 2.0 发布。Maven 的平台元数据将 Android 运行时指向 `aar` 制品。Android 官方教程使用 `InMemoryRunner.runAsync`，教程中的旧版本号与 SDK 示例以固定制品的元数据为准。[Google 发布记录](https://github.com/google/adk-kotlin/releases/tag/v1.6.0) · [Maven 制品 POM](https://repo.maven.apache.org/maven2/com/google/adk/google-adk-kotlin-core-android/1.6.0/google-adk-kotlin-core-android-1.6.0.pom) · [Maven 平台元数据](https://repo.maven.apache.org/maven2/com/google/adk/google-adk-kotlin-core-android/1.6.0/google-adk-kotlin-core-android-1.6.0.module) · [许可证](https://github.com/google/adk-kotlin/blob/v1.6.0/LICENSE) · [Android 教程](https://developer.android.com/ai/adk)
- 下载的 AAR 声明 `minCompileSdk=37`、`minSdkVersion=26`。`javap` 验证 `InMemoryRunner` 使用 Java 17 字节码及 Kotlin 2.1 元数据。上游使用 Kotlin 编译器 `2.3.21`，发布目标为 Kotlin `2.1`，标准库固定为 `2.1.20`。AMI 现有的 SDK 37、最低 API 33、JDK 21、Java 17 字节码、Gradle 9.6.0、AGP 9.4.1 和 Compose 插件 2.2.21 可用于消费该制品。上游构建源码使用其自己的 Gradle Wrapper，AMI 继续用仓库 Wrapper。手写的 `BaseTool` 无需安装 KSP 或升级 Kotlin 插件。[上游构建配置](https://github.com/google/adk-kotlin/blob/v1.6.0/build.gradle.kts) · [上游依赖版本](https://github.com/google/adk-kotlin/blob/v1.6.0/gradle/libs.versions.toml) · [Core Android 配置](https://github.com/google/adk-kotlin/blob/v1.6.0/core/build.gradle.kts) · [Android 内建 Kotlin](https://developer.android.com/build/migrate-to-built-in-kotlin)
- Android Core 带入 GenAI、OpenTelemetry、Room 和 AppSearch 等传递依赖。实验用自定义模型和内存 Runner，DeepSeek 调用由 AMI 发送，无需 Gemini、Firebase、Google 凭据或 ADK 服务。实验 APK 的体积和依赖解析包含 Android Core 的传递依赖。[Android Core 依赖](https://github.com/google/adk-kotlin/blob/v1.6.0/core/build.gradle.kts) · [内存 Runner](https://github.com/google/adk-kotlin/blob/v1.6.0/core/src/commonMain/kotlin/com/google/adk/kt/runners/InMemoryRunner.kt) · [跟踪内容配置](https://github.com/google/adk-kotlin/blob/v1.6.0/core/src/commonMain/kotlin/com/google/adk/kt/telemetry/TelemetryConfig.kt)
- 实验构建按上游 Android 示例合并依赖 jar 的 `META-INF/INDEX.LIST` 与 `META-INF/DEPENDENCIES`。`google-auth-library-oauth2-http`、`google-auth-library-credentials` 和 `api-common` 都带有前者。[上游 Android 示例](https://github.com/google/adk-kotlin/blob/v1.6.0/examples/android/build.gradle.kts)

## 运行时与对照

- ADK 的 `LlmAgent` 由 `InMemoryRunner.runAsync` 驱动，每个 AMI 用户轮使用新建的内存会话。自定义 `Model` 调用 AMI 的 `exchange.next()`，把回复转换成 ADK `Content` 和 `FunctionCall`。ADK 内部消息用于调度。给 DeepSeek 的工具目录（含 `load_skill`）、消息、工具回执、模型预算与跨轮状态由原会话持有者生成。[Runner 接口](https://github.com/google/adk-kotlin/blob/v1.6.0/core/src/commonMain/kotlin/com/google/adk/kt/runners/Runner.kt) · [Model 接口](https://github.com/google/adk-kotlin/blob/v1.6.0/core/src/commonMain/kotlin/com/google/adk/kt/models/Model.kt)
- `ToolExecutionMode.SEQUENTIAL` 按模型返回的顺序执行。适配器在 ADK 参数映射里传递原始 JSON 字符串，通过 `ToolContext.functionCallId` 把原调用 ID 和工具名交给 `exchange.execute()`。未知工具也交给同一个原生入口产出失败回执。ADK 工具回执只用于推进 Runner，下一轮 DeepSeek 收到的是 AMI 原样追加的回执。两侧都由原生入口处理取消、账号守卫和去重。[顺序工具调度](https://github.com/google/adk-kotlin/blob/v1.6.0/core/src/commonMain/kotlin/com/google/adk/kt/agents/RunConfig.kt) · [工具接口](https://github.com/google/adk-kotlin/blob/v1.6.0/core/src/commonMain/kotlin/com/google/adk/kt/tools/BaseTool.kt) · [调度实现](https://github.com/google/adk-kotlin/blob/v1.6.0/core/src/commonMain/kotlin/com/google/adk/kt/agents/InvocationContext.kt)
- `-PamiAssistantAdk=true` 只给 `assistantTest` 选择 ADK 工厂与依赖。两套构建的包名均为 `com.longzhousz.ami.assistanttest`，版本均为 `0.5.5-test` 和 `63`，使用相同的开发签名及代码、资源压缩配置。先归档每套 APK 与对应的测试 APK，再运行下一套构建，因为两套产物使用同一输出位置。
- `-PamiAssistantHarnessInstrument=true` 把仪器测试目标设为 `assistantTest`，同时为目标 APK 启用 `BuildConfig.ASSISTANT_HARNESS_FIXTURE`。已核对两个运行时的生成值均为 `true`。默认 AssistantTest 及开启测试参数时的 Debug、Release 生成值均为 `false`。

```sh
./gradlew -PamiAssistantHarnessInstrument=true assembleAssistantTest assembleAssistantTestAndroidTest
./gradlew -PamiAssistantHarnessInstrument=true -PamiAssistantAdk=true assembleAssistantTest assembleAssistantTestAndroidTest
```

## 接入检查

- `dependencyInsight` 在启用开关的 `assistantTestRuntimeClasspath` 解析到 `1.6.0` 的 Android AAR 运行时变体。默认 `assistantTestRuntimeClasspath` 和启用开关的 `debugRuntimeClasspath` 均无 ADK，`assembleAssistantTestAndroidTest --dry-run` 包含目标 APK 和仪器 APK 的 R8 任务。
- 实验依赖通过 `checkAssistantTestAarMetadata` 和 `checkAssistantTestDuplicateClasses`，`mergeAssistantTestJavaResource` 在跳过应用 Kotlin 和 Java 编译的独立检查中通过。本机 Gradle 初始化脚本所用镜像一度返回 HTTP 502，将 `io.ktor` 临时指向 Maven Central 后恢复下载。
- Android 平台已提供 `XmlPullParser`，而传递依赖 `net.sf.kxml:kxml2` 打包了同名类。R8 拒绝这一组合。ADK 构建排除这一个模块，所用的原生工具和内存会话均通过优化包对照。
- JDK 21 独立编译并执行工厂适配器，使用发布版 Android AAR 的 `classes.jar` 和合成会话。原始参数和原始 ID、顺序、重复调用、未知工具、末轮空字符串和 `null`、模型失败和工具取消均通过。签名 APK 的 Android 实际运行、起播、错误、用例通过率、耗时与 APK 大小见 [对照验收记录](../verification.md)。
