# 网易云自建歌单验收

- `NeteasePlaylistGatewayTest` 通过 5 项，覆盖同名对象区分和曲序、非自建目标保护、删除确认前换号或撤权、私密建单结果丢失后的跨进程重放、分页证据不完整和读目标时撤权。断言远端夹具的对象、顺序、状态和 POST 次数。
- `NeteaseTransportTest` 通过 11 项，新增检查工作线程在发送任何歌单写入数据前复核权限。原有固定 HTTPS 主机、拒绝重定向、账号绑定、取消断开和响应大小回归通过。
- 查看对象最多读取前 50 首曲目的元数据，保留远端总数。写操作核对完整曲序；必须有全部有序引用才能重排。已验证结果定点刷新歌单目录和当前页。
- 新建歌单按私密歌单处理。网络中断或取消可能留下带 `AMI-` 随机标记的私密歌单。提供方在夹具中用同一请求号换进程恢复对象，并通过账号摘要核对归属。SAF Bridge 对已登记的请求返回 `duplicate`；调用方可重新列表核对，并对确认找到的目标发起改名。建单收据上限为 1,024 条，达到上限后拒绝新建。
- 固定 HTTPS 端点与参数取自公开实现的[创建](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced/blob/main/module/playlist_create.js)、[改名](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced/blob/main/module/playlist_name_update.js)、[加减曲目](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced/blob/main/module/playlist_tracks.js)、[重排](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced/blob/main/module/song_order_update.js)和[删除](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced/blob/main/module/playlist_delete.js)模块。实现复用 AMI 现有会话与加密传输。
- 2026-11-30 的初验使用合成账号和歌单夹具。专用账号验收见下方。

## 2026-12-01 真实服务验收

- 使用用户在原生界面登录的网易云测试账号和已保存的 DeepSeek 密钥，在 API 36 模拟器的独立 AMI Test 上发送自然语言请求。先完成 `0.5.3-test / 61` 到现有 `0.5.7-test / 65` 的同包名、同签名覆盖安装，原首次安装时间与网易云会话均保留。验收使用无夹具 AssistantTest APK。
- 创建两个同名临时歌单，分别获得原生建单回执。只改第二个的名称，随后在远端列表核对两个目标各自的名称和曲目数。
- 把同一首歌曲的两个发行版本加入第二个歌单，按分别显示的版本核对实际成员。网易云把后加的一首放到了前面，助手首次回复中的顺序与实际读回不同。显式重排后重新读取，确认目标顺序。按新序号移除一项，再读取确认保留的是指定版本。
- 原生删除确认展示目标名称和曲目数。先取消一份的删除，刷新远端列表确认目标与曲目均保留。另一次失效引用被拒绝，刷新后以新引用重新确认。两份临时歌单均收到删除成功回执，最后独立刷新自建列表，临时歌单剩余 0 个。
- 真实服务范围为应用内助手经过 DeepSeek 调用该账号的网易云歌单操作。SAF Bridge、换号、撤权、重复请求和提交结果未知后的核对分别使用已有夹具。真实 DeepSeek 对话中断的请求经重试继续，验收以应用原生回执和远端读回为依据。
