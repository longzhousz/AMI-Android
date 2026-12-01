# QQ 音乐授权核对

2026-11-30 核对腾讯公开开发资料。腾讯连连音乐服务在 `window.h5PanelSdk.qqMusic` 提供歌曲、歌手、点播和账号授权。授权页由腾讯连连小程序完成。文档中的免登录播放接口也属于该 SDK 的场景，无法据此确认独立 Android 客户端的权限。[腾讯连连音乐服务](https://cloud.tencent.com/document/product/1081/67456)

腾讯音速达提供搜索和播放能力，文档面向已开通产品的语聊平台，使用其应用和版权曲库。TME 音乐云提供合作方接入，公开介绍覆盖智能硬件和直播等合作场景。两者均需要具体产品范围的授权。AMI 当前只有网易云与本地接入的装配，没有上述产品的应用凭据或 Android 独立播放授权。[音速达产品概述](https://cloud.tencent.com/document/product/1592/76295) · [TME 音乐云](https://opencloud.tencentmusic.com/index)

| 能力 | 当前证据 | 启用条件 |
| --- | --- | --- |
| 同名版本搜索和按序号引用 | `assistantHarness` 变体的合成目录，常规 APK 未登记该来源 | 获准在 AMI 使用的目录接口、独立应用身份、明确的搜索和结果展示范围 |
| 解析与播放 | 合成提供方的目录只声明搜索，选中返回来源暂不可播 | 可用于 AMI 的授权解析接口、播放许可、相应曲目权益、测试账号与指定版本 |
| 退出与撤权 | 通用引用随访问轮次失效 | 真实回调或重新鉴权机制，以及正式会话的撤权回归 |
| 开源许可 | 本轮没有引入 QQ 依赖、第三方实现或服务端 | 若取得正式合作入口，核对 SDK 再分发条款及 AMI 代码许可 |

当时的验收要求是在独立 AssistantTest 中用同名不同版本验证选择与 AMI 内起播，撤权后复查旧引用。

## 2026-12-01 独立 Android 应用接入核对

AMI 当前尚未取得腾讯的应用级授权。QQ 浏览器的公开说明确认其播放器使用 QQ 音乐 Open API SDK。公开资料尚未确认 AMI 这类独立应用的申请条件、曲库范围和 APK 分发许可。腾讯云的音速达曲库面向直播、语聊和 KTV 等实时互动场景。[QQ 浏览器公开说明](https://privacy.tencent.com/document/priview/2491347092a64d7fa00cbc2bf68fbbbb?addressbar=hide) · [音速达接入指引](https://cloud.tencent.com/document/product/1592/77580)

可以从 QQ 音乐的官方联系方式咨询 Open API SDK 合作。爱听卓乐的卓乐云也列出手机 App 和个人开发者服务，是否能向 AMI 提供 QQ 音乐曲库及点播，需要由合作方确认。[QQ 音乐联系方式](https://www.tencentmusic.com/zh-cn/contact.html) · [卓乐云](https://cloud.ultimatemusic.cn/) · [爱听卓乐联系方式](https://www.ultimatemusic.cn/index.php/List/cid/126)

### 合作咨询文字

您好，我在维护 Android 音乐播放器 AMI，想为独立测试包 `com.longzhousz.ami.assistanttest` 申请 QQ 音乐曲库搜索和应用内按曲点播。用户会按歌名或艺人搜索，查看同名版本，并主动选择希望播放的一项。[AMI Android 项目](https://github.com/longzhousz/AMI-Android)

请问个人开发者能否申请这种接入？如支持，希望了解官方 SDK 或 API 文档、测试应用的申请入口、可使用的曲库和播放权限，以及 APK 随 GitHub 项目分发的条件。

### 恢复实现所需信息

获准原生点播后，依据官方播放接口验证选中版本起播及撤权后旧引用失效。

## 2026-12-01 网页与个人 Skills 接入核对

- 实测未登录的官方网页。搜索「周杰伦 晴天」出现登录弹窗。歌曲详情页可查看曲目信息，点「播放」后跳到 QQ 音乐播放器并要求登录。[官方搜索页](https://y.qq.com/n/ryqq_v2/search?w=%E5%91%A8%E6%9D%B0%E4%BC%A6%20%E6%99%B4%E5%A4%A9) · [《晴天》歌曲页](https://y.qq.com/n/ryqq_v2/songDetail/0039MnYb0qxYhV)
- QQ 音乐官网支持个人登录获取 Skills API Key。公开契约允许个人音乐查询，歌名和歌手用于展示，`songMid` 区分版本，`songH5Url` 指向官方详情页。实测官方短链接重定向至同一首歌曲。网关在无 Key 或无效测试 Key 时返回 HTTP 200 和 `ret=11534343`，实现将其作为凭据拒绝并使旧批次失效。[Skills 官网](https://y.qq.com/n/ryqq_v2/qqmusic_skills) · [查歌接口](https://github.com/tencentmusic/qqmusic-skills/blob/main/qqmusic/discover.md) · [Skills 仓库许可](https://github.com/tencentmusic/qqmusic-skills/blob/main/LICENSE)
- QPlay IPC Android 的接入指南要求提交应用信息并取得审批后的 AppID。AMI Test 选用个人 Skills 查询和官方歌曲页，AMI 内原生播放待接入相应授权接口。[IPC Android 接入指南](https://y.qq.com/music_developer/#/docs/qplayaidl%23/guide)

### 0.5.9-test 验收

- 仓库 Wrapper 执行 `spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug`、`assembleDebugAndroidTest` 和 `assembleAssistantTest`，均通过。JVM 235 项。API 36 专用模拟器 14 项仪器测试通过。
- 新用例覆盖官方请求格式、同名不同 ID、响应大小、拒绝重定向、授权错误、凭据轮换、回包隔离、批次选中项与 Compose 点按。验证搜索结果对应到正确的歌曲页，作用在已展示批次。模型数据省略 Key、歌曲 ID 和页面 URL。
- 优化测试包 `artifacts/AMI-Android-0.5.9-test-67.apk` 共 6,366,186 字节，SHA-256 为 `cb57119e2728273e7e3ba5792d1ab8dc7307e9cff9b97655c20e0b549009180b`。DEX 包含官方搜索端点，合成 QQ 夹具只在专用夹具变体。模拟器从同包名、同签名的 0.5.8-test 覆盖安装，保留首次安装时间。已打开 QQ 音乐 Skills 设置，确认官网入口、初始未保存状态和密码输入控件。个人 Key 的搜索及跳转实测见下方。

## 2026-12-01 网页登录与 AMI 原生播放

- AMI 的网易云流程使用应用内官方页面的登录态。播放准备还会核对曲目权益、解析当前账号可用的音频源，再提交给 Media3。[网易云登录](../../../../../app/src/main/java/com/longzhousz/ami/NeteaseLoginActivity.kt) · [播放准备](../../../../../app/src/main/java/com/longzhousz/ami/data/CloudMusic.kt)
- QQ 音乐 QPlay Auth 明确支持 H5 用户授权。接入方先注册并获批应用 AppID 和 AppKey，用户再在官方界面同意授权，回调返回给该应用的授权结果。公开资料中的普通官网登录态可用于网页播放器，AMI 原生播放还需要适用的曲流接口及授权。[QPlay Auth 登录鉴权](https://y.qq.com/music_developer/#/docs/openid%23/overview)
- QQ 音乐 OpenAPI 的接入说明当前排除个人开发者申请，并按合作应用及用户权益判定能否返回播放链接。本次核对的是官方文档与 AMI 现有代码，暂无带授权的 QQ 音乐原生起播证据。[OpenAPI 方案概述](https://y.qq.com/music_developer/#/docs/openapi%23/overview)

## 2026-12-01 个人 Key 真实搜索

- 用户在 API 36 模拟器的 AMI Test 0.5.9-test 中保存个人 Key。通过真实 DeepSeek 对话查询 QQ 音乐的 Hotel California，原生结果展示三项，第二项标明 1994 年现场版本。首次 DeepSeek 对话中断，重试后搜索成功。
- 点第二项「在 QQ 音乐打开」后，Android 启动 Chrome。模拟器的 Chrome 首次使用界面要求用户继续，未完成目标歌曲页的核对和实际播放。候选顺序及对应页面选择另由现有夹具覆盖。
- 用户确认保存后，重新发起含艺人名 Eagles 的查询，得到 3 条 QQ 音乐原生结果，第 2 项仍为《Hotel California (Live On MTV, 1994)》。点击该项再次启动 Chrome，页面停在首次使用的服务条款提示。
- 用户完成 Chrome 首次设置后，在同一模拟器再次点击第 2 项。QQ 音乐官方移动页面显示《Hotel California (Live On MTV, 1994)》和歌手 Eagles，和选中的结果一致。点网页的「播放歌曲」后按钮切为「暂停播放」，Android 检测到 Chrome 的音频轨启动，3 秒后仍为活动状态。暂停后按钮恢复为「播放歌曲」。

## 2026-12-01 结项

结论为 **无法完成**。查歌、对应版本跳转及官方网页起播已验证。当前权限无法完成 AMI 原生播放及 QQ 个人歌单、红心读取。 用户确认按这个结果结项。
