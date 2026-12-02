# 实施与验收

1. 并行修改曲库入口与专辑操作、会话附件及歌单解析、面板滚动与体验回执。
2. 接通专辑和输入框，验证账号隔离、去重、重试、同名歌曲、有序歌单写入、可达性和窄屏。
3. 同步使用与设计规范，递增原版 AMI 的版本。
4. 运行 Wrapper 的 spotlessCheck、detekt、testDebugUnitTest、lintDebug、assembleDebug、assembleMusicPreview；在专用模拟器上验证 UI 和端到端夹具。
5. 核对安装包、记录实际验证范围、本地提交并归档。
