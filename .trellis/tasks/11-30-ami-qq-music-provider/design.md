# QQ 音乐真实来源接入设计要点

先验证可用的授权接口、接入条件及开源许可。按实际取得的能力登记查询、曲目解析及播放，沿用 AMI 播放器。缺少授权的能力记录依赖和限制。

能力由所属提供方登记。原生业务持有者负责实际状态，模型与 Bridge 分别核对调用者身份。以现有内核为起点，可针对实测瓶颈重构。

AMI Test 的 QQ 音乐 Skills 提供方只登记 `MusicOperations.Search`。使用独立的 `SecretStore` 保存个人 Key，官方 HTTPS 请求携带 Key 和 Skill 版本。搜索对象绑定 QQ 凭据轮次，送给模型的结果沿用展示字段和临时批次号。界面点按从当前批次重新解析曲目，只打开同一 songMid 的 QQ 音乐固定 HTTPS 歌曲页。歌曲页由 QQ 音乐处理登录和点播。[官方查歌契约](https://github.com/tencentmusic/qqmusic-skills/blob/main/qqmusic/discover.md)
