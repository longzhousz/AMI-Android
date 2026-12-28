# AMI 文档

发布版和助手测试版的信息见[当前交接](LOCAL_HANDOFF.md)。本目录保留当前使用与开发说明，历史交付和试验见[归档](archive/README.md)。

| 需要了解什么 | 文档 |
| --- | --- |
| Windows 预览、双端工程和打包 | [Windows 与共享模块](WINDOWS.md) |
| 用 GitHub 验证 APK、MSI 和便携 ZIP 来自哪个提交 | [核验双端安装包来源](LOCAL_DEVELOPMENT.md#核验双端安装包来源) |
| 备份、换机、合并规则与格式边界 | [备份恢复](DATA_BACKUP.md) |
| Agent 交换协议、权限、动作与确认取消 | [Agent Bridge](AGENT_BRIDGE.md) |
| 应用内 AI 对话、自定义曲库与播放页、命名体验 | [AMI 助手](USER_GUIDE.md#ami-助手与我的体验) |
| 状态边界、静态检查与安全诊断 | [开发约束](ENGINEERING.md) |
| 本地导入与在线账号的数据边界、代码地图与整理入口 | [本地导入与在线账号](LOCAL_IMPORT_CLOUD_MAP.md) |
| 长期产品取舍 | [产品约束](PRODUCT_CONSTRAINTS.md) |
| 组件样式、液态玻璃、可编辑布局与验收 | [界面设计规范](UI_DESIGN.md) |
| 安装、登录、曲库、红心、歌词、音质、缓存 | [使用说明](USER_GUIDE.md) |
| 当前代码、安装包身份、验证结果、后续方向 | [当前交接](LOCAL_HANDOFF.md) |
| Windows／macOS／Linux 构建与真机采集 | [本地开发](LOCAL_DEVELOPMENT.md) |
| 页面记忆、换歌、歌词跟随与后台调度 | [播放流程](PLAYBACK_FLOW.md) |
| 封面回看、逐字歌词、私人 FM 与共享封面 | [本轮体验说明](LISTENING_EXPERIENCE.md) |
| 液态玻璃选型、封面光晕与最近红心封面墙 | [材质说明](LIQUID_GLASS.md) |
| 图标源图与原生资源生成 | [图标说明](../design/README.md) |
| 周报、月报、年报、统计口径与资源占用 | [我的聆听](MY_LISTENING.md) |
| vivo / OriginOS 的标准接入与原子岛边界 | [系统兼容性](ORIGINOS_COMPATIBILITY.md) |
| 协议参考与许可证 | [第三方说明](THIRD_PARTY_NOTICES.md) |
| AI 协作流程与项目规范入口 | [Trellis 工作流](../.trellis/workflow.md)、[项目规范](../.trellis/spec/backend/index.md) |

下载入口始终是 [GitHub 最新发布](https://github.com/longzhousz/AMI-Android/releases/latest)。本地开发助手先读根目录 [AGENTS.md](../AGENTS.md) 和当前交接；涉及构建、真机、测试或交付时再读本地开发说明。

历史文件保留原版本的事实与验证范围，不作为当前版本的使用指引。只有应用代码变动才需要产生新应用版本；整理文档不重新生成安装包。

- [启动检查与安装更新](APP_UPDATES.md)
