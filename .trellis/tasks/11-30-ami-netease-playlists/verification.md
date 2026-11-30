# 网易云自建歌单验收

- `NeteasePlaylistGatewayTest` 通过 5 项，覆盖同名对象区分和曲序、非自建目标保护、删除确认前换号或撤权、私密建单结果丢失后的跨进程重放、分页证据不完整和读目标时撤权。断言远端夹具的对象、顺序、状态和 POST 次数。
- `NeteaseTransportTest` 通过 11 项，新增检查工作线程在发送任何歌单写入数据前复核权限。原有固定 HTTPS 主机、拒绝重定向、账号绑定、取消断开和响应大小回归通过。
- 查看对象最多读取前 50 首曲目的元数据，保留远端总数。写操作核对完整曲序；必须有全部有序引用才能重排。已验证结果定点刷新歌单目录和当前页。
- 新建歌单按私密歌单处理。网络中断或取消可能留下带 `AMI-` 随机标记的私密歌单。提供方在夹具中用同一请求号换进程恢复对象，并通过账号摘要核对归属。SAF Bridge 对已登记的请求返回 `duplicate`；调用方可重新列表核对，并对确认找到的目标发起改名。建单收据上限为 1,024 条，达到上限后拒绝新建。
- 固定 HTTPS 端点与参数取自公开实现的[创建](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced/blob/main/module/playlist_create.js)、[改名](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced/blob/main/module/playlist_name_update.js)、[加减曲目](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced/blob/main/module/playlist_tracks.js)、[重排](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced/blob/main/module/song_order_update.js)和[删除](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced/blob/main/module/playlist_delete.js)模块。实现复用 AMI 现有会话与加密传输。
- 真实账号的创建、读取、改名、增删、重排以及删除尚未执行。本轮没有专用已登录账号可用于创建与清理临时歌单，夹具只证明 AMI 的行为与参数预期。
