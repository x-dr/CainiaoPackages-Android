# Android 架构

单 app 模块 Kotlin + Compose Material 3；ParcelParser / FilterGroup 纯业务模块；OkHttp 只读 MTOP；CookieManager 共享官方 WebView 登录态，禁止跨域重定向、日志输出与 TLS 降级；Kotlin Serialization 原子 JSON 缓存通过账号哈希隔离；WorkManager 和原生 RemoteViews；Coil 商品图片（限可信 HTTPS 域）。不使用服务器或 Google Play Services。

采用兼容性优先的 Kotlin 2.2.21、AGP 8.13.2、Gradle 8.13、SDK 36、JDK 17。applicationId 为 io.github.xdr.cainiaopackages。

原子 JSON 与 Compose 本地状态为当前轻量实现，未引入 Room 或 ViewModel；后续可按规模拆分，不影响业务模型。

账号实际授权必须真机验证，禁止绕过验证码/风控，Cookie/真实包裹数据不进入仓库与日志。
