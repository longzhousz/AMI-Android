# 网易云自建歌单管理设计要点

复用 NeteaseHarnessProvider、在线曲库状态和 HarnessPlaylistTest 的契约，补齐云端写入。同步修订 docs/LOCAL_IMPORT_CLOUD_MAP.md 中原有的只读约定。

能力由所属提供方登记。原生业务持有者负责实际状态，模型与 Bridge 分别核对调用者身份。以现有内核为起点，可针对实测瓶颈重构。
