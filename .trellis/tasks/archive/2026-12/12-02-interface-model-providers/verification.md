# AMI 0.6.1 界面与模型验收

## 交付包与覆盖升级

| 项目 | 实测结果 |
| --- | --- |
| 应用 | AMI，`com.longzhousz.ami.music`，最低 Android 13 |
| 优化包 | `artifacts/AMI-Android-0.6.1.apk`，0.6.1，versionCode 55 |
| 安装包 SHA-256 | `f4fdf58f619991347ee5eb2bcfa761f508bce0fc05924e64812a9820a008a329` |
| 签名证书 SHA-256 | `238e0c33d7deebc6dd873ae8f0e844cf626b873f2ddf2ea8900d4916e2dd6f39` |

API 36 专用模拟器从 0.6.0（54）直接安装至 0.6.1（55）。首次安装时间保持一致，安装后的 APK 摘要与交付文件相同，原授权目录内两首合成曲目升级后可见。优化包上实际切换百炼与 DeepSeek，分别打开助手模型、翻译模型和对应的密钥页。另在输入翻译风格后旋转，确认草稿和保存操作可见，取消后再点击外部调用开关的标签，读回开关状态。深色主题与 200% 字号下复查了模型设置与厂商选择器。[安装核对](../../../../../artifacts/interface-model-providers/release-identity.json) · [操作记录](../../../../../artifacts/interface-model-providers/release-journey.log) · [深色大字](../../../../../artifacts/interface-model-providers/theme-journey.log)

## 界面审查

Impeccable 原生 Android 审查登记了所有固定入口，共 18 组页面、浮层与外部接续，其中一组属于旧构建。布局编辑器的 12 个分区已逐页打开。0.6.0 的基线包括空库与导入后曲库、播放器、歌词、队列、助手、偏好设置和周月年报告。在线账号内内容、OEM 系统界面、任意自定义布局组合与真机听感均超出这批截图的覆盖。[入口与问题清单](research/surface-audit.md) · [基线图集](research/device-baseline.md)

| 0.6.0 中的问题 | 0.6.1 的验证 |
| --- | --- |
| 登录中旋转会重新开始会话 | 合成网页登录到第二步，旋转后继续，退出并重开时隔离旧会话 |
| 文字与自动化开关各是一个目标；单选项内外均可操作 | 具名整行仅触发一次，保留禁用和选中状态；优化包实点文字后读回状态 |
| 翻译风格旋转后丢失，密钥写入失败后编辑器关闭 | 非敏感草稿与光标随活动重建恢复，输入框在横屏可滚动；密钥写入失败后在当前编辑器重试 |
| 年度概览中的日期难以精准点中 | 从月份打开日历后按 48dp 日期单元选中目标，横屏 200% 字号另作坐标验证 |
| 手动挑选模型时一次组合全部行 | 200 项目录下优先显示手动输入和当前选择，滚动后才组合远端项目 |

登录、日历与播放器的操作证据见[定向复测](research/login-calendar-runtime.md)。各项原始观察及修复定位见[静态清单](research/surface-audit.md)。

在同签升级的优化包重新走了专辑选曲建单。本地曲库没有「歌单」按钮，专辑歌曲两行均只有整行操作。以显示顺序的倒序长按 Cedar 74、Maple 74，随后再次添加 Cedar 74，助手保留两首和选中顺序，原先暂停的歌曲未被切换。用实际输入框发送「把这些歌整理成歌单」后，助手给出核对回执；独立导出的备份中，歌单的第 1 首为 Cedar 74，第 2 首为 Maple 74。[选曲与回执](../../../../../artifacts/interface-model-providers/playlist/journey.json) · [导出曲序](../../../../../artifacts/interface-model-providers/playlist/official-export.json)

优化包另以临时命名体验检查保存与删除。两次均先看见成功提示，保存后第 4.7 秒、删除后第 7.23 秒再次检查时提示都已消失，默认体验恢复。[提示复测](../../../../../artifacts/interface-model-providers/playlist/notices.json)

## 厂商和协议

21 个独立配置对应 20 家厂商。所有入口都有基于合成 HTTP 回放的普通对话和歌词翻译契约测试。17 个入口另测工具声明、返回和调用 ID，百川、面壁、商汤和 360 的通用文本入口仅启用对话与翻译。美团助手使用 Responses 协议。快手使用账号开通的推理接入点，讯飞使用服务对应的 APIPassword。[厂商与官方文档](research/providers.md) · [用户设置说明](../../../../../docs/USER_GUIDE.md)

回归覆盖了切换厂商后旧请求迟到、切回同一厂商、同名模型的译文缓存隔离、旧 DeepSeek 配置和旧备份恢复、备份排除凭据。Kimi 在当前会话按原角色保留完整的历史对话及工具回合，按轮裁剪，不将推理正文写入对话界面或备份。百炼和旧混元在附歌并带原生回执的第二轮请求中保留原助手及工具角色。免密钥建单途中切换厂商，已提交的结果仍保留，后续来源不再开始创建。本轮没有使用各厂商的真实账号、Key 或收费服务。

## 构建

通过 `spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug`、`assembleDebugAndroidTest` 和 `assembleMusicPreview`。JVM 319/319，零跳过。Android lint 为 0 个错误、105 个警告。[最终构建](../../../../../artifacts/interface-model-providers/shipping-gates.log)

首轮 API 36 未过滤仪器测试为 365/365。冻结 0.6.1 后在第二台同规格专用模拟器复测，363/365；两项分别在系统返回后立即检查管理页，以及在双击后立即检查曲库首屏。随后在该设备原包分三轮复跑，两项各自既有通过也有失败。0.6.2 的验证保留真实返回与真实双击，增加对编辑器可见、返回后消失、搜索和首曲完成布局的限时等待。[首次完整运行](../../../../../artifacts/interface-model-providers/full-preflight.log) · [冻结版本完整运行](../../../../../artifacts/interface-model-providers/full-final.log) · [三轮复测](../../../../../artifacts/interface-model-providers/061-two-reruns.log)
