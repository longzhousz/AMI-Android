# 0.6.5 助手型号能力与分屏输入验收

## 模型工具和纯文字

阿里云百炼在 0.6.4 可保存自填型号，却无法在该型号上关闭工具。0.6.5 的助手型号选择按厂商和完整 ID 在本机记住「允许此模型操作 AMI」。API 36 的签名候选中，用合成的目录外 ID 依次保存关闭和开启，每次退出重开均显示保存的状态。百川连接只显示文字对话与翻译说明。[旧版对照](../../../../../artifacts/interface-model-providers/065-ui/baseline.md) · [关闭后重开](../../../../../artifacts/interface-model-providers/065-ui/after-unknown-off.png)

使用离线 HTTP 回放核查 Chat Completions 和 LongCat Responses。纯文字请求保留相关页面和选歌上下文，省略工具定义及工具选择字段，使用简短的文字对话提示。未经请求的工具调用在写入历史或执行之前被拒绝。快手手填接入点开启工具时，两次请求使用同一完整接入点 ID，第二次带回第一次调用的标识和只读工具结果。没有使用厂商真实密钥，没有发起线上计费请求。

本机设置按厂商和精确型号隔离；相同厂商下两个大小写不同的自填 ID 分别保存选择，切换厂商、重建持有者和恢复个人备份都保留接收设备的设置。另一窗口在请求期间关闭工具后，旧回复被丢弃，新请求不带工具和旧历史。翻译配置保持有效；明确点播和从已选歌曲建单仍可在无密钥时走原生路径。

## 真实分屏输入

系统与 AMI 以 Android 分屏并排，AMI 窗口为 347 × 411 dp，系统字号为 200%。在旧包打开 Gboard 时，助手型号的文本框和操作从画面及语义树消失。修复后，助手和翻译的手填字段均可真实聚焦、输入和读回型号；实际点击 Gboard 的完成键后可以保存或取消。助手保存后重开读回合成 ID，翻译取消后恢复原型号。[助手旧版](../../../../../artifacts/interface-model-providers/065-ui/before-narrow-ime-preview.png) · [助手修复后](../../../../../artifacts/interface-model-providers/065-ui/after-chat-ime-preview.png) · [翻译修复后](../../../../../artifacts/interface-model-providers/065-ui/after-translation-ime-preview.png)

同条件下又复现了翻译风格编辑时只剩标题的问题；收起键盘才看到刚输入的文字。已用合成草稿、取消操作和原文摘要核对取证。[复现帧](../../../../../artifacts/interface-model-providers/065-ui/after-style-ime-preview.png)

另一台 API 36 模拟器在相同分屏与字号下复现了密钥和体验命名的遮挡。键盘弹出后只剩各自的标题，收起后才看到密钥掩码和虚构体验名。两处均取消，已恢复设备设置。[密钥输入现场](../../../../../artifacts/interface-model-providers/065-other/key-ime-preview.png) · [体验命名现场](../../../../../artifacts/interface-model-providers/065-other/name-ime-preview.png)

修复后，风格编辑继续支持换行。在真实分屏的 Gboard 中录入两行，当前光标行可见；一次系统返回后，保存、取消和恢复默认重新出现。取消并重开后，原有 65 字风格全文和摘要均匹配。[多行编辑](../../../../../artifacts/interface-model-providers/065-ui/style-candidate/final-style-ime-preview.png) · [原文核对](../../../../../artifacts/interface-model-providers/065-ui/style-candidate/style-compare.json)

## 自动化检查

首次静态检查指出助手型号选择器的圈复杂度过高；合并重复的紧凑布局分支后通过。首次包含体验命名恢复断言的完整运行发现，嵌套弹窗重建后名字为空。把草稿提升到持有命名状态的助手面板后，原失败用例在 5592 单跑通过，另有八项型号、风格和凭据编辑回归全部通过。[命名与存储失败重试](../../../../../artifacts/interface-model-providers/065-other/signed/AmiExperienceFlowTest.log) · [编辑器定向回归](../../../../../artifacts/interface-model-providers/065-other/signed/TranslationModelDialogTest.log)

最终源码运行 Spotless、detekt、Debug 及仪器包编译、全部 JVM 单测与 Android lint。JVM 共 329 项，零失败、零跳过；Android lint 为零错误、104 个警告。[构建与 JVM](../../../../../artifacts/interface-model-providers/065/shipping-debug.log) · [Android lint](../../../../../artifacts/interface-model-providers/065/shipping-lint.log)

最终代码在 API 36 专用模拟器 5580 上重新运行全部 386 项仪器测试，386 项通过，零失败、零跳过。此前修复草稿前的一轮执行了 386 项，仅命名恢复失败；更早的候选因加入风格修复而提前结束，不计通过。[最终完整回归](../../../../../artifacts/interface-model-providers/065/full-emulator-5580.log) · [修复前全套](../../../../../artifacts/interface-model-providers/065/pre-draft-fix-full-emulator-5580.log)

## 交付身份

APK 为 `artifacts/AMI-Android-0.6.5.apk`，包名 `com.longzhousz.ami.music`，versionCode 59，SHA-256 为 `2fae6986336ae338f87b15451f5ad5340da8cd8de7cc66466a0d1f56b4d72d5c`。APK 中的 Git 版本信息与本地源码提交 `47e907f` 匹配，证书与 0.6.4 相同。[签名与源码身份](../../../../../artifacts/interface-model-providers/065/signed-build.json)

5592 的独立安装由 0.6.4 直接覆盖到最终 0.6.5，首次安装时间保持不变；设备读取的已安装 APK 与交付文件逐字节摘要相同，阿里云百炼仍是用户选择的厂商。[升级前](../../../../../artifacts/interface-model-providers/065-other/signed/before.json) · [升级后](../../../../../artifacts/interface-model-providers/065-other/signed/after.json) · [升级后设置](../../../../../artifacts/interface-model-providers/065-other/signed/upgraded-settings.png)

在最终签名包上，密钥和体验命名编辑框均位于 y=132–336，Gboard 顶边在 y=394。分别输入了七个虚构密钥字符和十一个体验名称字符，截图确认掩码与光标可见。密钥按完成只收键盘，取消退出后未保存。体验名在两次实际字号配置更改后保留，取消并重开为空。5580 在最终字节上另行复测两种型号的真实键盘完成键及风格两行文本，操作后均恢复原配置。[5580 签名包交互记录](../../../../../artifacts/interface-model-providers/065-ui/final/report.md)

两台测试机的原设置均按实际流程恢复。[5592 签名包交互记录](../../../../../artifacts/interface-model-providers/065-other/signed/verification.md) · [密码框](../../../../../artifacts/interface-model-providers/065-other/signed/key-ime-preview.png) · [体验命名](../../../../../artifacts/interface-model-providers/065-other/signed/name-ime-preview.png)

本轮使用 API 36 专用模拟器与合成曲库。未测试各厂商的真实账号权益、线上模型回答质量、真机帧率、功耗、听感或原子岛。
