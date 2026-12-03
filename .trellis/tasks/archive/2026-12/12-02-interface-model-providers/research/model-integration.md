# 国内模型多厂商接入研究

- Query: 为助手工具调用、歌词翻译、模型发现、连接测试和已保存设置接入多个官方模型平台。
- Scope: 仓库内部接缝、兼容性、并发及验收设计。各平台当前的官方接口和证据由同任务的厂商研究另行记录。
- Date: 2026-12-02

## Findings

### 当前实现与改动边界

下表的 Kotlin 文件路径相对 `app/src/main/java/com/longzhousz/ami/`。

| 文件与位置 | 正常调用入口及当前语义 | 接入约束 |
| --- | --- | --- |
| `AmiViewModel.kt:34,73,77,122,239` | 构造时注入一次聊天客户端和读钥匙闭包。备份恢复只向现有翻译模型/风格持有者发送意图。 | 让两个功能使用同一个受管配置，保留 JVM/仪器注入接缝及原生免 Key 路径。 |
| `data/LibraryRepository.kt:49`、`data/SecretStore.kt:15,19,20,37,55` | 固定实例默认将密文放在 `noBackupFilesDir/deepseek.enc`，使用 Keystore 别名 `ami.deepseek.v1`。 | DeepSeek 沿用相同实例名，原地读取旧密文。其他厂商按代码内稳定枚举名各用独立的 SecretStore 实例。由同一持有者串行化同一厂商的写入，避免并发保存/删除覆盖。QQ 的 Skills Key 和网易云凭据独立。 |
| `ExperienceChatHolder.kt:146,209,220,345,379,454,466,476,499,598,627,642,762` | 按音乐账号隔离历史，捕获曲目附件和上下文，再为模型轮次解密一次。模型多轮询问和执行工具时检查账号。部分原生提交进入 NonCancellable 并发布实际回执。 | 将当前厂商、选定的聊天模型、配置代次与账号同时冻结；由同一配置产生该次请求的凭据和 API 客户端。发送时、收到工具调用后和真正执行前校验代次。切换后禁止旧轮次继续发网络请求或启动新变更。对已开始的原生提交继续结算和记录，避免因切换而重复执行。切换厂商后新轮的网络历史、待执行确认及旧消息隐式引用（第 355 行会回取附歌）均须分界。用户明确新选的歌曲仍可附到新请求。 |
| `data/DeepSeekApi.kt:14,24,31,41,48,68,97` | DeepSeek 基址、Bearer、模型目录和 chat completions 后缀、非流式应答、限流/鉴权/余额映射及关闭重定向均集中在这里。注入 openConnection 可验证发包。 | 保留响应长度/取消断开/后台 IO。用固定官方 origin + 每厂商受控相对路径，绝不将请求失败回退到其他厂商。模型 ID 仅作 JSON 值。厂商独有的错误码用静态映射，响应原文和路径均不进错误日志。 |
| `data/ExperienceChatApi.kt:24,66,80` | 原始消息假定完整 OpenAI function/tool 字段，固定 `deepseek-flash`、`thinking.type=disabled`、`max_tokens=1800`。模型的 tool_call_id 与原生回执相关联。 | 按协议能力构造请求。Thinking/temperature/令牌上限、工具消息格式、缺省 content 和 finish_reason 依官方合同处理。需透传推理上下文时仅在当前厂商当前轮次有界保存、禁止进 UI/日志/跨厂商历史。纯文本“某工具已调用”绝不能直接执行。 |
| `core/TranslationModels.kt:12,19,26,33,75`、`data/TranslationModelCatalog.kt:18,36,45,69,82,109` | Flash/Pro 自动选择器、旧别名迁移、单一目录和 1 天缓存/5 分钟重试均为 DeepSeek 假设。目录返回文字模型不等于可用工具模型。 | DeepSeek 保留旧偏好键、旧选择和回退规则。按厂商分开模型选择、目录缓存、时间和刷新状态。只对官方已证实支持目录的厂商请求目录；其他在界面提供验证过的预设或部署 ID。用户输入的部署 ID 独立于 URL 和密钥。切换后的旧请求成功、失败和 finally 均不可修改现行 UI。 |
| `data/TranslationClient.kt:18,28,45,69,125` | 翻译和探测分别读取全局 Key，硬编码 DeepSeek thinking 及温度，逐 50 行请求。缓存摘要使用 song/原词/选定模型/风格；自动 Flash 兼容旧别名和移动前歌曲身份。 | 整次翻译统一快照，缓存身份包含厂商与模型选择，保留 DeepSeek 的旧键读取、AUTO 别名和曲目迁移回查。不同厂商相同 ID 的缓存不可共用。已有译文可离线使用；更新模型列表不触发重译。验证全部行号、原文和字数后一次写入。 |
| `PlaybackStateHolder.kt:52,74,94,167,257,281,296,323,418` | 当前歌词身份、同一任务合并及 collectLatest 只比较 model selection。异步测试连接、保存、刷新和翻译均可与选择变化交错；「DeepSeek 连接正常」为硬编码。Bridge 和助手翻译也会经过此持有者。 | 把厂商纳入当前歌词/任务去重的键，同时在账号/选项/凭据代次变化时让过期工作失效。页面和 Bridge 显示当前配置；切换 A→B→A 也拒绝第一次 A 的迟到回包。 |
| `data/PersonalDataBackup.kt:44,55,126,360`、`AmiViewModel.kt:122` | 译文表存摘要键，偏好严格验证 `translationModels.selection` 和 `autoUpdate`。恢复经 holder 更新内存及偏好。 | 备份只允许有限的已知厂商值及合规的模型 ID。旧备份恢复到 DeepSeek 旧意义；先恢复厂商再应用对应模型。对不支持的备份版本按原有规则处理。不得备份凭据/响应/自定义域名或泄漏服务端错误体；备份/恢复后不能因缺钥匙转用其他厂商。 |
| `ui/SettingsScreen.kt:182,366,493`、`ui/TranslationModelDialog.kt:34,45,54,81,97` | 当前只有 DeepSeek 密钥与仅含翻译模型的选择器，临时输入用 remember。 | 一处选择厂商，分别标明助手/翻译模型。密钥草稿按厂商绑定，切走清空；保存成功才关闭，密钥不放入 SavedState、StateFlow 或日志。无目录、无 Key、部署 ID、限流和鉴权错误可分辨。 |
| `data/AgentActions.kt:254,664`、`strings.xml:118`、`strings_experience.xml:27,80,157` | 模型读取/刷新 Bridge、隐私说明和助手错误将接收方写死；测试/harness 也可能绕过新配置。 | Bridge 只公开非秘密厂商标识、选择和模型目录，沿用既有权限。更新实际收件者、实际发送的内容和错误文案。README、USER_GUIDE、LOCAL_DEVELOPMENT、LOCAL_HANDOFF 按实际覆盖修订。 |

其他源码集包括 `app/src/assistantAdk/kotlin/com/longzhousz/ami/ExperienceTurnRuntimeFactory.kt:57` 的代理名及第 64 行注释，`app/src/assistantHarness/kotlin/com/longzhousz/ami/AssistantHarnessComparison.kt:135` 的真实网络客户端。兼容测试夹具仍可明确命名 DeepSeek。比较工具有意固定基准时须在报告中写明，否则应走同一厂商配置。无需用全局替换改写历史归档或已有 detekt 基线。

### 建议的实施次序

1. 定义可枚举、无任意域名字段的厂商清单，包含确认过的本土服务端点、模型预设、认证、模型目录和工具能力；厂商切换后提供明确的新选择。区域密钥的不同官方 origin 作为服务身份的一部分。专属部署只有官方固定域名时，才允许输入部署 ID。对缺少工具能力的模型仅展示可验证的翻译能力。
2. 在库层复用 `SecretStore` 和偏好，对外暴露只读的非机密选择状态和变更意图。在 IO 上按完整厂商身份读取、解密和写入密钥；用于网络的不可变上下文可使用短生命周期普通类，避免包含明文密钥的 data class 自动打印。
3. 保留现有 HTTP 连接器，明确路由和请求调节，增加合成服务合同测试。助手、翻译、探测和目录四条路径全部走同一个厂商选择。给助手提供可用工具模型的选择；多厂商成功条件包含实际工具调用及下一轮回传原生结果。
4. 更新 UI、辅助说明、隐私提示和备份规则，建立切换中断的回归。旧版本不经迁移操作即可读原库存音乐及 DeepSeek 的密钥、偏好、已有译文。以当前 0.6.0 包名验证同签覆盖。

### 可直接复用的验证接缝

- `app/src/test/.../data/ExperienceChatApiTest.kt` 与 `ExperienceChatHolderTest.kt`：每个厂商的请求源站、授权头、模型、序列化请求与真实协议字段的响应夹具；多轮工具调用、错误/超长响应、无工具纯文本、无密钥本地建单；旧服务慢回包期间切换厂商及 A→B→A 后检查工具没有启动、旧上下文未外送。
- `app/src/androidTest/.../data/TranslationModelCatalogTest.kt:50,87,113,133`：同名模型、A 的旧目录晚到、A 成功/失败/finally 的结果不污染 B，切回恢复正确缓存；无目录厂商使用预设时没有网络请求。
- `app/src/androidTest/.../data/TranslationClientTest.kt:53,67,81,92` 和 `PlaybackContinuityTest.kt:86,119,243`：已有 DeepSeek cache 离线读取、不同厂商同 ID 的译文及运行中切换、原曲换歌、分块超时/取消、没有半成品写入。对更换 Key 的同一厂商也观察代次与 UI。
- `app/src/androidTest/.../data/CancellableHttpTest.kt:19`：保留取消阻塞连接和后台关闭。增加所有官方 base/path/auth 的无外网合同用例，检查 3xx 不发送二次携钥请求。
- `app/src/androidTest/.../data/PersonalDataBackupTest.kt:132,206`：交替保存 A、B 的合成 Key/同名模型，重建后各自可读、删 A 不影响 B；导出的数据无任何合成密钥；旧版备份读回不会把 DeepSeek 的自动 Flash 配到 B。
- `InterfaceTest.kt:97`、`TranslationModelDialogTest.kt`、`AmiExperienceFlowTest.kt`：真实设置入口选择厂商、输入/清空模拟密钥、设定助手及翻译模型、返回后重开、从助手错误跳转；复测深色及大字。真实厂商鉴权/计费与无账号的合同测试分别计数。

### 持久工作流需求

模型支持本身需要持久化厂商选择、加密密钥、可选目录缓存以及完整译文。对话发包、分块翻译、工具在途状态和密钥明文都由当前操作拥有；没有新增跨设备重启自动重发、自动轮询模型厂商或重播歌单写入的用户需求。`core/harness/WeeklyPlaylistWorkflow.kt:47,60` 使用带到期时间的有界内存草稿和原生确认；即使切厂商也须以原生操作回执确认已提交动作。项目的 WorkManager 已用于导入、在线缓存和应用更新。持续优化工作由 Trellis 的任务、研究、逐项验证、缺口和本地提交记录接续；每轮留下一个可复现的下项，区别于在 Android 后台调度模型请求。持久后台任务的使用边界见 [Android 开发者文档](https://developer.android.com/develop/background-work/background-tasks/persistent)。

### 相关规范

`.trellis/spec/backend/quality-guidelines.md` 的 State And UI 和质量门、`error-handling.md` 的取消与数据隔离、`database-guidelines.md` 的备份兼容、`logging-guidelines.md` 的固定错误记录、`ami-experiences.md` 和 `harness-kernel.md` 的权限与真实回执，以及 `docs/DATA_BACKUP.md`。密文加密所用的 Android Keystore 密钥与厂商提供的 API Key 有不同的生命周期。[Android Keystore 文档](https://developer.android.com/privacy-and-security/keystore)

## Caveats / Not Found

此次为源码和规范研究，未发任何模型请求、未接触真实账号、密钥或模拟器。官方模型 ID、工具推理回传、模型列表及认证是否支持必须逐厂商核实；「兼容 OpenAI」本身不能证明助手工具回合或所有区域均可用。无真实服务凭据的验收应分别标明文档证据、协议夹具与未实测的生产路径。
