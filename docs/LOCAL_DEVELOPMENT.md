# 本地构建与 USB 真机调试

本工程可以在 Windows、macOS 或 Linux 上独立开发。将项目迁到电脑后，本地开发助手可以通过该电脑的 ADB 操作已授权的手机，不再需要云端隧道。

## 获取完整代码

当前仓库公开，可以直接克隆：

```sh
git clone https://github.com/longzhousz/AMI-Android.git
cd AMI-Android
git branch --show-current
```

输出应为 `main`。它包含当前版本及其依赖的全部前序改动，不需要逐个合并 PR。不能使用 Git 时，直接在 GitHub 默认分支选择 Code → Download ZIP。

已经克隆过且工作区干净时：

```sh
git fetch origin
git switch main
git pull --ff-only
```

## 工具链

| 项目 | 要求 |
| --- | --- |
| Java / Gradle JDK | JDK 21 |
| Gradle | 9.6.0，使用自带 Wrapper |
| Android Gradle Plugin | 9.4.1，Android Studio 版本需支持它 |
| Android SDK Platform | `platforms;android-37.0`，compile / target API 37 |
| Android Build Tools | `build-tools;36.0.0` |
| 最低运行系统 | Android 13 / API 33（AGSL 液态玻璃） |
| 手机连接 | `platform-tools` 中的 ADB |
| Python | Python 3，仅诊断脚本需要 |

无需 Rust、Node、NDK、云端代理或本地后端服务。普通音乐播放不需要 DeepSeek 密钥。

推荐在 Android Studio 打开**仓库根目录**，在 SDK Manager 安装以上 SDK 和工具，在 Gradle 设置中选 JDK 21，然后同步工程。首次下载 Gradle、插件与依赖需要网络；镜像、代理或 JDK 不匹配导致的同步失败应先处理环境，不要直接改项目的版本锁定。

命令行也可安装 SDK：

```sh
sdkmanager "platforms;android-37.0" "build-tools;36.0.0" "platform-tools"
sdkmanager --licenses
```

Windows 对应命令为 `sdkmanager.bat`。让 `JAVA_HOME` 指向 JDK 21，并将其 `bin` 与 SDK 的 `platform-tools` 加到 PATH。SDK 路径通过 `ANDROID_HOME` 或根目录 `local.properties` 提供；Android Studio 通常会生成后者。

以下仅为本机配置示例，不提交到 Git：

```properties
# Windows 使用正斜杠，盘符冒号转义以通过 Lint；替换为实际用户名与路径
sdk.dir=C\:/Users/YOUR_NAME/AppData/Local/Android/Sdk
```

macOS 常见路径为 `/Users/YOUR_NAME/Library/Android/sdk`，Linux 常见路径为 `/home/YOUR_NAME/Android/Sdk`，以实际安装位置为准。不要复制云端的 `/workspace` 路径或代理参数。

## 构建

macOS / Linux：

```sh
./gradlew --version
./gradlew spotlessCheck detekt testDebugUnitTest lintDebug assembleDebug
```

Windows PowerShell：

```powershell
.\gradlew.bat --version
.\gradlew.bat spotlessCheck detekt testDebugUnitTest lintDebug assembleDebug
```

可安装的调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。需要检查压缩、资源缩减后的行为时运行 `assemblePreview`，产物为 `app/build/outputs/apk/preview/app-preview.apk`。

| 构建类型 | 包名 | 适用场景 |
| --- | --- | --- |
| Debug | `com.longzhousz.ami` | Android Studio 调试、查看应用私有数据、定位封面读取 |
| Preview | `com.longzhousz.ami.preview` | 压缩版体验、系统媒体接入；不可调试 |
| Release | `com.longzhousz.ami` | 正式发行；默认产物未签名 |
| PhonePreview | `com.longzhousz.ami.phonepreview` | 只用手机的网易云随播，`assemblePhonePreview` |
| MusicPreview | `com.longzhousz.ami.music` | 0.6.0 起的在线版，`assembleMusicPreview`；0.3 起版本名与发布文件名不带 preview |
| AssistantTest | `com.longzhousz.ami.assistanttest` | AMI 助手的独立本地测试安装，`assembleAssistantTest` |
| NeteasePreview | `com.longzhousz.ami.neteasepreview` | 保留旧本地签名安装的构建类型，`assembleNeteasePreview` |
| CloudPreview | `com.longzhousz.ami.cloudpreview` | 历史 Windows 连接端试验，`assembleCloudPreview` |

当前云端交付使用 MusicPreview 包，输出为 `app/build/outputs/apk/musicPreview/app-musicPreview.apk`。0.3 起发布文件名为 `AMI-Android-<version>.apk`，标签为 `android-v<version>`，版本名不再附加 preview；0.2.14 及更早版本需手动覆盖安装一次。无需电脑服务、局域网权限或通知使用权；官方登录操作由用户在手机上完成，不通过 ADB 输入或导出登录凭据。详细流程与边界见 [使用说明](USER_GUIDE.md)。其余试验构建类型仍保留源码，历史使用和验证记录统一位于 [archive/](archive/README.md)。

在本地 `main` 运行 `./gradlew assembleAssistantTest`，产物在 `app/build/outputs/apk/assistantTest/`。安装名为 **AMI Test**，使用本机开发签名，拥有独立的曲库、文件夹授权和密钥设置，可与原版并存。正式更新入口由 MusicPreview 提供。验证后默认本地提交，推送与发布由用户另行授权。

Preview 使用本机开发签名。不同电脑或云端的开发签名通常不同，`adb install -r` 也不能绕过签名检查。Debug 与现有 Preview 包名不同，通常可以并存；如果手机已经有同包名的正式版，也要先核对签名。

**不要为了解决 `INSTALL_FAILED_UPDATE_INCOMPATIBLE` 卸载现有应用或清除数据。** 现有曲库、收藏、译文和文件夹授权在应用私有存储中，卸载会丢失。要覆盖现有 Preview，需另行安全取得原开发签名；本仓库不包含该密钥。可先保持现有 Preview，另装 Debug 并仅导入少量样本。

Release 签名仍使用 `AMI_KEYSTORE_PATH`、`AMI_KEYSTORE_PASSWORD`、`AMI_KEY_ALIAS`、`AMI_KEY_PASSWORD`。由你的安全环境提供这些变量，再运行 `assembleRelease`；密钥文件、密码与本机路径不进入仓库。本地调试不需要这些变量。

格式修正用 `spotlessApply`，提交前保留 `spotlessCheck` 与 `detekt` 通过；首次使用工具配置及既有问题基线见 [状态、检查与诊断](ENGINEERING.md)。个人数据迁移用 [备份恢复](DATA_BACKUP.md)，不复制整个私有数据库或凭据文件。

### 发布用的 MusicPreview

发布用的 MusicPreview 沿用原始 `debug.keystore`。它位于执行 Gradle 的机器上。临时 Cloud 每次先从 Secure File 恢复到构建用户的 `~/.android/debug.keystore`，权限设为 `600`。原证书的 SHA-256 指纹为 `238e0c33d7deebc6dd873ae8f0e844cf626b873f2ddf2ea8900d4916e2dd6f39`。

交付新包统一使用下面的签名工作流。本地复现某次构建时，先确认原密钥可用，再按该次工作流摘要传入两个版本参数，例如 `./gradlew assembleMusicPreview -PamiMusicVersionName=0.6.13 -PamiMusicVersionCode=67`。完成后用 `apksigner verify --print-certs app/build/outputs/apk/musicPreview/app-musicPreview.apk` 核对 APK 的证书指纹。省略两个参数的本地和 CI 检查构建沿用源码默认版本，不用于交付。

推送到 `main` 的变更涉及 `app/`、`shared/`、根目录 Gradle 构建脚本、`gradle.properties`、`gradle/` 或 Gradle Wrapper 时，GitHub Actions 自动运行 **Signed MusicPreview**。仅修改 Windows、CI 或文档时跳过 APK 签名，保留原有 Android 版本号。一次推送包含多个提交时，构建该次推送的最后一个提交。也可从 `main` 手动运行。签名作业使用 `music-preview-signing` 环境的加密 Secret `AMI_MUSIC_PREVIEW_KEYSTORE_B64`，部署分支应限制为 `main`。密钥仅在签名作业中恢复。无需从 GitHub 导出签名文件到开发机。

每次新建签名运行，`versionName` 的补丁号和 `versionCode` 随工作流运行号一起递增。第 33 次为 `0.6.12`（66），第 34 次为 `0.6.13`（67）。即使提交相同，也要用 **Run workflow** 新建运行。**Re-run jobs** 会复用旧编号，因此在签名前停止。失败或取消的运行可能导致跳号。调整主次版本或重建工作流时，先用最后一次交付的版本核对并更新编号基准。

交付前核对工作流的提交号和运行结果。工作流会检查密钥及 APK 的证书、包名 `com.longzhousz.ami.music` 和两个版本字段，并在运行摘要中记录版本、提交号和 APK 的 SHA-256。下载 `AMI-Android-signed-music-preview` 构建产物，解压后在同一目录执行 `sha256sum -c SHA256SUMS.txt`。日常打包不会公开 Release。正式发布使用签名包实际版本名对应的 `android-vX.Y.Z` 标签。

**正式发布前**，在版本号和源码确定后，针对同一提交运行完整的 `Android` 工作流。可在 Actions 选择 `main` 并保留所有输入默认值，或运行 `gh workflow run android.yml --ref main`。核对运行对应的提交、两项 `Device coverage`、优化包启动检查和原签名验签都通过后，再公开 Release。日常核心检查或只测设备的结果不能替代这次验证。

### 准备双端 Release 草稿

GitHub Release 只上传 Android 签名 APK 和 Windows x64 MSI。更新说明末尾的 SHA-256 区块列出两个附件的文件名和校验值。便携 ZIP、独立校验清单和证明文件留在对应的 Actions 运行里。GitHub 自动提供的源码下载链接仍会显示。

1. 选定同一个 `main` 提交，确认 **Signed MusicPreview** 和 **Windows** 均成功且各自的 `provenance` 通过。若其中一端未自动打包，在同一 `main` 提交上手动运行缺少的工作流。记录两个 Actions 运行链接中 `/runs/` 后的数字 ID，以及签名任务摘要中的 APK SHA-256。
2. 创建目标为该提交的 Release 草稿，使用 Android 版本对应的 `android-vX.Y.Z` 标签。写好更新说明，保留附件区为空。两端版本独立递增。
3. 在 `main` 上手动运行 **Android**，填写 `smoke_release_tag`（草稿标签）、`upload_apk_run_id`（签名运行 ID）、`upload_windows_run_id`（Windows 运行 ID）及 `upload_apk_sha256`（64 位小写十六进制）。需要验证覆盖安装时再填写 `upgrade_from_tag`。此入口包含一轮完整发布前检查，直接从 Actions 提取成品，无需提交临时 APK 或另跑全量。
4. 工作流在候选 APK 通过包名、版本、签名、来源验证和双系统启动检查后，核对 MSI 的来源与摘要。上传后下载复核两个文件及 GitHub 返回的 `digest`，再更新说明里的校验区块。重复运行会保留原文并复用已匹配的附件。草稿有额外附件、摘要冲突或标签指向其他提交时会停止，需检查草稿。
5. 工作流只更新草稿。确认所有检查成功、两个安装包和更新说明都正确后，再公开发布。不要手动添加 ZIP 或 TXT 附件。

### 核验双端安装包来源

交付前确认打包工作流的 `provenance` 任务成功。**Signed MusicPreview** 只在 `main` 签发 APK 证明。**Windows** 在主分支、Windows 标签和手动打包时为同版本的 MSI 与便携 ZIP 签发证明。独立任务只下载本次构建的工件，核对 SHA-256，再逐文件验证本次生成的证明和 [GitHub 上的记录](https://github.com/longzhousz/AMI-Android/attestations)。验证失败时工作流失败，即使已能下载工件也不要交付。PR 测试包和 Android 回归测试夹具不签发交付证明。

使用新版 [GitHub CLI](https://cli.github.com/) 登录后，在下载目录运行对应的命令。先解压 Actions 的外层工件，保留便携 ZIP 本身。将示例文件名换成实际文件名。以下命令核对 `main` 构建，检查指定版本时再加上 `--source-digest` 和完整的 Git 提交号。Windows 标签构建则把 `refs/heads/main` 换成实际的 `refs/tags/windows-vX.Y.Z`。

```sh
gh attestation verify app-musicPreview.apk --repo longzhousz/AMI-Android --signer-workflow longzhousz/AMI-Android/.github/workflows/music-preview.yml --source-ref refs/heads/main --deny-self-hosted-runners
gh attestation verify AMI-Windows-x64-X.Y.Z.msi --repo longzhousz/AMI-Android --signer-workflow longzhousz/AMI-Android/.github/workflows/windows.yml --source-ref refs/heads/main --deny-self-hosted-runners
gh attestation verify AMI-Windows-x64-X.Y.Z.zip --repo longzhousz/AMI-Android --signer-workflow longzhousz/AMI-Android/.github/workflows/windows.yml --source-ref refs/heads/main --deny-self-hosted-runners
```

如果网络无法下载 GitHub 的证明，可从同一次成功运行下载 `AMI-Android-provenance` 或 `AMI-Windows-provenance` 工件，解压后在上面的命令末尾加 `--bundle attestation.json`。Windows 两个包共用一份证明，仍需逐个验证。此方式核对签发时的仓库身份，首次获取信任根仍可能需要联网。

证明按文件内容匹配。Release 改名不影响验证，重新压缩 ZIP 会改变摘要。此前的历史版本没有补签。来源证明用于核实构建出处，Android 仍需校验证书，Windows 仍可能提示未知发布者。

## 连接 vivo X300 / OriginOS 7

1. 手机开启开发者选项与 USB 调试，通过可传数据的 USB 线连接电脑。
2. 手机解锁并确认电脑的调试授权。Windows 如无法识别设备，检查 ADB 驱动；Linux 检查 USB 设备权限。
3. 运行 `adb devices -l`，确认状态为 `device`。`unauthorized` 表示手机尚未确认授权，`offline` 也不能开始调试。
4. 后续命令将 `YOUR_SERIAL` 换成这一设备的序列号；连接多台设备时始终指定目标。

先检查手机上已有的安装，无需覆盖安装：

```sh
adb -s YOUR_SERIAL shell pm list packages com.longzhousz.ami
```

需要独立 Debug 安装时，确认包名与签名后执行：

```sh
adb -s YOUR_SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
adb -s YOUR_SERIAL shell am start -n com.longzhousz.ami/.MainActivity
```

在 Debug 应用中通过「设置 → 本地音乐 → 导入音乐」授权样本文件夹；旧 Preview 的 SAF 文件夹权限不会自动转给另一个包名。可以直接在 Android Studio 选择手机和 Debug 变体运行，或用可选的 scrcpy 查看/控制屏幕；ADB 本身已能截图、点击、滑动、读取界面与日志。

项目已有 UI 树助手，以下命令适用于当前屏幕：

```sh
python3 qa/ui.py YOUR_SERIAL dump
python3 qa/ui.py YOUR_SERIAL tap "设置"
```

Windows 安装 Python 3 后可将 `python3` 替换为 `py -3`。本地开发助手的终端也需能找到 `adb`。连接后它仍需读取当前界面再操作，不根据旧截图盲点。

## 无手机：本地模拟器与看图调试

没有真机时用 Android 模拟器验证布局、状态栏沉浸和交互路径；本地开发助手可以直接读取 ADB 截图、日志和 UI 树自查界面，不必依赖手机。先安装模拟器与系统镜像，CPU 架构按电脑选择：Apple Silicon 用 `arm64-v8a`，Intel / AMD 用 `x86_64`。

```sh
sdkmanager "emulator" "system-images;android-36;google_apis;arm64-v8a"
echo no | avdmanager create avd -n ami -k "system-images;android-36;google_apis;arm64-v8a" -d pixel_7
emulator -avd ami -no-boot-anim -no-audio -gpu auto
```

首次启动需要 1–3 分钟，序列号为 `emulator-5554`；连接多台设备时始终指定目标。构建、安装与启动与真机相同：

```sh
./gradlew assembleDebug
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5554 shell am start -W -n com.longzhousz.ami/.MainActivity
```

截图放已忽略的 `artifacts/`，查看界面文字与点击沿用 UI 树助手：

```sh
adb -s emulator-5554 exec-out sh -c 'sleep 2; screencap -p' > artifacts/emulator.png
python3 qa/ui.py emulator-5554 dump
```

模拟器只作为布局与流程证据：AGSL 液态玻璃的渲染、帧率、耗电和听感以真机为准，本机镜像也可能不支持 AGSL。`connectedDebugAndroidTest` 会重建夹具曲库，仍只在专用模拟器或独立测试安装上运行。关闭模拟器：

```sh
adb -s emulator-5554 emu kill
```

## 采集诊断

在线播放失败优先用手机完成：更新至最新版本，重试原歌曲，点击错误提示上的「复制诊断」；提示消失后可在播放页右上角「… → 复制播放诊断」复制。本曲没有音源失败记录时不显示入口。将文字交给开发者并说明官方 App 同账号、同网络是否可完整播放；不需要 ADB 或导出 Cookie。

先在手机播放一首待排查歌曲。在仓库根目录为**当前云端在线包**采集：

```sh
python3 .github/scripts/ami-device-check.py --serial YOUR_SERIAL --package com.longzhousz.ami.music --scenario snapshot --output artifacts/vivo-snapshot
python3 .github/scripts/ami-device-check.py --serial YOUR_SERIAL --package com.longzhousz.ami.music --scenario island --output artifacts/vivo-island
```

调试 Debug 时将 `--package` 改为 `com.longzhousz.ami`；其他安装先查实际包名。脚本只采集状态，不点击、不安装、不清数据、不替用户修改设置。`island` 是证据分类，不会自动判断原子岛成功。

熄屏播放采集使用同一包名，先由用户开始播放并熄屏，再运行：

```sh
python3 .github/scripts/ami-device-check.py --serial YOUR_SERIAL --package com.longzhousz.ami.music --scenario screen-off --duration 1800 --output artifacts/vivo-screen-off
```

蓝牙、来电与进程恢复使用 `--scenario bluetooth`、`call`、`recovery`。实际插拔耳机、接听电话或回收操作由用户执行，脚本只保存证据。标准媒体面板、厂商原子岛、真实耳机输出分别记录；USB 供电与调试会影响耗电观察。

针对原子岛的简单日志查看：

```sh
adb -s YOUR_SERIAL logcat -d -s AmiOriginOS
```

现有 Preview 不可使用 `run-as` 读取应用私有数据库。需要看私有封面文件或数据库时，使用独立 Debug 样本安装；不要要求 root 或以清数据换取可调试状态。缺图排查顺序见 [使用说明](USER_GUIDE.md#本地音乐与数据)。

采集产物放在 Git 已忽略的 `artifacts/`。系统日志可能带曲名、路径或其他应用信息，分享前检查内容。

## 自动化测试边界

JVM 单元测试和 Lint 无需手机；`AgentProtocol` 的规则变化用 `./gradlew testDebugUnitTest --tests '*AgentProtocolTest' --no-daemon` 验证，SAF 往返按下方专用设备要求执行。完整 `connectedDebugAndroidTest` 会写入夹具、清理/重建测试曲库并操作播放，应在专用模拟器或独立测试安装上运行，避免影响日常曲库。

只有一个专用测试设备连接时运行：

```sh
./gradlew connectedDebugAndroidTest
```

### GitHub Actions 测试范围

同仓库 PR 合并后，`Clean up merged branch` 自动清理来源分支。它保留 `main`、仓库默认分支、受保护分支、合并后有新提交的分支，以及仍被其他开放 PR 使用的分支。关闭未合并的 PR 不会删除分支。此流程独立于仓库设置中的自动删除开关。

仅改 `desktop/`、`.github/workflows/windows.yml` 或 `.github/scripts/windows-smoke.ps1` 时，PR 和 `main` 只跑 **Windows** 的平台检查与打包，同时修改文档或 Trellis 记录不影响这一规则。改动涉及 `shared/` 或公共构建脚本时，两端都会检查。Windows 构建仍需为多平台工程配置 Android SDK。

| 触发方式 | `Android` 工作流执行内容 |
| --- | --- |
| 涉及 Android 应用、共享代码、构建、桥接或非 Windows 专属 CI 的 PR | Debug 构建、静态检查、JVM 单元测试、桥接测试，以及 Android 13 和 17 各一次[核心设备测试](../.github/scripts/android-core-tests.txt) |
| 涉及上述范围的 `main` 推送 | 核对合并的 PR 和测试结果。确认文件树相同且所需任务全部通过时复用，否则执行一轮日常检查 |
| 每周日北京时间 04:17 | 检查上次周检后是否有触发过 `Android` 的 `main` 推送。有则跑全量，没有就结束，不编译也不启动模拟器 |
| 手动运行且输入留空、向 Release 草稿上传候选包 | 完整构建与检查、ADK 助手测试、双版本全部设备测试和启动检查 |
| 推送 `android-v*` 标签 | 优先复用同一提交在 `main` 上已通过的完整发布前检查，无法核实时跑全量 |
| 手动选择 `device_tests_only` | 仅双版本完整设备测试及覆盖核对 |
| 手动仅指定 `smoke_run_id` 或已发布的 `smoke_release_tag` | 仅验证已有安装包的启动和可选升级路径 |

日常取包直接从对应提交已通过来源验证的 **Signed MusicPreview** 或 **Windows** 运行下载，无需额外运行完整的 `Android` 工作流或创建标签。

发布前仍对待发布提交做一次完整检查。发布标签的 `plan` 只看同一仓库、同一提交在 `main` 上最近一次手动 `Android` 运行的最新尝试。它核对完整构建、ADK、桥接、两个系统的全部设备分组、覆盖核对及启动测试。全部通过时在摘要中链接原运行，省去重复全量。仅跑启动或设备测试、运行未完成、检查失败或记录缺失时自动跑全量。这里复用的是源码检查结果，交付文件仍须独立验签和验证来源。

日常检查并行运行 `build`（格式、静态检查和单元测试）、`lint` 和 `device-apks`（编译 Debug 与测试 APK）。两台模拟器同时启动，安装本次运行的同一对 APK，再用应用的测试运行器执行核心清单。

Android 和 Windows 各自核对同仓库合入 `main` 的 PR。工作流记录 PR 实际检出的临时合并提交，合并后将其 Git 文件树与推送的提交逐一比对。只有对应工作流最新一次运行及所需任务全部成功，才在摘要中链接原检查并复用结果。直接推送、合并内容变化、记录不全或 GitHub 查询失败时自动重新检查。Android 的 `plan` 显示 `reused` 时，后面的日常任务会显示跳过。主分支仍用自己的源码打包、验签并生成摘要，不使用 PR 的二进制文件。Windows 复用检查时仍对新 MSI 验证全新安装、移除下载文件后按产品码卸载、清除程序登记和保留用户数据。

核心清单覆盖真实启动、播放控制、扫描、收藏、队列、数据库迁移和备份恢复。每行使用 `完整类名#方法名`，同一份清单用于选择和核对用例。日常设备报告保留原始 `instrumentation.txt`，检查用例的开始、结束和运行器退出状态，再核对 XML 中每个用例恰好通过一次。模拟器等不到 APK 时先查看 `device-apks` 的结果。

全量模式在 Android 13（API 33）和 Android 17（API 37.0）上各跑一遍整套设备测试。每个版本由 AndroidJUnitRunner 分成 7 组（`shard 0` 至 `shard 6`），各组独立运行、保存报告。一组失败不会取消其他组。每个版本的第 0 组还会运行一次系统媒体键与进程回收检查。

在 Actions 中打开失败的 `Device tests` 任务，按 API 和组号查找 `device-test-results-<API>-<组号>`。需要复现某组时，可在专用模拟器上运行以下命令，将 `3` 换成对应组号。

```sh
./gradlew connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.numShards=7 -Pandroid.testInstrumentationRunnerArguments.shardIndex=3
```

同一提交遇到临时故障时，可选 **Re-run failed jobs**（或 `gh run rerun <运行编号> --failed`）。成功组的报告会保留。两项 `Device coverage` 分别核对各版本的 JUnit 报告与源码中的测试方法，缺组、漏测、重复、失败或跳过都不能通过。调整组数时，同步更新 `android.yml` 中的 `DEVICE_TEST_SHARDS` 和 `matrix.shard`。

Windows 使用 `gradlew.bat`。CI 另有需要 AOSP userdebug / root 的进程回收夹具，不要直接在零售版 X300 上运行整套 CI 主机脚本。当前自动化结果见 [播放流程](PLAYBACK_FLOW.md)，厂商能力边界见 [OriginOS 兼容性](ORIGINOS_COMPATIBILITY.md)。历史夹具原理见 [旧设备验证记录](archive/ANDROID_DEVICE_QA.md)。
