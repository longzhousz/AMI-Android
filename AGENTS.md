# AMI 协作约定

## 开始工作

- 与用户用中文交流；先检查分支、远端基线和未提交改动，保留用户已有工作。
- 工程根目录包含 `app/` 和 Gradle Wrapper。先读 [文档索引](docs/README.md) 与 [当前交接](docs/LOCAL_HANDOFF.md)；涉及构建、真机、测试或交付时读 [本地开发](docs/LOCAL_DEVELOPMENT.md)，涉及产品取舍时读 [产品约束](docs/PRODUCT_CONSTRAINTS.md)。归档只用于历史追溯。
- 直接完成用户已授权的工作。常规实现选择、可逆修复和只读检查不重复索要确认。

## 实现边界

- 保持 `:app`、`:shared`、`:desktop` 三模块。两端分别负责界面和系统能力，共享代码禁止依赖客户端。Android 保留 Media3、手写 SQLite 与网络封装。没有明确收益与任务需要，不引入 DI 框架、换数据库、换网络库或搭通用架构。
- UI 通过意图方法修改状态；公开只读 `StateFlow`，持久化和内存状态由同一个持有者更新，不在组合函数里直接写偏好或可变流。
- IO 放在后台，取消协程要继续抛出；异步结果按歌曲、访问轮次或账号隔离。避免整库复制、主线程 IO、长期无界缓存和新增长期轮询。
- 保留音乐源、授权、收藏、曲序、译文和听歌统计。不要用卸载、清数据或重写 Git 历史处理兼容问题。
- 凭据、签名文件、Cookie、私人媒体不提交，不写日志或备份。诊断只记录固定代码、时间和异常类型，不保留原始异常消息、URL、路径、响应或密钥。
- 修改界面时先读 [界面设计规范](docs/UI_DESIGN.md)，图标与播放的具体行为见产品约束及相关专题。

## 检查与交付

- 在本地 `main` 开发助手功能，用独立的 AssistantTest 包验收。验证后默认本地提交，推送与发布由用户另行授权。
- 每次交付更新的 AssistantTest APK 时，递增测试版的 `versionName` 补丁号和 `versionCode`，保留 `-test` 后缀。正式版版本独立管理。
- 使用仓库 Wrapper；工具链版本以 Gradle 文件和本地开发说明为准。提交前运行与改动相关的 `spotlessCheck`、`detekt`、`testDebugUnitTest`、`lintDebug`、`assembleDebug`；优化包验证按本地开发说明执行。
- 格式化与行为修改分开提交。保留格式规则；detekt 只对明确理由做局部抑制，不用刷新整个基线来隐藏新增问题。
- 仪器测试只在专用模拟器或测试安装运行；不要把会修改夹具的数据测试放到用户日常安装上。多设备 ADB 始终指定已授权目标。
- 测试、安装包身份和真机结论必须说明实际验证范围；未运行、断连、跳过和失败不能算通过，模拟器不能替代真机听感、帧率、耗电或原子岛证据。
- README 只作中英产品介绍和稳定入口，不写逐版更新日志、版本号或安装包文件名。更新日志写 GitHub Releases；必要的具体使用规则和验证证据放 docs。
- main 保留源码和当前文档，APK 放 Releases；保留历史与标签。按当前签名发布，覆盖安装前核对包名和证书，不以卸载解决签名冲突。
- 应用代码需要交付 MusicPreview 安装包时，先确认构建用户的 `~/.android/debug.keystore` 是原发布密钥。临时 Cloud 从已配置的 Secure File 恢复它，权限设为 `600`。密钥缺失或证书指纹不符时停止签名构建。构建使用 `./gradlew assembleMusicPreview`，产物须经过证书核验。预期指纹和 CI 配置见[本地开发](docs/LOCAL_DEVELOPMENT.md#发布用的-musicpreview)。
- 本机日志、截图及分析产物放已忽略的 `artifacts/`，不提交账号内容或设备私有资料。
<!-- TRELLIS:START -->
# Trellis Instructions

These instructions are for AI assistants working in this project.

This project is managed by Trellis. The working knowledge you need lives under `.trellis/`:

- `.trellis/workflow.md` — development phases, when to create tasks, skill routing
- `.trellis/spec/` — package- and layer-scoped coding guidelines (read before writing code in a given layer)
- `.trellis/workspace/` — per-developer journals and session traces
- `.trellis/tasks/` — active and archived tasks (PRDs, research, jsonl context)

If a Trellis command is available on your platform (e.g. `/trellis:finish-work`, `/trellis:continue`), prefer it over manual steps. Not every platform exposes every command.

If you're using Codex or another agent-capable tool, additional project-scoped helpers may live in:
- `.agents/skills/` — reusable Trellis skills
- `.codex/agents/` — optional custom subagents

Managed by Trellis. Edits outside this block are preserved; edits inside may be overwritten by a future `trellis update`.

<!-- TRELLIS:END -->
