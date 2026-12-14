# 我的包裹 · Android

独立 Android 客户端；iOS 参考项目：[CainiaoPackages](https://github.com/x-dr/CainiaoPackages)。不修改 iOS 仓库，不需要独立后端。

## 当前状态

P0 工程骨架（未完成构建和真机验证）。提供淘宝 WebView 登录页和候选 Cookie 检查，不显示 Cookie 内容。尚未接入菜鸟接口、包裹列表、后台通知或小组件。候选 Cookie 存在不代表接口授权成功。

## 构建

JDK 17、Gradle 8.13、Android SDK 36。最低 Android 8.0 (API 26)。初始源码未附带未经验证的 Gradle Wrapper JAR；安装 Gradle 后执行 `gradle wrapper --gradle-version 8.13`，再使用 `./gradlew :app:assembleDebug`（Windows: `./gradlew.bat :app:assembleDebug`）。也可用 Android Studio 导入并选择本地 Gradle 8.13。

GitHub Actions 使用固定 Gradle 版本构建测试 APK；P0 不自动发布 Releases，待正式签名及真机验收后启用。Debug 签名不可用于长期版本覆盖更新。

文档：[任务](docs/TASKS.md) · [架构](docs/ARCHITECTURE.md) · [验收](docs/TESTING.md)
