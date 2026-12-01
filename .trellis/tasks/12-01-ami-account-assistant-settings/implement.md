# 实施与验证

1. 在设置完成账号与 AMI 助手子页，重用已有认证、API Key、模型、翻译选项与自动化流程。
2. 在 ViewModel 保存开关，在应用外壳消费此状态，连接账号和 API 配置快捷导航以及自定义布局的设置恢复路径。
3. 更新使用说明、界面设计契约和既有回归用例，覆盖两个子页、开关默认值和持久化、旧布局及返回导航。
4. 运行 `spotlessCheck detekt testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest assembleAssistantTest`。在指定模拟器运行相关仪器测试。
5. 提升 AssistantTest 补丁号和版本号，核对产物包名、签名和覆盖安装后的现有账号与 Key 状态。记录实际证据后本地提交。
