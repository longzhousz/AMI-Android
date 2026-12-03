# Research: 中国模型厂商的文本生成和助手工具调用

- Query: AMI 应该如何给中国主流模型平台提供歌词翻译和具有本地工具的助手。
- Scope: mixed。核对厂商在中国市场提供的公开开发者接口、现有 AMI 请求与已知差异。
- Date: 2026-12-02。下表为当日官方文档核对，模型名是可核对的示例，所用账户的实际权限取决于开通的产品和地域。

## Findings

下表地址均为 HTTPS。除特别说明外，使用表中根地址加 `/chat/completions`，携带该平台自己的 Bearer API Key。表中“文本”表示生成普通文本，歌词翻译可据此实现，译文结构和逐行质量另需测试。工具指的是模型返回供 AMI 执行的自定义函数，和模型供应商自己提供的联网搜索等工具分开核验。

| 厂商和产品 | 中国区接口根地址、模型示例 | 文本及工具的实现条件 | 官方依据 |
| --- | --- | --- | --- |
| 深度求索 DeepSeek | `api.deepseek.com`，`deepseek-flash` | 文本、tools。现有配置关闭思考，与官方非思考模式示例一致。开思考时，携带工具的历史消息需要回传 reasoning_content。 | [工具调用](https://api-docs.deepseek.com/guides/tool_calls/) |
| 阿里云百炼 · 通义千问 | `dashscope.aliyuncs.com/compatible-mode/v1`；推荐业务空间的 `{WorkspaceId}.cn-beijing.maas.aliyuncs.com/compatible-mode/v1`。`qwen-plus` | 文本、tools。官方明确北京既有域名仍可用，允许省去业务空间输入。keys 区分地域。混合思考的百炼开关为布尔值 enable_thinking。 | [协议与迁移](https://help.aliyun.com/zh/model-studio/qwen-api-via-openai-chat-completions) · [工具](https://help.aliyun.com/zh/model-studio/qwen-function-calling) |
| 字节跳动 · 火山方舟豆包 | `ark.cn-beijing.volces.com/api/v3`，`doubao-seed-2-1-pro-260915`；也可配置账号已创建的推理接入点 | 文本、tools、role=tool 和真实调用 ID。使用数据面 API Key；控制面密钥和 Coding Plan 有不同的产品用途。 | [域名与鉴权](https://docs.volcengine.com/docs/ark/base-url-and-authentication?lang=zh) · [工具与示例模型](https://docs.volcengine.com/docs/ark/function-calling?lang=zh) |
| 百度智能云千帆 · 文心 | `qianfan.baidubce.com/v2`，ERNIE-4.5-Turbo-128K（模型入参取服务的 API 名称） | 文本、tools，使用千帆 v2 API Key。第二轮对应的调用 ID 必须与第一轮相同。账户开通与模型 ID 需要区分。 | [生成协议](https://cloud.baidu.com/doc/qianfan-api/s/wmwbl48n4) · [支持工具的模型](https://cloud.baidu.com/doc/qianfan/s/Jmh4sttph) |
| 腾讯云 TokenHub · 混元 | `tokenhub.tencentmaas.com/v1`，`hy4-flash` | 文本、tools，是新用户的广州接入服务。与旧混元、国际站分别存 key，按开通地域调用。 | [混元模型与工具](https://cloud.tencent.com/document/product/1823/132252) · [地域](https://cloud.tencent.com/document/product/1823/130078) |
| 腾讯云旧混元开放平台 | `api.hunyuan.cloud.tencent.com/v1`，`hunyuan-functioncall` | 官方提供函数调用和回填示例。腾讯迁移说明指出老服务可继续使用，新购及新增模型转 TokenHub。保留此项时须标注老用户。 | [迁移与调用示例](https://cloud.tencent.com/document/product/1729/111007) |
| 智谱 BigModel · GLM | `open.bigmodel.cn/api/paas/v4`，`glm-4.7-flash` | 文本、tools，工具策略用默认 auto。通用 API Key 独立于编程套餐入口。 | [根地址与鉴权](https://docs.bigmodel.cn/cn/api/introduction) · [模型能力](https://docs.bigmodel.cn/cn/guide/models/free/glm-4.7-flash) · [工具](https://docs.bigmodel.cn/cn/guide/capabilities/function-calling) |
| 月之暗面 · Kimi | `api.moonshot.cn/v1`，`kimi-k3.1-pro` | 文本、tools。此模型始终推理，省略 thinking，允许 reasoning_effort=low。多轮对话、工具回填要保留完整 assistant 消息中的 reasoning_content。 | [中国平台地址](https://platform.kimi.com/docs/get-api-key) · [思考协议](https://platform.kimi.com/docs/guide/use-thinking-models) · [自定义工具](https://platform.kimi.com/docs/guide/use-kimi-api-to-complete-tool-calls) |
| 稀宇科技 MiniMax | `api.minimax.cn/v1`，`MiniMax-M3.1-Flash` | 文本、tools。最新版国内页面给出新域名。最终文字在 content，M3.1 Flash 的推理在 reasoning_content；工具轮次要求保留对应完整 assistant 消息。 | [国内协议](https://platform.minimaxi.com/docs/api-reference/text-openai-api) · [模型能力](https://platform.minimaxi.com/docs/guides/text-generation) |
| 科大讯飞 · 星火 | `spark-api-open.xf-yun.com/v1`，`4.0Ultra` | 文本、tools。鉴权填该版本的 HTTP APIPassword。传 tool_calls_switch=true 让 tool_calls 以数组返回。Ultra 后台升级至 X1.5 快思考；默认关闭的内置搜索无需启用。 | [HTTP 接入与版本说明](https://www.xfyun.cn/doc/spark/HTTP调用文档.html) |
| 阶跃星辰 · Step | `api.stepfun.com/v1`，`step-3.5-flash` | 文本；平台与厂商模型仓库确认工具能力及境内 API 型号。平台专属工具返回细节和参数需用夹具和已授权请求验证。 | [国内平台](https://platform.stepfun.com/) · [官方模型与 API 名称](https://github.com/stepfun-ai/Step-3.5-Flash) |
| 小米 · MiMo | `api.xiaomimimo.com/v1`，`mimo-v2.6-pro` | 文本、tools。按量付费的官方独立入口。接口定义了 thinking.type；若选择思考，工具循环保留 reasoning_content。 | [首次调用与工具](https://mimo.mi.com/docs/zh-CN/quick-start/summary/first-api-call) · [兼容参数](https://mimo.mi.com/docs/zh-CN/api/chat/openai-api-post) |
| 美团 · LongCat | `api.longcat.chat/openai/v1`，`LongCat-2.5` | 文本。官方 Chat 页未给函数的完整字段；Responses 接口明确支持客户端函数，工具字段平铺在对象上，响应是 function_call，回传 function_call_output。若无 Chat 多轮证据，按官方 Responses 支持助手。列模型接口是主机上的 /v1/models。 | [Chat 及型号](https://longcat.chat/platform/docs/api/chat) · [Responses 工具协议](https://longcat.chat/platform/docs/api/responses) · [列表路径](https://longcat.chat/platform/docs/APIDocs.html) |
| 硅基流动 · SiliconCloud | `api.siliconflow.cn/v1`，`Pro/zai-org/GLM-5.1` | 文本、tools，是托管平台。模型参数为平台发行 ID，Key 由硅基流动接收；按托管模型的工具支持表筛选。 | [工具示例](https://docs.siliconflow.cn/docs/userguide/guides/function-calling) · [接口](https://docs.siliconflow.cn/docs/api/chat-completions-post) |
| 华为云 · ModelArts MaaS | `api.modelarts-maas.com/openai/v1`，贵阳预置自研 `openpangu-2.1-pro`，也提供 `deepseek-v4.1-flash-1017` | 国内 MaaS 使用 Bearer API Key；2026-11-15 发布的 openPangu-2.1-Pro 支持文本及 Function Call，接入范围为西南-贵阳一。部署和账号开通按服务区分。 | [国内接口和模型 ID](https://support.huaweicloud.com/model-call-maas/model-call-021.html) · [贵阳模型能力](https://support.huaweicloud.com/bulletin-maas/bulletin-maas-0001.html) |
| 华为云 · 盘古部署/专享推理服务 | `{部署的 endpoint}/api/v2/chat/completions`；V1 带 project_id 和 deployment_id | 凭证和地址依赖部署。第三方模型的 V2 接口可用该应用获准的 Bearer API Key；盘古原生模型、区域与函数协议应由目标部署的接口证据核验。 | [盘古 API 参考](https://support.huaweicloud.com/api-pangulm/A08_API参考-上线-pdf.pdf) · [第三方部署推理](https://support.huaweicloud.com/intl/en-us/usermanual-pangulm/pangulm_04_0525.html) |
| 百川智能 · 通用模型 | `api.baichuan-ai.com/v1`，`Baichuan4-Air`、`Baichuan4-Turbo` | 官方提供 API Key、文本协议和通用模型清单。智能体平台宣传的内置工具未证明通用文本端点的 AMI 自定义函数回填能力。 | [收费和型号](https://platform.baichuan-ai.com/prices) · [公开接口文档](https://platform.baichuan-ai.com/docs/overDue) · [当前接口导航](https://platform.baichuan-ai.com/docs-v2/api) |
| 面壁智能 · ModelBest | `api.modelbest.cn/v1`，`MiniCPM5-2B` | 官方有文本生成和个人 Key。公布的该模型能力表未写自定义函数。 | [平台](https://platform.modelbest.cn/console/) · [模型能力](https://platform.modelbest.cn/console/docs/models) |
| 零一万物 · Yi | 平台已于 2026-09-03 24:00 停止 API 调用 | 截至核对日应移出现役服务，历史示例页仍可被搜索。 | [厂商停止服务公告](https://platform.lingyiwanwu.com/assets/) |
| 商汤日日新 · SenseNova | TokenPlan 当前文本 `token.sensetime.com/api/v1`，`sensenova-6.8-flash-lite` | 官方列出对话根地址与当前模型，具体授权及工具字段依账号工作台开放情况。早期商量案例的合约和 Token Plan 专属图片模型均需区分。 | [Chat 接口](https://token.sensetime.com/docs/api-reference/endpoint/llm/chat) · [当前模型列表](https://token.sensetime.com/docs/guides/account/model-list) |
| 快手 · 可灵 | 可灵的公开生成能力包括视频；腾讯 TokenHub 为其一项官方托管渠道 | 没有找到可用作 AMI 文本助手的快手可灵官方 Chat Completions + 客户端工具调用契约。视频生成 API 不适合歌词逐行翻译。 | [腾讯云可灵生视频接口](https://www-sg.tencentcloud.com/zh/document/product/1300/83714) |

## Code patterns and verification

- chat 构造与重建 assistant 消息位于 `app/src/main/java/com/longzhousz/ami/data/ExperienceChatApi.kt:32` 和 `:62`。既有重建仅保留 content 和 tool_calls。启用 Kimi、MiniMax 时需在相同厂商和模型的活跃工具交换中原样回传必需字段，控制预算，避免把推理回显到 UI、写入持久化或发给另一个厂商。
- `data/DeepSeekApi.kt:24` 至 `:44` 把凭据与单一官方主机绑定。多供应商需要从同一配置快照取厂商、模型和密钥。网络层继续关闭跨站重定向，凭据按来源隔离；不可将旧 DeepSeek Key 自动用于任一新厂商。
- `data/TranslationClient.kt:94` 与 `:137` 在翻译与连通测试发送 DeepSeek 特有的 thinking 控制。`data/TranslationModelCatalog.kt:109` 默认先拉 /models，再用 DeepSeek 命名规则筛选。其余平台的固定模型、用户已获权接入点、专用 /models 路径及请求参数差异需要分别覆盖。
- 相关仓库规范为 `.trellis/spec/backend/error-handling.md`、`.trellis/spec/backend/logging-guidelines.md`、`.trellis/spec/backend/ami-experiences.md`。建议用离线真实形状的 HTTP 回放分别验证纯文本、双轮工具、错误、跨供应商并发切换、空 key、翻译解析；真实账号验收另记。预置模型需可变更，模型下线不应抽走无模型即可执行的本地助手路径。

## Caveats / Not Found

这是一份可修订的供应商与产品目录，无法把“主流”证明为某一份终身有效的名单。厂商公开文档证明的是接口契约；本轮未发送含私人内容或真实凭据的鉴权请求，不能作为账户可用性、译文质量或真实多轮测试结果。商汤、百川、华为盘古和面壁的尚缺证据按具体能力分别列出，待官方协议或授权测试补齐。将国内聚合服务接入不等于自研模型方的密钥与主机可以互换。

### 二次核查补充

- 快手旗下万擎提供面向应用的推理接入点。按量调用使用项目 API Key 和模型或接入点标识，与仅供指定开发工具使用的 Coding Plan 各自独立。可灵的视频能力属另一条产品线。[推理接入说明](https://www.streamlake.com/document/WANQING/me6yi4shauyxx5fhdtv) · [文本协议](https://www.streamlake.com/document/WANQING/me6z3u08sjus2mzplbj)
- 蚂蚁百灵开放平台提供文本对话和 Agent 工具能力，官方示例包含 Ling-3.0-flash，使用平台控制台签发的令牌。[百灵接口清单](https://developer.ant-ling.com/zh-CN/docs/api-reference/)
- 360 智脑平台提供聊天与模型目录，通用文本示例使用 `360gpt-pro`。自研默认模型的客户端函数往返仍需独立证实。[快速入门](https://ai.360.com/docs) · [聊天接口](https://ai.360.com/docs/413292007e0) · [模型清单](https://ai.360.com/docs/models)
