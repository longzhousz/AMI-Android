# 第三方说明

## Backdrop 与 Shapes

液态玻璃使用 [Kyant0 / AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass/tree/1.0.6) 的 `io.github.kyant0:backdrop:1.0.6`，并包含其传递依赖 `io.github.kyant0:shapes:1.2.0`。两者由 Kyant 提供，采用 Apache License 2.0。AMI 复用库的 GPU 模糊、镜片折射、色散、高光与阴影，没有复制其他厂商的系统修改模块。

[完整 Apache-2.0 许可](../app/src/main/assets/licenses/Backdrop-1.0.6.txt) 同时随安装包保留在 assets/licenses 中。选型与资源边界见 [液态玻璃说明](LIQUID_GLASS.md)。

## 网易云网站协议参考

`core/NeteaseWeb.kt` 和 `data/NeteaseAccount.kt` 使用 JCA 与 Android 原生网络独立实现网站请求，公开协议参数与端点参考 [NeteaseCloudMusicApiEnhanced/api-enhanced](https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced) 的 MIT 许可资料。AMI 不包含或调用其代理服务、替换音源或解锁模块。固定 RSA 公钥与网站协议参数不是用户凭据或开放平台私钥。

保留参考项目许可：

```text
The MIT License (MIT)

Copyright (c) 2013-2022 Binaryify

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in
all copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
THE SOFTWARE.
```

## Windows 客户端

- Kotlin、Compose Multiplatform、Skiko、kotlinx.coroutines、Gson、ZXing 及 SQLite JDBC 采用 Apache 2.0。原组件的 NOTICE 和许可文件保留在随应用分发的 JAR 中。SQLite 引擎属于公有领域。
- [JNA](https://github.com/java-native-access/jna) 使用 Apache 2.0 选项。Windows 系统提供 Media Foundation 和 DPAPI。
- [jaudiotagger](https://central.sonatype.com/artifact/net.jthink/jaudiotagger/3.0.1) 使用 LGPL 2.1 或后续版本。AMI 以独立 JAR 动态加载，未修改该库，允许替换为兼容版本及为调试对该库的修改所需的逆向工程。[相应源码](https://repo.maven.apache.org/maven2/net/jthink/jaudiotagger/3.0.1/jaudiotagger-3.0.1-sources.jar)。
- [JSON-java](https://github.com/stleary/JSON-java) 使用其随附许可。精简 OpenJDK 运行时保留 legal 目录。

Windows 客户端 JAR 内的 licenses 目录随包保留 AMI、Apache 2.0 及 LGPL 2.1 许可文本。
