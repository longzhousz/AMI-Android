# AMI 助手 harness 升级与开源运行时评估

## 目标

让用户能在同一段对话中先看音乐工具查到的结果，再准确操作其中一项。用同一组中文场景比较现有 Kotlin 会话循环和开源运行时，决定哪些部分值得在 AMI 中复用。

第一个场景是听歌时说「在网易云找三个《晴天》的现场版，先给我看看」。查询期间继续听当前歌曲。看到结果后说「放刚才第二首」，AMI 按上一轮实际展示的顺序找到对应版本。

## 实施前的能力与缺口

- 应用内助手声明了五个工具。会话已有调用次数上限、同轮写入去重和取消处理。当前只有写操作发布原生回执，只读轮次结束时显示 `no_operation`。跨轮摘要可引用刚添加的布局实例，尚未保留歌曲候选的结构化引用。[工具目录](../../../../../app/src/main/java/com/longzhousz/ami/ExperienceTools.kt#L6) · [会话收尾](../../../../../app/src/main/java/com/longzhousz/ami/ExperienceChatHolder.kt#L314) · [跨轮摘要](../../../../../app/src/main/java/com/longzhousz/ami/ExperienceChatHolder.kt#L367)
- 网易云全站搜索和在线播放已有原生业务入口。外部 Agent Bridge 把曲目列表和所选索引交给播放器，应用内助手有自己的工具目录和调用者身份。现有搜索页点歌时使用已载入的可用曲目组成队列。[搜索与播放](../../../../../app/src/main/java/com/longzhousz/ami/data/AgentActions.kt#L257) · [Bridge 权限](../../../../../docs/AGENT_BRIDGE.md) · [使用说明](../../../../../docs/USER_GUIDE.md)

## 首版范围与验收

应用内助手与外部 Agent Bridge 共用 `online.search`、`online.play` 背后的网易云查询和播放逻辑。助手从当前账号的原生候选中解析所选曲目，再交给已有播放入口。两个入口分别校验调用者与授权。SAF 交换目录、令牌和待确认请求由外部 Bridge 管理。用同一组合成曲目从两个入口选择同一版本，核对歌曲标识，并回归外部搜索所需的 `agentOnline` 和播放额外所需的 `agentPlayback`。[Bridge 动作与权限](../../../../../docs/AGENT_BRIDGE.md)

| 场景 | 可观察的结果 |
| --- | --- |
| 查询与呈现 | 固定曲库有三个同名版本时，对话按原生结果显示三项的序号、歌名、歌手和专辑。查询期间原先的歌曲按原队列继续播放或暂停。零结果时清楚说明。 |
| 跨轮选歌 | 「放刚才第二首」命中屏幕上第二项的歌曲标识。同一账号收起面板或取消未完成的重搜后，仍可在这段对话中选择上一批结果。账号已变、引用失效、序号越界或所选版本不可播放时提示原因，助手发起的替代播放次数为零。 |
| 动作与回执 | 播放权限和曲目可用性由原生执行时复核。同轮重复的写操作只执行一次，提交前取消可阻止执行。原生入口已接收播放请求时可报告「已提交」，播放器确认起播后才可报告「已开始播放」。 |
| 既有布局体验 | 「加个重听按钮」只编辑布局，「现在重听这句」按原生歌词时间跳转。「先看看」的预览及随后保存仍以实际保存回执为准。[应用内 Agent 契约](../../../../spec/backend/ami-experiences.md) |
| 开源运行时对照 | 在 AssistantTest 中用同一模型配置、工具、合成曲库与中文用例，对照现有循环和 Google ADK for Kotlin。记录用例通过数及总数、错误或重复执行次数、从发送到首个可用结果的耗时，以及同构建配置的优化 APK 体积差。注明测量环境、样本数和实测范围，给出采用或暂缓的理由。 |

候选只在有上限的会话内存中引用，按账号隔离。模型收到选歌所需的最少字段。外部交换协议、登录授权、原生播放和布局写入沿用各自的业务入口。正式版本发布、扩展音乐来源和跨会话长期记忆留待独立需求。

## 开源复用方向

- 手机端先评估 Google ADK for Kotlin 的会话、工具调度和按需加载技能的能力，复用现有 DeepSeek 接口。用 Agent Skills 的 `SKILL.md` 表达「找歌与播放」「编辑布局」。Koog 已有 DeepSeek 客户端，作为多模型方向的备选。[Google ADK for Kotlin](https://github.com/google/adk-kotlin) · [Agent Skills 规范](https://agentskills.io/specification) · [JetBrains Koog](https://github.com/JetBrains/koog)
- 开发机评估 Promptfoo，通过自定义脚本驱动同一套 Kotlin 执行逻辑。用固定曲目、工具回执和最终播放器状态判定结果。离线回放与真实模型的成绩分别记录。[Promptfoo 脚本接口](https://www.promptfoo.dev/docs/providers/custom-script/)

## 播放队列

沿用搜索页的队列规则。先按用户说的序号定位本批原始候选，再用本批已展示且可播放的候选组成队列，从所选版本起播。准备失败时保留原队列。
