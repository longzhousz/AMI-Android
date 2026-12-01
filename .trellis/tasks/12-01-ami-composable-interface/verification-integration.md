# 可编排界面集成验收

集成分支 `codex/ami-composable-integration` 合入布局至 `b2ee4d2`。以下设备检查使用 API 36 的合成安装，JDK 21 和仓库 Gradle Wrapper，每次一个 worker。设备日志、原始截图及采样表保存在主工作树已忽略的 `artifacts/composable-interface-acceptance/`。

## 构建与仪器

- `spotlessCheck`、`detekt`、`:app:testDebugUnitTest`、`:app:lintDebug`、`:app:assembleDebug`、`:app:assembleDebugAndroidTest` 和启用 R8 的 `:app:assembleAssistantTest` 通过。JVM 45 个类共 283 项，跳过 0 项。detekt 零项，Lint 0 个错误、101 个警告。
- 首轮 58 项关键用例中 57 项通过。浅色共享玻璃组在黑色封面上显示错误提示时低于正文阈值，修复后的实测见下表。
- 修复并合入最终布局后，关键路径重跑 58/58，跳过 0。专用 AVD 为 `ami-ai-native-qa`，Debug 与测试包通过同签覆盖安装；仪器目标为 `com.longzhousz.ami`，runner 为 `RecoverySeedInstrumentation`。
- 最终 Debug 全套在同一专用模拟器连续运行 498.045 秒，331/331 通过，无失败、错误或跳过；58 项关键路径包含在全套内。最长布局的同一段测量代码用 32 个节点、深度 4、30 个样本记录中位数 310 µs、P95 411 µs。该数字只覆盖布局测量代码段。
- 新增的 2 个设备拖放用例均通过。使用测得的行位置与高度，把「喜欢」从一个组拖到另一组的「播放」之后，再移至「播放」之前及空组。按住时核对预告的目标与边，松手后验证只提交一次、实例父组与同组顺序正确。第二个用例通过原生菜单的无障碍点击执行相同操作。
- `quality-candidate.log`、`quality-final.log` 保存构建结果，`suite-final.txt` 和 `priority-final.txt` 分别保存完整与定向仪器终态，`final-drop.txt` 保存跨组拖放与菜单断言。布局分支的 311 项记录单独保存在[布局验收](verification-layout.md)。

## 颜色与拖动

| 场景 | 设备观测 |
| --- | --- |
| 播放时间和缓冲提示 | 使用修复前布局截图核出背景 `#31324C`、字芯 `#90919F`，为 3.98∶1。三处文字共用新的次级前景。修复后在相邻通勤底色 `#32334D` 实际绘制，字芯 `#F2F2F4`，均为 10.94∶1。原生播放器底图及较亮合成底也已测，九个样本最低 4.89∶1。 |
| 浅色错误文字 | 黑色封面、共享胶囊，错误文字从 4.36∶1 提升到 5.17∶1；修复后的文字为 `#63100C`，底色为 `#A3A3A3`。 |
| 角色和主题 | 白、黑、条纹三种合成底图，深浅两种主题，按浮动键、共享组、文字面板适用前景色采样，共 54 组。最低为深色主题白底共享组的错误文字 4.64∶1。嵌套共享、无底图实色回退、五个组材质及旧 card 的像素断言也通过。 |
| 弹窗跨窗口采样 | 红蓝分界位于屏幕 y=1237.46 px。按住握柄后，探针从 y=1035.5 移至 1418.5 px，颜色由 `#FFADAD` 变为 `#ADADFF`；取消后返回原坐标并恢复 `#FFADAD`。 |

`pixels/repair-pixels/` 保存修复后 60 张 PNG、6 份环境记录及相应 CSV。播放文字的九对图片在同一坐标比较有字帧和无字帧；54 组材质读数取实际绘制的语义色色块与相邻底色。修复前的整张布局图与读数为 `visual/timeline-before-layout.png` 和 `timeline-before-readout.txt`。

## 助手手势与输入

- 竖屏 1080×2400、420 dpi 下验证慢拖时面板和操作键一起移动，松手回弹，快速下划收起，反向拖动可中断收起动画。删除可编辑标题后仍可用固定握柄关闭，重新打开后草稿和撤销路径可用。
- 在旧消息中段滚动，收起后迟到回复到达，再打开时检查原消息 ID、阅读偏移、未发送文字和“查看新消息”。收起前后均可见第 3 至第 5 首及草稿「再给我找一首」，重开后出现“查看新消息”。两帧同坐标对照存于 `visual/assistant-reading-before-and-after.png`。原始帧在 `pixels/final-portrait/` 的 `panel-reading/`、`panel-handle/`、`panel-reverse/` 下，甩动图截在退场过渡中；关闭和焦点由仪器状态断言。
- 横屏 2400×1080、系统字号 2.0、显示软键盘。真实整屏图显示草稿、发送、关闭和握柄，系统返回先收键盘。再开键盘、改变选区、使用语义关闭并重新打开，文字和选区恢复。原图在 `pixels/final-landscape/panel-ime/`。另在系统动画倍率为 0 时复跑移除标题、收起、重开和撤销，通过 1 项。

## 优化包与升级基线

- 交付目标为 `com.longzhousz.ami.assistanttest`（AMI Test），版本 `0.5.12-test / 70`，最低 API 33、目标 API 37。R8 与资源缩减已启用。APK 共 6,549,178 字节，SHA-256 为 `53c87ec2bacc39cc550cce7eebd025248e76ed60f47b6b44dbdbbb73101a9435`。
- APK Signature Scheme v2 验签通过，证书 SHA-256 为 `238e0c33d7deebc6dd873ae8f0e844cf626b873f2ddf2ea8900d4916e2dd6f39`。
- 归档版本 69 的 SHA-256 为 `5e00c4b094307b9e287fbb0441efb784bb4099cb95d3930ab0e599d8dbf9f7af`，与版本 70 同证书。原专用模拟器的 69 号安装与归档文件摘要不同；升级验证在相同 API 36 AVD 配置的独立数据目录中从归档 APK 开始，串行只运行一个实例。普通用户安装与账号未参与。

覆盖安装使用 `adb install -r`。归档 69 和候选 70 的首次安装时间均为设备本地时间 `2026-12-01 23:19:51`，最后更新时间变为 `23:23:08`。强停、确认无进程后重新启动，Android 报告 `COLD`。冷启动后的曲库保留两张棋盘格合成专辑、目录持久读授权、暂停曲目、原收藏和助手入口。「我喜欢」仍能找到 Glass study A。设备上安装的 base.apk 与交付件 SHA-256 一致。升级详情见 `visual/69-to-70-upgrade.md`。验收临时实例已停止，原专用 `emulator-5580` 已恢复。

`visual/assistanttest-69-70-visual-comparison.png` 六图采用浅色主题，同曲目、同两张封面，上排 69，下排 70，列为曲库、播放器和助手。两版均暂停在 0:01 / 0:06，滑块停点及状态栏时钟略有差别。相同窗口下，70 的封面上移 10 px，曲名、作者和红心上移 21 px；助手新增固定握柄。六张完整原图为 `visual/{69,70}-{library,player,assistant}.png`，同目录保存安装身份和冷启动记录。

对两张优化包播放器截图，用 UI 树时间标签的相同屏幕边界复取背景主色与字芯。左时间的对比度从 3.86∶1 提升到 10.78∶1，右时间从 2.99∶1 提升到 6.81∶1。原始坐标、颜色和比值见 `visual/player-time-contrast.txt`。交付文件为主工作树 `artifacts/AMI-Android-0.5.12-test-70.apk`，复制后重新核对 APK 摘要及证书。

## 重跑

在集成工作树，使用 JDK 21 及本地 Android SDK。先按[关键路径清单](material-coverage.md)运行 58 项，再在同一专用测试模拟器上运行全部 Debug 用例。

```sh
./gradlew spotlessCheck detekt :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleAssistantTest --max-workers=1
adb -s "$AMI_TEST_SERIAL" shell am instrument -w -r com.longzhousz.ami.test/com.longzhousz.ami.RecoverySeedInstrumentation
```

需要保存新的原始像素时，给合成夹具传入独立编号；每次竖屏或横屏采样各用一个编号。

```sh
pkg=com.longzhousz.ami
classes="$pkg.ExperienceMaterialTest,$pkg.AssistantPanelBackdropTest,$pkg.ExperienceGroupPlacementTest,$pkg.PlayerTimelineContrastTest"
adb -s "$AMI_TEST_SERIAL" shell am instrument -w -r -e class "$classes" -e amiMaterialEvidence "$AMI_MATERIAL_RUN" com.longzhousz.ami.test/com.longzhousz.ami.RecoverySeedInstrumentation
adb -s "$AMI_TEST_SERIAL" exec-out run-as com.longzhousz.ami tar -cf - -C "files/qa/material/$AMI_MATERIAL_RUN" . > "$AMI_MATERIAL_RUN.tar"
```

## 验收边界

专用模拟器验证 Compose 语义、原生输入与窗口行为、像素和合成曲库。此轮没有授权真机的 TalkBack 全程播报、预测返回手势、刷新率对照、耗电、听感及真实线上账号写入证据。
