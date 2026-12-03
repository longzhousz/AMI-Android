# 0.6.6 曲库搜索与阅读位置验收

## 本地搜索

在签名的 0.6.5 上，320 dp 宽、200% 系统字号时，从第 4 张专辑打开搜索，输入 Maple 并点 Gboard 搜索键，收起搜索后第 1 张专辑占据了原位置。歌曲列表在深处搜索 Cedar，连续两次按系统返回，收起键盘和搜索后也丢失了原位置。浅色和深色下，输入框后方的专辑标题与提示文字叠在一起。[复现操作与截图](../../../../../artifacts/interface-model-providers/066-ui/report.md)

0.6.6 分别保存本地普通专辑、歌曲和收藏的浏览位置。换词时等待新查询，旧结果不能再触发播放、打开专辑或联网。清空或收起搜索恢复原位置，双击底部曲库仍会主动回顶。搜索框继续使用页面的玻璃材质，模糊时同时采样页面背景与下方列表。有内容时，输入框向无障碍服务提供搜索范围，清空是单独的操作。

首个签名候选上，320 dp、200% 字号的同一块 113 × 72 像素区域里，清晰水平边缘从 696 个降到 13 个。专辑封面收起搜索前后均位于 y=412，三首可见歌曲分别仍在 y=423、663、903。TalkBack 单次聚焦依次显示查询值、编辑框角色和搜索范围，切到清空按钮会另报「清空搜索」。同一候选向原生读屏节点请求选中 Maple 中的 apl，实际输入替换成功，但系统读回选区为 −1、−1。将范围描述移到编辑框内的放大镜后，输入值和选区由可编辑节点自身提供。[位置对照](../../../../../artifacts/interface-model-providers/066-ui/final/anchors.txt) · [TalkBack 屏幕语音输出](../../../../../artifacts/interface-model-providers/066-ui/dark-after/captions/caption-sequence.png) · [首个候选选区](../../../../../artifacts/interface-model-providers/066-ui/dark-after/selection/accessible-scope.txt)

真实 Android 编辑节点回归在同一模拟器、同一测试 APK 上做前后对照。原实现把选区起点读为 −1，修复后起止为 1、4，编辑值仍为 Maple，可以独立点击清空。覆盖输入值和作用范围的断言也通过。[修复前](../../../../../artifacts/interface-model-providers/066/before-cursor-emulator-5580.log) · [修复后](../../../../../artifacts/interface-model-providers/066/after-cursor-emulator-5580.log)

在最终交付字节上，5580 使用真实 Gboard 搜索，再收起搜索框，第 4 张专辑封面回到 y=430。歌曲列表的三行分别回到 y=428、668、908。TalkBack 开启时，把 Maple 的选区从 5、5 改为 1、4，原生节点读回 1、4；键入 Z 得到 MZe，恢复原词后光标回到末尾。聚焦编辑框可听取搜索范围，清空按钮可以单独聚焦。[最终包阅读位置](../../../../../artifacts/interface-model-providers/066-ui/delivered/light/anchors.txt) · [原生选区与实际输入](../../../../../artifacts/interface-model-providers/066-ui/delivered/dark/spoken/accessible-scope.txt) · [TalkBack 屏显语音](../../../../../artifacts/interface-model-providers/066-ui/delivered/dark/spoken/caption-sequence.png)

## 网易云搜索

个人搜索在同一账号内记住关键词、歌曲或专辑模式、结果位置。切页会取消读取，返回时继续查询，键盘保持收起。打开搜索按钮才请求输入焦点。退出账号、移除个人搜索入口后会清除对应查询。

使用本地模拟的网易云接口，从 40 张合成专辑的曲库深处搜索，继续到网络，打开未收藏的公开专辑。重建界面后仍停在该专辑，按返回先回到网络结果，再回到原本地关键词；收起搜索可见原来那张专辑。公开歌曲和专辑独立处理失败与重试；换号后不能打开上一账号的公开专辑。测试数据来自夹具，本轮没有使用真实网易云账号。

在上述跨来源流程中分别预览「隐藏网易云」与「移除网络搜索入口」，均立即回到本地的原词。界面重建后仍在本地，撤销预览后恢复可点的网络入口。[应用级往返与移除入口回归](../../../../../artifacts/interface-model-providers/066/final-handoff-e2e.log)

## 构建及回归

通过仓库 Wrapper 的 Spotless、detekt、Debug 构建、仪器测试构建和全部 329 项 JVM 测试。一次预检查发现本地曲库的两个组合函数复杂度超限，合并列表与网格共用的关键词位置选择后重新通过；保留原 detekt 基线和阈值。[最终构建日志](../../../../../artifacts/interface-model-providers/066/final-debug-recheck.log)

Android lint 完成，0 个错误、104 个警告，与上一版本数量相同。[lint 日志](../../../../../artifacts/interface-model-providers/066/final-lint-recheck.log)

早期完整运行在检查助手无密钥设置时受上轮中断遗留的合成凭据影响。该用例现在使用独立测试仓库，并在进入面板前确认初始无密钥。未清理设备或日常安装的数据。随后在 5580 上将这条路径与原生选区、跨来源往返一起复测，三项通过。两次提前停止的候选回归均未计入最终通过数。[早期失败记录](../../../../../artifacts/interface-model-providers/066/pre-cursor-stopped-full-5592.log)

最终源码在 Android 16（API 36）专用模拟器上完成全部 396 项仪器测试，396 项通过，零跳过。两台模拟器均只使用合成媒体与本地夹具。[最终完整回归](../../../../../artifacts/interface-model-providers/066/full-emulator-5592.log)

## 交付身份

优化签名 APK 为 `artifacts/AMI-Android-0.6.6.apk`，包名 `com.longzhousz.ami.music`，versionCode 60。APK 内嵌的 Git 提交为 `b8eadb5277d4a92a647e52910fc54cddb0e7c7f4`，证书与 0.6.5 相同，交付文件的 SHA-256 为 `28e5c474704899ab7b9bcfe9f30eaa2f2a9db60448818484059d0ce475c426ef`。[构建记录](../../../../../artifacts/interface-model-providers/066/final-release.log) · [证书与源码](../../../../../artifacts/interface-model-providers/066/signed-build.json)

在 5592 的独立安装上先启动 0.6.5，再以最终签名包直接覆盖至 0.6.6。启动成功，首次安装时间保持一致。从设备重新读出的 APK 摘要与交付字节一致，证书与上一版相同。[升级前](../../../../../artifacts/interface-model-providers/066/signed-upgrade-5592-before.json) · [升级后](../../../../../artifacts/interface-model-providers/066/signed-upgrade-5592-after.json)

## 收尾时的已知问题

在 5580 的首个 0.6.6 签名候选上，用方向键从播放器打开队列并按系统返回，输入焦点回到了原按钮。启用 TalkBack 后重复两次，播放器恢复，但无障碍焦点没有回到队列入口。另从「歌词选项」打开系统文件选择器，单次系统返回在部分轮次仍停留在选择器，未能确认取消后播放器的读屏焦点。两条路径均保留实测记录。[队列返回焦点与歌词文件选择器](../../../../../artifacts/interface-model-providers/067-focus/runs/20261203-062101-emulator-5580-accessibility-9580db/results.json)

本轮未验证各厂商真实账号的线上回答与权益，也未采集实体设备的听感、功耗或系统集成数据。
