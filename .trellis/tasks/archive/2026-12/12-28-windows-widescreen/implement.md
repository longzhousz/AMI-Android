## 本地验证

- `spotlessCheck detekt :desktop:prepareAppResources` 通过，登录组件配置使用 `-PamiWindowsLogin=true`。
- 重新运行 `:desktop:test` 152 项和 `:shared:desktopTest` 43 项，零失败、零跳过。
- 通过 Compose 离屏渲染和合成曲库核对 800 × 506、1120 × 610、1216 × 800 及 1920 × 1080 的导航、满宽封面、底部播放控制与队列。覆盖 125% 缩放和 150% 字号组合，以及 150% 缩放。核对空收藏、少量专辑和侧栏点击。另有 3440 × 360 封面墙边缘像素测试。
- 此处未运行 Android 测试。实际 Windows 安装、覆盖升级、播放和打包由 Windows Actions 验证。
