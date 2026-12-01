# 三批应用表面的材质核查

独立工作树以规划提交 `90427fa` 为基线，对照的助手测试版为 `0.5.11-test / 69`。下表记录源码中绘制角色和业务归属。设备上的前后截图、真实绘制对比度与帧时序待协调窗口采样。

| 批次与入口 | 表面绘制与动作归属 | 验收重点 |
| --- | --- | --- |
| 1 · 全屏播放、歌词 | 封面原图、歌词和进度沿用各自的绘制。主播放键保留实心和按下态，上一首、下一首等次级动作保持无框。悬浮工具用 `floating`。原生播放器拥有播放、进度与歌词语义。 | 合成长标题、长歌词和深浅封面，核对开合、歌词跟随和重排前后的播放进度。 |
| 1 · 助手、编辑与写入确认 | 上方两键各用 `floating`；长文使用 `panel` 和高对比次要前景。开窗从页面玻璃源按屏幕位置取样。命名和写入确认另开原生模态层。 | 棋盘／条纹底图上的面板慢拖、回弹、反向拖动与重新打开；检查边缘、握柄、两键和命中坐标。 |
| 2 · 本地／在线曲库、我喜欢 | 来源与视图分段用 `group`，选中标记绘制在组内。曲库封面架、红心封面墙和歌曲行沿用原生内容。浮动搜索、发现键保持单独触区。 | 滚动浅深封面经过分段与按钮；切换来源、刷新与长按排序。 |
| 2 · 专辑、离线／在线歌单详情 | 封面、图标、标题与虚拟化歌曲行保持清晰。歌曲行喜欢及更多控件沿用原有行语义。更多菜单使用当前屏幕位置的单个 `panel`。 | 一千项合成行滚动、选歌、红心与排序，核对稳定歌曲身份；核查行内采样数量。 |
| 3 · 迷你播放器与底栏 | 各自持有一个 `group`。导航选中标志使用主题填色；迷你播放与下一首直接在共享容器中绘制。缩略图仍为 46 dp、圆角 9 dp。 | 滚动经过双色封面，对照胶囊两端高光、选中移动和按钮可点击区域。 |
| 3 · 设置、聆听统计、搜索 | 设置组、原生菜单、日期选择和搜索输入采用文字面板或共享容器。搜索输入清除键使用父表面。统计卡片使用共享容器，图表及设置行保留原有点击和焦点行为。 | 输入、清除、返回、设置恢复，横屏大字下验证日期选择和主次文字对比。 |
| 3 · 队列、曲序、提示与其他弹层 | 队列保留弹窗自己的封面背景；曲序、歌单操作、命名、删除等使用原生对话框的 `panel`。同一容器的子按钮共享底面；最上层弹窗重建屏幕坐标采样。Snackbar 在单个表面内绘制。 | 滑动队列、返回、嵌套菜单、取消危险操作、读屏焦点与回执。系统授权与选文件由原生 Activity Result 处理。 |
| 3 · 手机网易云跟随、登录与系统接续 | 手机跟随入口沿用系统主题实色背景和权限说明对话框，取得媒体会话后复用播放器。登录、翻译模型、缓存清理和更新提示使用应用面板；系统文件、权限和安装页面由系统绘制。 | 系统返回能回到对应请求，取消或退出时确认回执正确，风险操作保留文字标签。 |

源码入口见[玻璃绘制](../../../app/src/main/java/com/longzhousz/ami/ui/LiquidGlass.kt)、[曲库分段](../../../app/src/main/java/com/longzhousz/ami/ui/LibraryShelf.kt)、[播放队列](../../../app/src/main/java/com/longzhousz/ami/ui/PlaybackQueueSheet.kt)和[手机跟随](../../../app/src/main/java/com/longzhousz/ami/PhonePlayerActivity.kt)。

## 对接布局编排

共用 `core.experience.ExperienceSpacing` 和 `ExperienceSurfaceRole` 的 `id`。间距档位 `compact / regular / spacious` 分别提供组内 `groupDp` 和组间 `sectionDp`，父容器只对可见子项分配间距。角色为 `plain / floating / group / panel / solid`。可编排容器可把解析后的角色传给 `GlassSurface(role = ...)`；默认自定义组可选 `Plain`。目录的属性验证、已存文档的缺省解释、页面适配和手工／助手编辑由布局实现接入。读取未知值的兼容逻辑留在同一布局所有者。

## 可复验夹具

- `ExperienceMaterialTest` 用纯白、纯黑和 2 dp 黑白条纹作底图。在三个玻璃角色上采集实际渲染的语义色与相邻底色，检查对比值至少 4.5∶1。独立验证同组子控件共享采样、缺少采样来源时面板的不透明回退，以及 `plain` 的透底结果。
- `LiquidGlassTest` 已有跨窗口双色边界、滚动光学图层、主题和背景动效的仪器夹具。手势与玻璃同时采样时，还需对照真实面板的移动、背景和按钮命中；单次静态渲染无法判定帧时序。
- 只连接一台专用测试模拟器时，定向命令为 `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.longzhousz.ami.ExperienceMaterialTest,com.longzhousz.ami.LiquidGlassTest --max-workers=1`。真实设备性能在相同优化构建、刷新率、数据和动作下比较，记录样本量、超出帧截止时间比例、P95 与轮次波动。

## 手势与集成验收

独立 Dialog 用真实布局位移带动面板和两键。握柄位于固定操作行，折叠标题或清空可编辑区后仍有关闭入口。消息区继续使用现有 LazyColumn。列表边界接管手势留待选字、IME、预测返回和读屏验证之后评估。短拖、回弹、关闭、取消及动画中断共用一个有界位移状态。应用绘制遮罩，跨窗口玻璃按实际屏幕位置取色。

`AmiExperienceFlowTest` 的夹具覆盖手指按住时面板和两键的位移、横向移动、回弹、快速收起、反向接住动画、列表中的旧消息和迟到回复、输入法和选区、焦点恢复、编辑子页返回，以及合成待确认操作的执行次数。`ExperienceChatHolderTest` 覆盖账号切换后的迟到输入和发送。`AssistantPanelBackdropTest` 在固定红蓝分界上按住面板，以实际像素核对采样位置，取消后再次核对原色。另一个用例区分遮罩上的长划和轻点。

合并布局实现时，将可编辑的 `AssistantLayoutHeader` 放进 `AssistantPanelDialog` 的内容槽。`availableHeight` 按系统安全区和键盘测量，可沿用布局分支的标题高度上限。设置内的管理入口保留 `manageOnly` 的访问和逐层返回条件。选中实例的焦点键沿用页面及稳定实例 ID，已有键盘焦点的原生控制传 `hasControlFocus = true`。布局分支已有的 `gap=tight/section` 分别保留 4/24 dp，`surface=card` 可映射为 `solid`，其余新角色和疏密值由同一份组属性目录列给手动编辑及助手。

### 协调窗口串行命令

在已配置 JDK 21、Android SDK 的集成工作树运行以下质量门。第一条包含 JVM 草稿用例，第二条编译仪器测试 APK。

```sh
./gradlew spotlessCheck detekt :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --max-workers=1
./gradlew :app:assembleDebugAndroidTest --max-workers=1
```

只连接一台已授权的专用 API 36 测试模拟器，打开软键盘及正常动画，再跑同一条仪器命令。若还连接了日常设备，可在指定专用目标上用下方 ADB 命令执行相同用例。

```sh
classes=com.longzhousz.ami.AmiExperienceFlowTest,com.longzhousz.ami.AssistantPanelBackdropTest,com.longzhousz.ami.ExperienceMaterialTest,com.longzhousz.ami.LiquidGlassTest,com.longzhousz.ami.ExperiencePlayerLayoutTest
./gradlew :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=$classes" --max-workers=1
```

```sh
adb -s "$AMI_TEST_SERIAL" install -r app/build/outputs/apk/debug/app-debug.apk
adb -s "$AMI_TEST_SERIAL" install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s "$AMI_TEST_SERIAL" shell am instrument -w -e class "$classes" com.longzhousz.ami.test/com.longzhousz.ami.RecoverySeedInstrumentation
```

本阶段独立运行 ktlint 1.8.0 检查全部 20 个变更 Kotlin 文件，以仓库配置和基线运行 detekt 1.23.8 检查其中 15 个生产源码文件，结果均通过。变更的 XML 解析、28 个文档相对链接和 Git 空白检查通过。模拟器仍需采集三个页面的基线与候选图、横屏 200% 字号与键盘、关闭系统动画时的收起及恢复。授权真机另测完整 TalkBack 操作、预测返回及相同刷新率下的帧数、超时帧占比、P95 和轮次波动。可见性、触控位置和对比度均以设备结果记录。
