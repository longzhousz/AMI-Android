# 三批应用表面的材质核查

规划基线为 `90427fa`（`0.5.11-test / 69`）。本表记录绘制角色、业务归属和静态检查阶段的结论。`0.5.12-test / 70` 的最终布局已合入至 `b2ee4d2`，构建结果、像素读数和前后图见[集成验收](verification-integration.md)。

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

源码入口见[玻璃绘制](../../../../../app/src/main/java/com/longzhousz/ami/ui/LiquidGlass.kt)、[曲库分段](../../../../../app/src/main/java/com/longzhousz/ami/ui/LibraryShelf.kt)、[播放队列](../../../../../app/src/main/java/com/longzhousz/ami/ui/PlaybackQueueSheet.kt)和[手机跟随](../../../../../app/src/main/java/com/longzhousz/ami/PhonePlayerActivity.kt)。

## 对接布局编排

布局目录、助手的 `configure`、原生编辑菜单和 Compose 都使用同一份组属性。编辑菜单显示实际 dp，渲染时按直接相邻的可见成员分配留白。

| 属性 | 可选值和效果 |
| --- | --- |
| `gap` | `tight / compact / regular / spacious / section` 对应 4 / 8 / 12 / 16 / 24 dp，缺省值为 12 dp。 |
| `sectionGap` | 相邻两个子组可选 `compact / regular / spacious`，对应 16 / 24 / 32 dp。`inherit` 沿用该父组的 `gap`。横排换行后仍按相邻关系分配留白。 |
| `surface` | `plain / floating / group / panel / solid`。旧值 `card` 保留实色卡片及嵌套卡片的原有内边距。 |

`inspect_page` 的 `measuredGroups` 返回该次渲染的行数和组内间距，以及生效的组间距与材质角色。详情可用 `instanceId` 单独读取。测量按页面、路由与布局修订隔离，退出助手访问时清除面板测量。

## 可复验夹具

- `ExperienceMaterialTest` 用纯白、纯黑和 2 dp 黑白条纹作底图。在三个玻璃角色上采集实际渲染的语义色与相邻底色，检查对比值至少 4.5∶1。独立验证同组子控件共享采样、缺少采样来源时面板的不透明回退，以及 `plain` 的透底结果。
- `LiquidGlassTest` 已有跨窗口双色边界、滚动光学图层、主题和背景动效的仪器夹具。手势与玻璃同时采样时，还需对照真实面板的移动、背景和按钮命中；单次静态渲染无法判定帧时序。
- 只连接一台专用测试模拟器时，定向命令为 `./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.longzhousz.ami.ExperienceMaterialTest,com.longzhousz.ami.LiquidGlassTest --max-workers=1`。真实设备性能在相同优化构建、刷新率、数据和动作下比较，记录样本量、超出帧截止时间比例、P95 与轮次波动。

## 手势与集成验收

独立 Dialog 用真实布局位移带动面板和两键。握柄位于固定操作行，折叠标题或清空可编辑区后仍有关闭入口。消息区继续使用现有 LazyColumn。列表边界接管手势留待选字、IME、预测返回和读屏验证之后评估。短拖、回弹、关闭、取消及动画中断共用一个有界位移状态。应用绘制遮罩，跨窗口玻璃按实际屏幕位置取色。

`AmiExperienceFlowTest` 的夹具覆盖手指按住时面板和两键的位移、横向移动、回弹、快速收起、反向接住动画、列表中的旧消息和迟到回复、输入法和选区、焦点恢复、编辑子页返回，以及合成待确认操作的执行次数。`ExperienceChatHolderTest` 覆盖账号切换后的迟到输入和发送。`AssistantPanelBackdropTest` 在固定红蓝分界上按住面板，以实际像素核对采样位置，取消后再次核对原色。另一个用例区分遮罩上的长划和轻点。

可编辑的标题与快捷操作位于对话区，最高使用可用高度的 28%，上限 160 dp。握柄、历史、输入框、管理和关闭入口由面板持有。设置内的原生管理入口支持助手停用后的布局恢复。选中实例的焦点键使用页面及稳定实例 ID，已有键盘焦点的原生控制复用自身目标。

| 自动化场景 | 用例 |
| --- | --- |
| 组内与组间距、隐藏与窄屏换行、旧卡片、手编与助手结果、五种角色像素 | `ExperienceGroupStyleTest`、`ExperienceGroupPlacementTest`、`ExperienceMaterialTest` |
| 组件目录分页、完整属性按实例读取、陈旧页面测量、草稿隔离与撤销 | `ExperienceLayoutWireTest`、`ExperiencePageSessionTest`、`ExperienceStateHolderTest`、`ExperienceChatHolderTest` |
| 移除助手标题后用固定握柄收起、重开续写与撤销、设置离线恢复 | `AmiExperienceFlowTest`、`ExperienceAssistantCompositionTest` |
| 播放器布局、进度可达、分组曲库搜索、曲架返回位置、一千首列表、队列、设置和统计插槽 | `ExperiencePlayerLayoutTest`、`ExperienceLibraryLayoutTest`、`SurfaceCompositionTest`、`ListeningStatsScreenTest` |
| 拖动采样、跨窗口玻璃、暗浅色与高频封面对比 | `AssistantPanelBackdropTest`、`LiquidGlassTest`、`ExperienceMaterialTest` |

### 协调窗口串行命令

在已配置 JDK 21、Android SDK 的集成工作树运行以下质量门。第一条包含上述全部 JVM 类，第二条编译仪器测试 APK 及独立的 AssistantTest 优化包。

```sh
./gradlew spotlessCheck detekt :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --max-workers=1
./gradlew :app:assembleDebugAndroidTest :app:assembleAssistantTest --max-workers=1
```

只连接一台已授权的专用 API 36 测试模拟器，打开软键盘及正常动画，再跑同一条仪器命令。若还连接了其他设备，只在已核对包名和证书的专用测试模拟器上用下方 ADB 命令执行相同用例。这 10 个类合计 58 个仪器用例，使用 Debug 目标和 RecoverySeedInstrumentation。

```sh
pkg=com.longzhousz.ami
classes="$pkg.AmiExperienceFlowTest,$pkg.AssistantPanelBackdropTest,$pkg.ExperienceMaterialTest,$pkg.LiquidGlassTest"
classes="$classes,$pkg.ExperiencePlayerLayoutTest,$pkg.ExperienceGroupPlacementTest,$pkg.ExperienceAssistantCompositionTest"
classes="$classes,$pkg.ExperienceLibraryLayoutTest,$pkg.SurfaceCompositionTest,$pkg.data.ListeningStatsScreenTest"
./gradlew :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=$classes" --max-workers=1
```

```sh
adb -s "$AMI_TEST_SERIAL" install -r app/build/outputs/apk/debug/app-debug.apk
adb -s "$AMI_TEST_SERIAL" install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s "$AMI_TEST_SERIAL" shell am instrument -w -e class "$classes" com.longzhousz.ami.test/com.longzhousz.ami.RecoverySeedInstrumentation
```

本次集成已用 JDK 21、Kotlin 2.2.21 和 JUnit 4.13.2 独立编译 `core/experience` 的 12 个生产文件，并运行该包全部 24 项测试。其中组样式 2 项、布局 12 项、表面插槽 2 项、布局树 8 项。相对规划基线变更的 61 个 Kotlin 文件通过独立 ktlint 1.8.0，44 个生产 Kotlin 文件通过独立 detekt 1.23.8（仓库配置及基线）。3 个变更 XML、28 个文档相对链接及 Git 空白检查通过。其后完整工程编译、JVM 和仪器结果以[最终集成记录](verification-integration.md)为准。

模拟器矩阵包括播放器、曲库和助手的基线与候选图，横屏 200% 字号与键盘，以及关闭动画后的收起与恢复。真机矩阵还包括完整 TalkBack 操作、预测返回及相同刷新率下的帧数、超时帧占比、P95 和轮次波动。
