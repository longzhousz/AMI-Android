# 原版 0.6.0 模拟器界面基线

同签交付文件安装在 API 36 专用模拟器，包名 `com.longzhousz.ami.music`。在空库与通过 SAF 授权两首合成 FLAC 和歌词后的场景，用无障碍节点定位实际点击。按页面保存原始 PNG、XML 和导航记录。如下为同轮截图的缩略总览。

- 首次来源选择、空收藏、导入后曲库、专辑、迷你播放器、全屏播放、歌词、队列和播放菜单。[播放与曲库](../../../../artifacts/interface-model-providers/overview-0.jpg)
- 助手设置、权限开关、密钥输入、模型与风格、体验管理、布局编辑、外观及账号设置。[设置与助手](../../../../artifacts/interface-model-providers/overview-1.jpg)
- 周/月/年报告、存储、缓存、备份、本地目录、网易云歌词导入、更多及隐私。[聆听与数据](../../../../artifacts/interface-model-providers/overview-2.jpg)
- 从同一个编辑面板逐页切换了全部 12 个布局分区。专辑与歌单、播放队列和设置等页面反复在每个组件名下显示内部标识，如 `collection_heading`、`section_account`。详情中需要标识来定位实例，行内可用它区分重名组件。[前十个分区](../../../../artifacts/interface-model-providers/overview-3.jpg) · [聆听与设置分区](../../../../artifacts/interface-model-providers/overview-4.jpg)
- 自动化主开关对应的无障碍节点没有文字或描述；点击行内标签后值不变。输入合成风格草稿后旋转，系统恢复助手设置页，编辑框和输入同时消失。[实际操作结果](../../../../artifacts/interface-model-providers/interaction-before.json)
- 网易云登录使用官方网页宿主与合成会话单独验证；在线帐号内的数据、真实键盘与实体设备、折叠屏和私有品牌界面与当前截图证据分开统计。完整可达入口、发行版差异和问题定位见[静态清单](surface-audit.md)。

### 代码审查到实测

0.6.1 开发包在模型设置上做了单独仪器复验。选厂商和返回、活动重建保留译文风格草稿、写入密钥失败后原输入可重试、200 个模型中的远端行可按需组合，共同覆盖了已有模型选择行为。初次 6 项中有 1 个旧文案断言失败，恢复仍适用于官方目录的说明后，同一组扩展至 8 项并全部通过。[定向复测](../../../../artifacts/interface-model-providers/ui-3-tests.log)

登录表单与年历选日已另在专用模拟器上复现并复验，含真实坐标命中、横屏与 200% 字号。播放器在横屏大字模式通过滚动可达歌词切换与翻译操作。将假设所有控件首屏可见的竖屏断言直接用于横屏会失败，具体方法与界限见[登录与年历记录](login-calendar-runtime.md)。
