# 我的快递 · Android

独立 Kotlin + Compose Material 3 客户端；iOS 参考项目：[CainiaoPackages](https://github.com/x-dr/CainiaoPackages)。无需独立后端或 Google Play Services。

## 功能与状态

- 淘宝 WebView 登录、Cookie 登录态检查、只读 MTOP 列表分页与轨迹。
- 商品和淘宝天猫店铺展示、取件码、收件人、搜索、分组、多条件筛选、长按复制、手动查件与归档。
- 原子 JSON 本地缓存（按账号隔离）；默认关闭后台通知；WorkManager 周期刷新、到站通知。
- 京东独立登录、身份码不移植；物流签收不等于电商确认收货。
- V1 CI 已通过（cf97a37，[构建记录](https://github.com/x-dr/CainiaoPackages-Android/actions/runs/49199446551)）。2026-12-14 项目所有者反馈真机验证可用；未提供逐项验收、机型和系统版本记录，正式签名发布尚未执行。

## 构建

JDK 17、Gradle 8.13、Android SDK 36，最低 Android 8.0。可用 Android Studio 导入并选择本地 Gradle 8.13；初始未提交未经验证的 Wrapper JAR，可执行 `gradle wrapper --gradle-version 8.13`。构建命令：`gradle :app:assembleDebug`。GitHub Actions 上传 Debug APK（不作长期签名发布）。

[任务](docs/TASKS.md) · [架构](docs/ARCHITECTURE.md) · [验收](docs/TESTING.md)

## 正式发布

在仓库 Actions secrets 配置长期保存的签名密钥：ANDROID_KEYSTORE_BASE64、ANDROID_KEYSTORE_PASSWORD、ANDROID_KEY_ALIAS、ANDROID_KEY_PASSWORD。不要把 JKS 或密码提交到仓库；密钥需要安全备份。

通过实际设备 P0 验收后，在 Actions 手动运行 Android signed release 并勾选 acceptance_verified。CI 执行回归、Lint、Release 编译、APK 签名、校验及 Releases 发布。同版本禁止覆盖；发布前递增 versionCode/versionName。正式发布尚未执行。

## v1.30 界面同步

同步 iOS v1.30 的简约卡片、淘宝账号入口、详情摘要、可展开物流时间轴及账号管理页面；保留 Android 后台通知、原生小组件、查询、筛选及缓存。Android 当前仅支持淘宝 / 菜鸟真实登录与同步；中通、圆通仅展示未接入状态，不提供虚假登录入口。CI 与真机验收待验证；正式签名发布仍遵守原门禁。

## v1.31 独立快递账号（待真机验证）

新增中通官方密码登录、圆通图形码及短信登录，分别保存加密凭据。中通近 180 天分窗口分页收件/寄件，圆通分页收件/寄件；按运单及方向合并，支持各渠道 Tab、独立注销和部分失败保留缓存。中通短信 WebView 登录暂未移植。真实接口和正式签名发布仍待专项验收。


## v1.42 Android 同步升级
- 移除桌面小组件及入口；保留 WorkManager 到站通知。applicationId、Keystore 别名、长期签名工作流均不变。
- 登录过期状态按账号身份持久化；认证请求门禁、中通 S209、分渠道并发及独立刷新、90 秒整体超时；中通仅在 24 小时内完成全量且已有包裹均签收时使用 30 天增量，其余保持 180 天完整范围。
- 5 分钟轨迹缓存；多选换行复制单号/取件码、批量归档、账号组合隔离备注、紧凑已签收行、按驿站分组；Coil 缓存和 220 px 缩略图。
- 登录重新授权会生成新的 Android 账号身份；旧身份的缓存不会混入新会话。没有新增第三方依赖。
- 测试与 Lint 独立于 APK 编译步骤；真实接口、真机和正式签名验收待确认，发布仍须原有 acceptance_verified 门禁。历史小组件记录不代表本版本仍支持。
