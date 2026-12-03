# AMI 0.6.2 编辑器与封面文字验收

## 安装包

最终优化包为 `artifacts/AMI-Android-0.6.2.apk`，包名 `com.longzhousz.ami.music`，versionCode 56。文件 SHA-256 为 `e8a26ff789437ede63969224018619d269f23ccc8695adb69494ea4d4e030d70`。

在另一台 API 36 专用模拟器安装 0.6.1（55），在原生设置选择百炼并保存自定义助手模型。直接覆盖到最终交付的 0.6.2 后冷启动，从设置中读回完全相同的厂商和模型。两版证书一致，首次安装时间保持不变，设备 APK 摘要与交付文件相同。完成后恢复默认偏好。[独立覆盖安装记录](../../../../../artifacts/interface-model-providers/final-upgrade-nav/verification.json)

## 布局编辑

0.6.0 的 12 个编辑分区中，每个组件名称下都会显示英文内部标识。在「专辑与歌单」有四个名称已经足以区分的行仍显示了标识。修复后，列表、排序按钮和移动菜单用同一个中文名称，遇到同名组件才附上各自的标识。打开详情仍可查阅完整标识。来源与控件开关的整行可点击，读屏识别为单个具名开关，最小高度为 48 dp。[修复前分区截图](research/device-baseline.md) · [签名包的编辑器界面与详情](../../../../../artifacts/interface-model-providers/editor-journey.log)

定向模拟器测试用长中文快捷操作名称构造两种实际行高。测试通过真实拖动和无障碍菜单将同一组件移至另一组的目标之前、之后和空组内。另核对了重名展示、详情定位、点击开关标签或滑块仅改变一次，以及禁用期间的触摸。包含管理页返回和曲库双击在内的 6 个用例在 0.6.2 开发包通过。[定向操作](../../../../../artifacts/interface-model-providers/editor-tests.log)

## 封面文字

对真实渲染的 PNG 与同屏文字节点进行配对抽样。使用两张合成深浅棋盘封面，在同一首 Glass study B、相同暂停位置、1080 × 2400、字号 1.0 的条件下，再次采集专辑、全屏播放器和歌词画面。取样使用相邻背景和字形内部的像素，并保留原始坐标；表中的数值指各个文字区域的中位数。[方法、取样位置与原始证据](../../../../../artifacts/interface-model-providers/contrast/report.md)

播放器艺人、专辑信息与时长使用随主题变化的实色。跟随模式提高了后续歌词的可读性；靠近舞台边缘的文字随滚动渐隐。正在播放的专辑曲名沿用蓝色，随主题调整深浅。此轮对比度仅代表取样文字与对应背景。

| 测量项 | 原版 | 最终 0.6.2 |
| --- | ---: | ---: |
| 正在播放的曲名（同一选中态） | 4.16:1 | 6.90:1 |
| 专辑总时长 | 4.21:1 | 7.33:1 |
| 单曲时长 | 4.18:1 | 6.67:1 |
| 播放器艺人 | 4.31:1 | 7.01:1 |
| 中部下一行大歌词 | 2.74:1 | 4.44:1 |

最终包的可读位置取样分别达到普通文字 4.5:1、大歌词 3:1 的目标。下缘正在淡出的歌词单独取样为 2.86:1。真实手机、其他封面与系统高对比模式仍需独立测量。[最终实测环境与安装包摘要](../../../../../artifacts/interface-model-providers/contrast/after-062-shipping/environment.json) · [原始像素样本](../../../../../artifacts/interface-model-providers/contrast/after-062-shipping/samples.json)

## 曲库回顶

曲库跨标签双击在设备繁忙时会丢失刷新。专门的手势用例在首次导航回调中模拟超过系统双击间隔的延迟，再送入已经发生的第二次点击。旧包实际发起两次导航。修复后按有效抬手事件的时间判断双击，首次仍立即导航，下一次刷新。三次定向运行均观察到一次导航和一次刷新，读屏自定义刷新入口继续保留。[旧包复现](../../../../../artifacts/interface-model-providers/nav-red.log) · [新包定向复测](../../../../../artifacts/interface-model-providers/nav-green.log)

另一台模拟器上的连续回归仍记录过一次同页回顶失败。日志显示搜索栏未展开，仍能看到合成曲目第 33–47 行，列表停在中段。这项场景与已单独复现的回调计时问题分开跟踪。[现场状态](../../../../../artifacts/interface-model-providers/nav-diagnose.log)

## 构建

最终源码通过 `spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug`、`assembleDebugAndroidTest` 和 `assembleMusicPreview`。JVM 319/319，无失败或跳过，Android lint 报告 0 个错误、105 个警告。[质量检查](../../../../../artifacts/interface-model-providers/shipping062-gates.log)

API 36 专用模拟器完整执行最终 Debug 仪器套件，368/368 通过，耗时 681 秒。前一候选包完整回归 366/367，失败发生在后台播放测试等待旧媒体会话退出的准备阶段；该测试类在独立设备复跑 2/2 通过。最终套件的后台播放、系统返回和真实双击也均通过。[最终完整回归](../../../../../artifacts/interface-model-providers/shipping062-complete.log) · [前一候选包](../../../../../artifacts/interface-model-providers/062-complete.log) · [后台播放复跑](../../../../../artifacts/interface-model-providers/062-background.log)
