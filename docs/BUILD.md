# 构建与验收

用 JDK 17、Android SDK 平台 36、Build Tools 36.0.0、Node.js 24 和 npm。设置 JAVA_HOME 与 ANDROID_HOME，或在 local.properties 中仅为本机指定 sdk.dir。Gradle Wrapper 固定到 9.1.0。首次构建需要访问软件包仓库。

## Windows

```powershell
Set-Location pi-host
npm ci --ignore-scripts
npm test
npm run build
Set-Location ..
.\gradlew.bat --no-configuration-cache :app:testDebugUnitTest :app:lintVitalRelease :app:assembleDebug :app:assembleRelease
```

## Linux 或 macOS

```sh
(cd pi-host && npm ci --ignore-scripts && npm test && npm run build)
sh gradlew --no-configuration-cache :app:testDebugUnitTest :app:lintVitalRelease :app:assembleDebug :app:assembleRelease
```

Pi 修改后必须重建 app/src/main/assets/pi/host.js。仓库包含构建好的脚本。若 npm ci 或测试失败，请先解决依赖问题，避免使用旧脚本。

## 安装与签名

- 调试包在 app/build/outputs/apk/debug/app-debug.apk。仅限测试。
- 未配置签名时，Release 输出在 app/build/outputs/apk/release/app-release-unsigned.apk。未经签名无法安装。
- 可在本机 keystore/keystore.properties 配置 storeFile、storePassword、keyAlias、keyPassword。不要提交此目录、密钥或签名口令。另一个办法是将 unsigned 包交给自己的离线签名流程。
- 应用包名为 `org.suixingai.assistant`。后续更新请沿用自己的签名证书。安装冲突时先确认包名与签名，卸载会清除本地配置和对话。
- 本仓库提供构建检查工作流，不上传产物，不使用发布凭据，不创建 Release。

## 设备验收建议

1. 首次启动查看说明和默认关闭的选项。关闭说明即可配置渠道。选择「开启任务通知」才请求对应权限。
2. 用独立测试账号验证普通问答。在没有无障碍时，普通对话应可使用。
3. 手动授权后，发出“查看计算器百分号附近的按键，再看时钟底栏有哪些页签”。核实两项答案，观察是否发生无意义往返。使用不含真实提醒的测试设备。
4. 用测试文件验证读取、取消编辑、拒绝删除。取消后文件应保持原状。用测试会话验证草稿只写入空白框且不发送。
5. 默认语音、vivo 快捷键和非 vivo 语音回退要分别测试。锁屏、撤销权限或识别失败时检查能否停止。
6. 运行端到端网络测试前先确认接口、密钥、计费和隐私范围。自动测试使用虚构输入和拦截的网络请求。它们不证明真实中转商兑现优先服务。
