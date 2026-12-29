# Backend Development Guidelines

> AMI-Android 的项目级开发约定。这里的 “backend” 指应用的非 UI 代码层（core / data / playback）以及跨层规则，不是服务端项目。

---

## 概览

本目录由 `00-bootstrap-guidelines` 任务从项目现有文档与真实代码整理而来；使用时由任务的 `implement.jsonl` / `check.jsonl` 登记注入，`trellis-before-dev` / `trellis-check` 也会按 `.trellis/workflow.md` 读取本索引。

- 只描述代码里**实际存在**的做法，不写理想架构。
- 每条规则尽量给出依据（`path:line` 或 docs 链接）。
- 与 `AGENTS.md`、`docs/` 冲突时，以 `AGENTS.md` 和代码现状为准，并回报冲突。
- 本目录使用中文，与项目其余文档保持一致。

---

## Pre-Development Checklist

- 任务开始时把本索引与相关规范登记到任务的 `implement.jsonl` / `check.jsonl`；未登记时子代理不会自动加载。
- 任何实现任务先读[质量规范](./quality-guidelines.md)的 Working Order 与 Review Checklist。
- 改 `data/`、SQLite、迁移或备份：读[数据库规范](./database-guidelines.md)，并按需读[错误处理](./error-handling.md)的 SAF, Files, and Database。
- 改 `playback/`、状态持有者或异步链路：读[目录结构](./directory-structure.md)的 State Architecture 与[错误处理](./error-handling.md)的 Cancellation and Isolation。
- 改界面：读[质量规范](./quality-guidelines.md)的 State And UI 与[界面设计规范](../../../docs/UI_DESIGN.md)。
- 改日志或诊断：读[日志规范](./logging-guidelines.md)与[错误处理](./error-handling.md)的 Recording Model。

## Quality Check

- 按[质量规范](./quality-guidelines.md)的 Review Checklist 逐项检查；数据库改动另按[数据库规范](./database-guidelines.md)的 Migrations 旧版本夹具测试要求。
- 运行 `./gradlew spotlessCheck detekt testDebugUnitTest lintDebug assembleDebug`，并在结论中写明未运行的检查。

---

## 规范索引

| 规范 | 内容 | 状态 |
| --- | --- | --- |
| [目录结构](./directory-structure.md) | 包职责、依赖方向、状态持有者、命名、新代码落点、测试位置 | 已整理 |
| [数据库规范](./database-guidelines.md) | 手写 SQLite、迁移、事务、查询模式、数据不变量 | 已整理 |
| [双端助手的查歌、聆听和选歌](./assistant-discovery.md) | 来源、统计、AI 输入、模型候选和播放校验 | 已整理 |
| [Windows 助手和双端听歌按钮](./desktop-assistant-buttons.md) | 交互结果、草稿修订、听歌按钮与文件写入 | 已整理 |
| [Windows 播放与本地接力](./desktop-and-handoff.md) | 窗口导航、曲库与聆听报表、增量重扫、系统回调、接力码、队列保护和助手隐私 | 已整理 |
| [错误处理](./error-handling.md) | ErrorJournal、取消传播、账号隔离、失败回滚、诊断边界 | 已整理 |
| [网易云个人曲库搜索](./online-library-search.md) | 搜索范围、分页和账号隔离 | 已整理 |
| [应用内 Agent 体验](./ami-experiences.md) | 组件目录、工具回执、体验存储和播放动作 | 已整理 |
| [AMI Harness 能力契约](./harness-kernel.md) | 能力注册、调用权限、对象引用及写操作结果核对 | 已整理 |
| [质量规范](./quality-guidelines.md) | 架构边界、状态/UI 规则、异步规则、格式与静态检查、测试与交付流程 | 已整理 |
| [日志规范](./logging-guidelines.md) | 错误日志 vs `android.util.Log`、允许/禁止记录的内容、StrictMode | 已整理 |

---

## 项目文档入口

规范是摘要，完整背景仍以项目文档为准：

- [AGENTS.md](../../../AGENTS.md) — 协作与交付约定
- [docs/README.md](../../../docs/README.md) — 文档索引
- [docs/ENGINEERING.md](../../../docs/ENGINEERING.md) — 状态边界、静态检查、私密诊断
- [docs/LOCAL_DEVELOPMENT.md](../../../docs/LOCAL_DEVELOPMENT.md) — 工具链、构建、测试、真机/模拟器
- [docs/PRODUCT_CONSTRAINTS.md](../../../docs/PRODUCT_CONSTRAINTS.md) — 长期产品取舍
- [docs/UI_DESIGN.md](../../../docs/UI_DESIGN.md) — 界面设计规范
- [docs/LOCAL_IMPORT_CLOUD_MAP.md](../../../docs/LOCAL_IMPORT_CLOUD_MAP.md) — 本地与在线数据边界、代码地图、不变量

---

## 维护方式

- 修改行为或新增约定时，同步更新对应规范与引用它的 docs，不留下两套说法。
- 规范只做摘要和可执行规则；长流程、历史验证与背景留在 `docs/`。
- 发现规范与代码不一致时，先改代码或先改规范都行，但必须在同一次任务里对齐。
