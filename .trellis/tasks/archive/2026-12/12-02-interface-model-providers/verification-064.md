# 0.6.4 分屏和模型设置验收

## 分屏与对话

在专用 Android 36 模拟器上把 AMI 与系统设置实际并排。AMI 任务先后为 478、639 和 347 dp 宽。0.6.3 中，背后的助手星形入口与面板透明顶栏的白色「我的体验」图标重叠，键盘展开时也可复现。面板现在沿用原透明操作行，打开时收起背后的入口，并保留原页面为它留出的空间。[旧版截图与坐标](../../../../../artifacts/interface-model-providers/multiwindow-063/report.md)

另用一首 111 字符的中英混排合成曲目复测。旧版专辑行的无障碍文本完整，加入助手后明细及「移除」操作名称均在第 64 字符处截断。设备侧选曲现保留完整曲名，发送给模型的字段仍按原预算限制，默认歌单名称和回执也各自保留长度约束。[原曲与选曲明细对照](../../../../../artifacts/interface-model-providers/multiwindow-063/report.md#超长中英文曲名)

同一设备覆盖安装 58 号包后，在 347 × 411 dp 窗口从专辑重新加入同一首歌。选曲明细六行完整显示到「Bells（完整演奏版）」，移除操作也包含全部 111 个字符，点按后计数清空。「我的体验」保持白色线条，面板展开及输入法出现时，原两处星形区的深色像素均由 260 降为 0。退出测试后读回原 52 首曲目、目录授权和系统显示设置。读屏验证范围为原生语义树。[同场景复验](../../../../../artifacts/interface-model-providers/multiwindow-064/report.md) · [长标题画面](../../../../../artifacts/interface-model-providers/multiwindow-064/long-review-preview.png)

## 模型选择与凭据

- 0.6.3 选择最后一项小米 MiMo 后，再打开厂商列表，当前选项不在视窗中。新版按已选厂商定位，原有排列次序和上下滚动均保留。[旧版仪器断言](../../../../../artifacts/interface-model-providers/064/provider-baseline.log)
- 可刷新的模型目录共用于助手和翻译，两者的选择、手填 ID 和未保存草稿分别管理。合法 ID `custom` 可直接选择。硅基流动的目录请求采用官方聊天筛选，升级时保留手填选择并重取分类后的缓存。[硅基流动目录参数](https://docs.siliconflow.cn/docs/api/models-get)
- 「测试翻译连接」使用当前翻译模型，含 DeepSeek 自动型号和快手接入点。测试期间重复点击合并，配置变化使旧结果失效。
- 模拟旧版在已有一轮对话时替换密钥，隔离目录中的 AtomicFile 无法写入。旧版实际保留了原密钥，却清空了三条可见消息。新版按写入结果处理历史，并在同一仓库的多个窗口之间协调读写。[旧版失败前后的消息断言](../../../../../artifacts/interface-model-providers/064/key-baseline.log)

## 签名升级与构建

交付 APK 为 `artifacts/AMI-Android-0.6.4.apk`，包名 `com.longzhousz.ami.music`，versionCode 58。最终 APK 的 SHA-256 为 `74be43ac3dcd094224df5f2187f31f5f7dcd51ccc89ab50f25549c1d1f351077`，签名证书与 0.6.3 相同。[构建身份](../../../../../artifacts/interface-model-providers/064/signed-build.json)

专用模拟器先在 0.6.3 选择小米。覆盖安装后首次安装时间与所选厂商均保留，设备读出的 APK 摘要与交付文件一致。同样的入口，旧版从 DeepSeek 开始显示，新版打开时小米的选中行已经可见。助手型号列表和「测试翻译连接」入口均在交付包上核对。[升级记录](../../../../../artifacts/interface-model-providers/064/upgrade.json) · [旧版列表](../../../../../artifacts/interface-model-providers/064/signed-provider-before.png) · [新版列表](../../../../../artifacts/interface-model-providers/064/signed-provider-after.png)

仓库 Wrapper 的 Spotless、detekt、JVM、Debug、仪器 APK、MusicPreview 和 Android lint 通过。JVM 共 323 项，零失败、零跳过。Android lint 为零错误、105 个警告。[编译与单测](../../../../../artifacts/interface-model-providers/064/compile-shipping.log) · [优化包与 lint](../../../../../artifacts/interface-model-providers/064/release-shipping.log) · [最终仪器包与 lint](../../../../../artifacts/interface-model-providers/064/glass-test-build.log)

交付代码的 22 项定向回归全部通过，覆盖助手关闭后的焦点、选歌建单、两份模型目录、厂商选择、翻译探测、密钥重试、跨窗口凭据隔离。向 Android AtomicFile 注入失败的测试中，Android 在成功读取旧密钥后会自行清掉临时条目，最终夹具兼容了该行为。模型请求均使用隔离夹具。[定向回归](../../../../../artifacts/interface-model-providers/064/targeted.log)

首次运行全套，5580 有一项系统返回断言失败，5592 另有键盘返回、玻璃截图和 Bridge 待确认检查失败。对两条返回用例，先等待目标 Android 窗口取得焦点，单次发出系统返回，再等待业务回调或窗口关闭。两台原测试设备分别复测三轮，均为 6/6。一台额外的临时模拟器在 Android SystemUI 无响应时未能取得窗口焦点，该轮计为失败并结束。[首次全套 5580](../../../../../artifacts/interface-model-providers/064/full-5580.log) · [首次全套 5592](../../../../../artifacts/interface-model-providers/064/full.log) · [5580 返回复测](../../../../../artifacts/interface-model-providers/064/back-emulator-5580-3.log) · [5592 返回复测](../../../../../artifacts/interface-model-providers/064/back-emulator-5592-3.log) · [临时模拟器记录](../../../../../artifacts/interface-model-providers/064/back-emulator-5596-1.log)

5592 的浅色玻璃失败截图只拍到红蓝底图，连菜单文字也未入帧。仪器夹具现等到独立的前景标记出现在系统截图，再对同一帧执行原有模糊断言。原失败设备连续三轮均通过浅色和深色检查。[原失败帧](../../../../../artifacts/interface-model-providers/064/glass-first-fail.png) · [复测结果](../../../../../artifacts/interface-model-providers/064/glass-5592-3.log) · [复测帧](../../../../../artifacts/interface-model-providers/064/glass-verified-light.png)

API 36 的 5580 专用模拟器使用修正后的仪器包完成全套 379/379，耗时 1,702 秒，包含原生 Bridge 待确认与恢复发现，以及上述两类系统窗口用例。[完整回归](../../../../../artifacts/interface-model-providers/064/final-full-5580.log)

5592 首轮为 375/379。除前述三项外，Bridge 待确认检查在原设备单跑仍连续三次超时。对保留真实 SAF 请求与生命周期的夹具做计时，两次 7 秒墙钟等待只分别推进了 2,176、2,096 毫秒 Compose 时间，尚未到达前台 3 秒扫描周期。再推进测试时钟 3.2 秒，分别在 68、75 毫秒后看到待确认文件及界面行，后续拒绝、进入后台和恢复确认均完成。测试现明确推进一轮虚拟扫描时间，并核验后台请求在恢复之前仍处于待处理状态。[时间与文件状态](../../../../../artifacts/interface-model-providers/064/bridge-debug/timing.csv)

最终仪器包在 5592 原失败设备上连续三次通过 Bridge 前后台回归，随后汇总核对同一仪器包在 5580 的完整运行结果，379/379 通过，耗时 630 秒。所有修改后的门禁再次通过。交付文件保留了实际用于同签升级和分屏验证的 APK。提交源码后再次打包，逐项解压比较，唯一发生变化的条目为 Gradle 嵌入的 Git 提交号，DEX、资源与清单均一致。[Bridge 复测](../../../../../artifacts/interface-model-providers/064/shipping-emulator-5592-3.log) · [最终全套](../../../../../artifacts/interface-model-providers/064/shipping-emulator-5580-1.log) · [最终门禁](../../../../../artifacts/interface-model-providers/064/complete-gates.log) · [两次构建对照](../../../../../artifacts/interface-model-providers/064/rebuild-comparison.json)
