# AMI Agent 能力覆盖清单

截至 2026-12-01，按当前使用说明、设置和播放器入口对照。助手接受模型工具调用，Bridge 接受经令牌与 SAF 授权的动作。实际验收范围见本任务 `verification.md` 及子任务记录。

| 用户操作 | 应用内助手 | 外部 Bridge | 原生所有者及验证入口 |
| --- | --- | --- | --- |
| 本地或网易云查歌、区分同名版本 | `online_search` 展示原生有序候选，`online_play` 按前轮明确序号提交 | `online.search`、`online.play` 沿用既有格式；本地用 `playlist.manage` 的搜索及歌单选曲 | Harness、原生 Media3、`ExperienceOnlineMusicNativeTest` |
| 暂停、继续、上一首、下一首、跳转、切换模式、停止 | 播放状态与控制工具 | `player.*` | PlaybackStateHolder、PlayerConnection、`AmiExperienceFlowTest` |
| 当前队列读取、加入、替换、移除、移动、清空 | 队列工具使用显示快照、版本与序号；私人 FM 保留队列限制 | `queue.*`，另需编排／曲序授权 | Media3 队列断言，含重复媒体 ID 的位置 |
| 本地与网易云红心 | 按歌曲候选或当前队列中的歌曲，读写对应来源 | `like.read`、`like.set`、`online.likes.read` | SQLite / 当前网易云会话，播放夹具核对来源与原生状态 |
| 网易云个人曲库、专辑曲目、每日推荐、私人 FM、同步与取消 | 查询个人曲库，发现与启动分开，已有账户授权才显示相关工具 | `online.library.*`、`online.tracks.read`、`online.discover`、`online.likes.refresh`、`online.prepare.cancel` | OnlineStateHolder、云端夹具、原生 FM 会话 |
| 网易云自建歌单写入 | `manage_playlist`，指定顺序的加歌在读回核对后报告结果，删除展示目标后确认 | `playlist.manage`、`playlist.delete`，写入另开「编辑自建歌单」 | 网易云当前会话和稳定歌单 ID。应用内实测核对指定曲序和远端清理，Bridge 有夹具覆盖 |
| 离线歌单的建单、编辑、排序、播放与删除 | `manage_playlist`，也可在普通本地曲库打开「歌单」 | 本地 `playlist.manage`、`playlist.delete` | SQLite、原生播放器、旧库迁移与备份夹具 |
| 本周聆听整理 | `weekly_playlist` 原生草稿、选版本、确认、续做 | 现有 `stats.report` 与歌单动作可逐项执行 | ListeningStatsStore 和对应歌单提供方，`PlaylistWorkflowTest` |
| 统计周报、月报、年报及清除 | 可查本周，月／年／清除在「我的聆听」 | `stats.report`、确认后 `stats.clear` | ListeningStatsStore；其余应用内周期和清除留原生入口 |
| 翻译当前歌词 | 在原生播放器显示当前歌译文 | `lyrics.translateCurrent` | PlaybackStateHolder、当前歌曲 revision；模型调用需用户密钥 |
| 歌词导入、手动关联、模型与风格、原始译文切换 | 相应歌词与翻译设置、播放页入口 | `lyrics.clear`、`lyrics.import`、`lyrics.models.*`、`lyrics.model.set`、`lyrics.style.set`；手动关联需界面 | PlaybackStateHolder 与歌词文件夹；应用内助手工具的后续扩展点 |
| 重扫和取消、本地音乐文件夹 | 可重扫、取消，授权接续 Android 文件夹选择器 | `library.scan`、`library.scan.cancel`、`library.roots.*`；添加需界面 | LibraryRepository、Activity Result、SAF 授权 |
| 本地专辑曲序、打开专辑、移除歌曲 | 保留曲库及详情操作 | `album.open/play/reorderTracks`、`library.remove` | LibraryStateHolder；未独立迁移到助手工具 |
| 缓存预估、确认清理、常听缓存上限 | 可预估及确认清理 AMI 本地临时缓存 | `cache.getStats`、`cache.cleanupDryRun/Apply`、`online.cache.cleanupApply` | 原生存储持有者；在线试听缓存上限和主动清理可用设置入口 |
| 登录、账号切换及退出 | 登录接续官方页面，切换及退出由账号页处理 | `auth.login/logout` 返回需界面 | 官方页面及 NeteaseAccount |
| 备份恢复与更新安装 | 恢复接续文件选择器，更新接续设置和 Android 安装确认 | `backup.export/restore`、`app.update.install` 返回需界面 | 备份恢复 owner、AppUpdates；导出在存储与数据 |
| 命名体验、控件、可见来源、还原布局 | 应用内工具及原生编辑器 | 应用内流程 | ExperienceRuntime、布局仪器回归 |
| 封面、歌词跟随、歌词行重播、音质、外观、播放失败诊断 | 当前歌词行重播通过原生工具；其它由播放器或设置处理 | 播放状态以及原有可用动作 | PlayerScreen、播放与视觉 holder；保留手势及诊断显式入口 |
| 交换授权、令牌、权限和请求确认 | 设置中的原生操作 | `bridge.status`、`agent.requests`、`agent.cancel` | AgentBridge；只从设置交付凭据和确认 |
| QQ 音乐 | AMI Test 支持个人 Skills Key 查歌及点开官方歌曲页 | — | 现有权限无法完成 AMI 内原生点播及个人曲库读取，子任务已归档。[接入核对](../archive/2026-12/11-30-ami-qq-music-provider/verification.md) |

应用内工具随账号、曲库来源和授权注册。Bridge 依默认关闭的分项授权运行，歌单写入再核对对应来源与编辑授权。需要 Android 授权、处理账号凭据或安装包的操作在原生界面接续，其数据留在本机。
