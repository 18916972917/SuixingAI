# Suixing AI for Android

Ask a question over the app you are using, or give the assistant a task that spans several apps. You choose the model provider and the permissions. Text chat works without Android Accessibility.

**Android 10+ · Community preview 0.1.0-preview.1 · [中文首页](../README.md)**

## Get started

1. [Build the app](BUILD.md) with JDK 17, Android SDK 36, Build Tools 36.0.0, Node.js 24 and npm. Install the debug APK on a test device. No credentials or model credits are bundled.
2. Tap the paper plane, then **模型 → 账号与渠道**. Enter your provider's HTTPS endpoint and key. Pick the matching protocol, configure a model, select **应用并选中** and **保存渠道**.
3. Try a text prompt. For a visual question, select a model with image support and check **带屏幕** to attach the current screen.
4. To try phone control, enable **随行 AI · 手机操控** in Accessibility. Ask it to open Calculator and locate the percent key. Stop a running task from the floating control or task notification.

The screenshot checkbox only controls the initial attachment. While carrying out a task, tools may still send screen text, images or other results to your chosen provider. Keep credentials and private messages off screen. Review every sensitive action yourself.

Custom channels support Responses, Chat Completions and Anthropic Messages. An optional priority request on Responses may affect billing. Voice shortcuts, accessibility input and app-specific actions depend on your device and installed apps.

[User guide (中文)](GUIDE.md) · [Data and permissions](PRIVACY.md) · [Compatibility](COMPATIBILITY.md) · [Rights](../RIGHTS.md) · [Third-party notices](../app/src/main/assets/THIRD_PARTY_NOTICES.txt)
