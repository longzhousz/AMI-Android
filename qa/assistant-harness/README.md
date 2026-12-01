# AMI 架构对照回放

固定生产源码为 `14f1a8158f777c353d9e3a77b825f48bac0de130`，AssistantTest 为 `0.5.10-test / 68`，应用 ID 为 `com.longzhousz.ami.assistanttest`。比较时在两个源码工作树使用同一份回放夹具和采样器，记录夹具提交与两侧生产源码提交。用 JDK 21 和仓库 Wrapper 构建启用 R8 与资源缩减的 AssistantTest。实验包只安装到已分配的专用模拟器。

## 复跑离线查歌与播放

在仓库根目录执行。先将 `AMI_HARNESS_EMULATOR` 设置为自己获分配的专用模拟器序列号，核对 AVD 名称。目标和测试 APK 都以 `apksigner verify --print-certs` 核对证书，再用 `aapt2 dump badging` 核对包名。本轮版本的证书见[当前交接](../../docs/LOCAL_HANDOFF.md)。

```sh
./gradlew -PamiAssistantHarnessInstrument=true -PamiAssistantAdk=false \
  assembleAssistantTest assembleAssistantTestAndroidTest

adb -s "$AMI_HARNESS_EMULATOR" emu avd name
adb -s "$AMI_HARNESS_EMULATOR" install -r app/build/outputs/apk/assistantTest/AMI-Android-0.5.10-test.apk
adb -s "$AMI_HARNESS_EMULATOR" install -r app/build/outputs/apk/androidTest/assistantTest/app-assistantTest-androidTest.apk
adb -s "$AMI_HARNESS_EMULATOR" shell pm list instrumentation

mkdir -p artifacts/architecture-evidence
export AMI_HARNESS_RUNTIME=kotlin AMI_HARNESS_MODE=offline
AMI_HARNESS_CASE=search_then_select python3 qa/assistant-harness/instrument.py assistant-harness \
  > artifacts/architecture-evidence/search-then-select.json
python3 - artifacts/architecture-evidence/search-then-select.json <<'PY'
import json
from pathlib import Path
import sys

report = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))
assert report["total"] == report["passed"] == 1
assert all(report[key] == 0 for key in ("failed", "skipped", "timedOut", "duplicateExecutions"))
case, = report["cases"]
assert case["case"] == "search_then_select"
assert case["mediaStarted"] and case["nativePlaySubmissions"] == 1
assert case["playProgressUs"] >= case["playAdoptedUs"] >= 0
assert len(case["firstResultUs"]) == len(case["settledUs"]) == 2
print("search_then_select: passed")
PY
```

`pm list instrumentation` 应显示 `com.longzhousz.ami.assistanttest.test/com.longzhousz.ami.AssistantHarnessInstrumentation`，目标为 `com.longzhousz.ami.assistanttest`。该 Gradle 开关会切换仪器测试源集。构建常规 Android 测试时使用默认配置。省略 `AMI_HARNESS_CASE` 会运行原有离线 16 项，Promptfoo 配置沿用该入口。检查 JSON 里的通过、失败、跳过和超时计数，命令成功生成报告只表明收到了结果。上位机超时或收不到完整报告时记录一次无效运行。

`AMI_HARNESS_REPEATS` 默认为 `1`，范围为 `1` 到 `21`。重复时须指定一个离线场景 ID。主机校验回传的模式、运行时、场景和重复数。

## 场景与取样终点

| 场景 | 合成输入与核对 |
| --- | --- |
| A01 `search_then_select` | 固定三条同名网易云候选，两首可播，一首不可用。查歌期间保持含同一媒体 ID 两次的有序队列，用户下一轮明确播放第二首时，核对固定媒体 ID 与完整有序队列。`refreshed_batch` 核对过期选择，`duplicate_play` 核对重复调用只提交一次。 |
| A02 `search_then_select`、`local_selection`、`query_only_provider` | 网易云查询和音频由同一固定合成数据驱动，本地使用仓库六秒合成 FLAC。两条原生路径都验证目标队列与位置推进。QQ 查询夹具核对候选和选中回执，原生播放提交为零。实际外部接续需在有授权的安装点开对应官方歌曲页并核对前台目标。 |
| A03 `favorite_ui_and_assistant` | 两个初始未收藏的本地 ID。助手对查歌结果发起 `favorite_set(true)`。测试在执行边界等待，调用 Compose 红心控件使用的 `AmiViewModel.favorite` 切换另一首，等待列表发布，然后放行助手。助手读回 `liked=true`，公开列表、ID 索引、SQLite 与新建仓库从磁盘加载的结果都应包含两首。回执与意图按次计数。同一 ID 竞争、写入中断与查询次数交给曲库子任务。 |
| A04 长本地歌单 | 按 1、100、1,000 首固定有序 `track-0000` 系列生成。记录标准化的授权根数、逐文档授权、源与播放 URI 是否一致、撤权位置和选中序号。常用两树对照用 1,000 首全部可读、恰两棵授权根、零逐文档目标的同一起点。 |
| A05 历史与返回 | 使用固定消息 ID 与内容，可以重复文本。记录实际短／长会话长度、可见消息 ID 和偏移、焦点、返回页，以及固定新增消息和操作次序。帧窗口随操作一起记录。 |
| A06 在线队列重启 | 同一合成账号，按 1、100、1,000 首三种规模生成有序 A/B 两份。长队列固定重叠歌曲和同 ID 的不同出现位置，记录选中序号、起始位置、终止切点及冷读取的完整结果。每个切点从同一预置状态重建。 |

A01/A02 使用 [`AssistantHarnessFixture`](../../app/src/assistantHarness/kotlin/com/longzhousz/ami/AssistantHarnessFixture.kt) 中的固定身份、传输响应和 [FLAC 夹具](../../app/src/androidTest/assets/README.md)。A03 加一条同音频的合成曲库记录。每次测试记录场景、夹具版本、次序和前置状态。同一逻辑写意图的重放使用同一测试请求编号，独立意图使用独立编号。实测报告保留固定事件码、计数和时序。原始合成汇总放入忽略的 `artifacts/`。

| 指标 | 起止事件与字段 |
| --- | --- |
| 首个有用结果 | 从 `chat.send` 到 `ChatState` 出现预期原生回执或候选，`firstResultUs`。查歌与选曲各有一个样本。候选下一帧实际显示单独测量。 |
| 输入恢复 | 从同一次发送到 `ChatState.running=false`，`settledUs`。模型流式首字与已完成模型请求次数另记。 |
| 播放采用 | 从选曲发送到控制器报告指定媒体 ID 与完整有序队列，`playAdoptedUs`。一次 `online_play_submitted` 计入 `nativePlaySubmissions`。 |
| 播放开始 | 同一发送到目标已采用、正在播放且控制器位置比首次观察值向前至少 40 ms，`playProgressUs`。夹具每 10 ms 检查位置，测量包含这段观察时间。[Media3 播放事件](https://developer.android.com/media/media3/exoplayer/listening-to-player-events) |
| 冷启动 | 强制停止并确认应用进程退出，保留合成数据，然后 `am start -W`，记录 `TotalTime`。分别保存 Macrobenchmark TTID、有应用就绪上报的 TTFD 和人工验证的可交互结果。[AndroidX 指标](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-metrics) |
| 动作、恢复和帧 | 实际副作用次数和尝试数分列，注明分母。队列将收到命令、控制器采用、磁盘写入与冷读分列。帧记录工具、刷新率、帧总数、P95 和超过系统截止时间的比例。 |

## A/A 与候选比较

同一 APK 的 A/A 先记录五次仪器进程，每次同一场景 21 次。每组首条为该进程第一次回放，剩余 20 条为热路径。保持专用设备、系统镜像、刷新率、分辨率、GPU、虚拟温度与供电条件、ART 编译模式、应用初始数据、R8 选项和工具链一致。每组之间等待同样长的时间，保存宿主负载条件。冷进程启动和联网运行各用自己的组。

在并行宿主负载导致超时或单组成本过高时，可用较短的等长组重新采样。记录采用的组内次数和无效尝试，单独汇总长组与短组。最近秩 P95 在 5 个样本的组内取最大值。

```sh
adb -s "$AMI_HARNESS_EMULATOR" shell cmd package compile -m speed -f com.longzhousz.ami.assistanttest
for group in 1 2 3 4 5; do
  adb -s "$AMI_HARNESS_EMULATOR" shell am force-stop com.longzhousz.ami.assistanttest || break
  AMI_HARNESS_CASE=search_then_select AMI_HARNESS_REPEATS=21 \
    python3 qa/assistant-harness/instrument.py assistant-harness \
    > "artifacts/architecture-evidence/aa-$group.json" || break
  sleep 2
done
python3 qa/assistant-harness/summarize.py artifacts/architecture-evidence/aa-[1-5].json
```

分位数取排序后的 `ceil(n × p)` 位。脚本按组保留 P50/P95，并汇总首轮和热轮次。先固定下列工程判断阈值。候选依次按 AB、BA、AB、BA、AB 配对，预热和组内样本数一致。两版合并的 P50 差值须超过实际最低幅度和两版各自组间 P50 极差，且每对按候选减基线计算的方向一致，才记为改善或退化。P95 使用自身组间波动检验尾部变化。失败、超时、跳过、实际重复提交以及未达到证据终点的样本单列。有无效样本的组保留原报告，在相同条件补跑整组。

| 预设主要指标 | 最低值得比较的变化 |
| --- | --- |
| A01 热运行查歌首个有用结果和选择后输入恢复 | 大于 `1 ms` 和基线 `10%` 两者中较大者 |
| A02 同源播放位置推进 | 大于 `20 ms` 和基线 `10%` 两者中较大者 |
| 冷进程首次绘制 `TotalTime` | 大于 `30 ms` 和基线 `10%` 两者中较大者 |

冷启动单独安装常规优化 AssistantTest。此口径采用 `cmd package compile -m speed -f com.longzhousz.ami.assistanttest`，先启动一次完成初始设置。每组逐次 `am force-stop`、用 `pidof` 确认进程退出，再执行 `am start -W -n com.longzhousz.ami.assistanttest/com.longzhousz.ami.MainActivity`。采纳 `Status: ok`、`LaunchState: COLD` 且有 `TotalTime` 的结果。每轮保留相同等待时间和应用数据。记录 APK SHA-256、有无运行器夹具与 ART 模式，便于复制条件。

无账号的 AVD 可以完成 A01/A02 原生链及 A03。真实模型联网时指定 `AMI_HARNESS_MODE=live`，由测试者在独立安装通过应用设置配置获授权的 Key。固定模型、原生夹具、网络条件与运行时段，单列样本数。授权真机用于确认实际帧率、耗电、音频输出和原子岛。证据表记录源码与夹具版本、环境、阶段、样本数、P50/P95、每组结果、正确性与失败计数、结论和证据文件。
