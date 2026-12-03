# AMI 0.6.3 曲库回顶验收

交付文件为 `artifacts/AMI-Android-0.6.3.apk`，包名 `com.longzhousz.ami.music`，versionCode 57，SHA-256 为 `b45e952869ef5ef2bd0ee390102f1ce8e414b465a3afbf7b517b748ebf069385`。

## 故障现场

在 0.6.2 签名包的本地曲库导入 48 段半秒的合成 FLAC，连同已有夹具共 52 首。滑动至列表中段，用两次真实 Android 触摸点击底部「曲库」，系统已收到两次抬手，列表仍停在中段。跨标签的单击对照保留了原阅读位置。[签名包基线](../../../../../artifacts/interface-model-providers/nav-release/result.json)

在仪器夹具中，失败时本地列表仍显示第 33–47 个合成项。仅保存在隔离诊断包内的内存记录表明，两次抬手相隔 186 毫秒，回调已正确识别双击，却沿用了旧的来源状态，将刷新发给了网易云。应用源码中的修复使导航栏回调随当前曲库及收藏来源更新。[失败现场](../../../../../artifacts/interface-model-providers/nav-diagnose.log) · [输入事件与来源读数](../../../../../artifacts/interface-model-providers/nav-probe/memory/01.events)

同页 5 次、从设置切回 5 次，0.6.2 的实际签名包均未回到首曲。在可直接读取 Android 抬手事件的轮次中，两次抬手相隔 97–189 毫秒。[系统输入时间戳](../../../../../artifacts/interface-model-providers/nav-release/timings.json)

## 回归

独立目录中，原版在模拟器复跑 8 次均将刷新发到错误的来源。仅修改来源回调后，内存记录与 UI 均确认了正确的本地回顶。移除所有诊断代码，连续运行 6 轮共 18 项定向检查，覆盖慢回调、空库导入后切换本地与网易云、收藏独立回顶和原单击保位流程。[红绿对照](../../../../../artifacts/interface-model-providers/nav-probe/findings.md)

在保留上述 52 首合成曲目的同一专用模拟器直接覆盖安装 0.6.3。首次安装时间和目录授权均保留，设备 APK 的 SHA-256 与交付文件一致。相同坐标真实双击，十轮两次抬手间隔为 97–181 毫秒。同一页 5/5、从设置切回 5/5，均恢复首行 Glass study B 和搜索入口。跨标签单击对照保留深处位置。[逐轮结果与截图](../../../../../artifacts/interface-model-providers/nav-release-063/result.md) · [同签升级](../../../../../artifacts/interface-model-providers/nav-release-063/upgrade.json)

最终签名包上，专辑实际排列为 Maple 74、Cedar 74。长按 Cedar 74、Maple 74，再添加一次 Cedar 74，助手保留两首及所选顺序，原暂停曲目保持不变。发送「把这些歌整理成歌单」，助手回执与系统文件选择器导出的备份均为 Cedar 74、Maple 74。已有同名测试歌单及成员保留，助手入口恢复原设置。[操作与回执](../../../../../artifacts/interface-model-providers/playlist-063/journey.json) · [导出曲序](../../../../../artifacts/interface-model-providers/playlist-063/official-export.json)

## Android 轮廓文字

在最终签名包开启 Android 36 的轮廓文字，按同样字体、曲目和位置复拍厂商选择器、艺人和歌词。厂商行的深色笔画出现白色衬边，艺人和当前歌词的浅色笔画出现黑边，对应字芯与邻边示例均达到 20.86:1；下一行半透明歌词的示例为 9.78:1。关闭开关后，厂商行恢复原始像素。以上是对应字芯与轮廓的抽样值。系统设置、字号与主题均已恢复。[像素与系统设置对照](../../../../../artifacts/interface-model-providers/high-contrast-063/report.md)

## 构建

仓库 Wrapper 的格式、detekt、JVM 测试、Android lint、Debug、仪器 APK 和 MusicPreview 打包通过。JVM 319/319，零失败、零跳过。Android lint 为 0 个错误、105 个警告。[构建记录](../../../../../artifacts/interface-model-providers/063-gates.log)

在保留原曲库的 API 36 专用模拟器上，使用最终 Debug 与仪器 APK 运行完整套件，369/369 通过，耗时 675 秒。[完整仪器测试](../../../../../artifacts/interface-model-providers/063-second-complete.log)

另一台 API 36 模拟器同包完整运行通过 368/369。唯一失败项是正在播放时通过助手预览移动「喜欢」按钮，随后在该设备单跑三次同样在预览状态断言失败。曲库来源和回顶相关用例在两台设备均通过。[第二台设备完整记录](../../../../../artifacts/interface-model-providers/063-complete.log) · [三次定向复测](../../../../../artifacts/interface-model-providers/063-preview-reruns.log)

失败发生在提交工具前：6 秒的静音测试曲进入下一轮播放，播放器已结束上一轮访问，撤销了在上一轮选中的按钮。仅将此布局用例的音频夹具延长至 60 秒，保留了真实播放与选中保护。原失败设备上，独立构建复测 3/3，再用主仓重新编译复测 3/3。生产 APK 摘要与上方记录相同。[原因与对照](../../../../../artifacts/interface-model-providers/preview-063/findings.md) · [主仓复测](../../../../../artifacts/interface-model-providers/preview-063/main-reruns.log)
