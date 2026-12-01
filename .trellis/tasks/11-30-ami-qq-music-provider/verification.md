# QQ 音乐授权核对

2026-11-30 核对腾讯公开开发资料。腾讯连连音乐服务在 `window.h5PanelSdk.qqMusic` 提供歌曲、歌手、点播和账号授权。授权页由腾讯连连小程序完成。文档中的免登录播放接口也属于该 SDK 的场景，无法据此确认独立 Android 客户端的权限。[腾讯连连音乐服务](https://cloud.tencent.com/document/product/1081/67456)

腾讯音速达提供搜索和播放能力，文档面向已开通产品的语聊平台，使用其应用和版权曲库。TME 音乐云提供合作方接入，公开介绍覆盖智能硬件和直播等合作场景。两者均需要具体产品范围的授权。AMI 当前只有网易云与本地接入的装配，没有上述产品的应用凭据或 Android 独立播放授权。[音速达产品概述](https://cloud.tencent.com/document/product/1592/76295) · [TME 音乐云](https://opencloud.tencentmusic.com/index)

| 能力 | 当前证据 | 启用条件 |
| --- | --- | --- |
| 同名版本搜索和按序号引用 | `assistantHarness` 变体的合成目录，常规 APK 未登记该来源 | 获准在 AMI 使用的目录接口、独立应用身份、明确的搜索和结果展示范围 |
| 解析与播放 | 合成提供方的目录只声明搜索，选中返回来源暂不可播 | 可用于 AMI 的授权解析接口、播放许可、相应曲目权益、测试账号与指定版本 |
| 退出与撤权 | 通用引用随访问轮次失效 | 真实回调或重新鉴权机制，以及正式会话的撤权回归 |
| 开源许可 | 本轮没有引入 QQ 依赖、第三方实现或服务端 | 若取得正式合作入口，核对 SDK 再分发条款及 AMI 代码许可 |

授权前保持此任务开放。真实验收应在独立 AssistantTest 中用同名不同版本验证选择与实际起播，撤权后复查旧引用。

## 2026-12-01 独立 Android 应用接入核对

AMI 当前尚未取得腾讯的应用级授权。QQ 浏览器的公开说明确认其播放器使用 QQ 音乐 Open API SDK。公开资料尚未确认 AMI 这类独立应用的申请条件、曲库范围和 APK 分发许可。腾讯云的音速达曲库面向直播、语聊和 KTV 等实时互动场景。[QQ 浏览器公开说明](https://privacy.tencent.com/document/priview/2491347092a64d7fa00cbc2bf68fbbbb?addressbar=hide) · [音速达接入指引](https://cloud.tencent.com/document/product/1592/77580)

可以从 QQ 音乐的官方联系方式咨询 Open API SDK 合作。爱听卓乐的卓乐云也列出手机 App 和个人开发者服务，是否能向 AMI 提供 QQ 音乐曲库及点播，需要由合作方确认。[QQ 音乐联系方式](https://www.tencentmusic.com/zh-cn/contact.html) · [卓乐云](https://cloud.ultimatemusic.cn/) · [爱听卓乐联系方式](https://www.ultimatemusic.cn/index.php/List/cid/126)

### 合作咨询文字

您好，我在维护 Android 音乐播放器 AMI，想为独立测试包 `com.longzhousz.ami.assistanttest` 申请 QQ 音乐曲库搜索和应用内按曲点播。用户会按歌名或艺人搜索，查看同名版本，并主动选择希望播放的一项。[AMI Android 项目](https://github.com/longzhousz/AMI-Android)

请问个人开发者能否申请这种接入？如支持，希望了解官方 SDK 或 API 文档、测试应用的申请入口、可使用的曲库和播放权限，以及 APK 随 GitHub 项目分发的条件。

### 恢复实现所需信息

取得官方文档和测试应用后，按已开通的范围登记能力。首先验证真实搜索、录音版本标识和查询授权。获准点播后，依据官方播放接口验证选中版本起播及撤权后旧引用失效。当前的 QQ 来源仍是隔离的搜索夹具，真实服务验收待完成。
