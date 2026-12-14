# Android 架构

单 app 模块 Kotlin + Compose Material 3；ParcelParser / FilterGroup 纯业务模块；OkHttp 只读 MTOP；CookieManager 共享官方 WebView 登录态，禁止跨域重定向、日志输出与 TLS 降级；Kotlin Serialization 原子 JSON 缓存通过账号哈希隔离；WorkManager 和原生 RemoteViews；Coil 商品图片（限可信 HTTPS 域）。不使用服务器或 Google Play Services。

采用兼容性优先的 Kotlin 2.2.21、AGP 8.13.2、Gradle 8.13、SDK 36、JDK 17。applicationId 为 io.github.xdr.cainiaopackages。

原子 JSON 与 Compose 本地状态为当前轻量实现，未引入 Room 或 ViewModel；后续可按规模拆分，不影响业务模型。

账号实际授权必须真机验证，禁止绕过验证码/风控，Cookie/真实包裹数据不进入仓库与日志。

## 多渠道账号（v1.31）

中通、圆通使用独立 HTTPS OkHttp 客户端，禁重定向；圆通验证码会话使用内存 CookieJar。每次登录生成独立账号 ID，AES-GCM + Android Keystore 加密 Token 与手机号。分渠道原子缓存按账号 ID 验证，聚合视图按运单号和寄收方向合并；手动查询/归档按当前账号组合隔离。登出仅移除该渠道凭据及缓存；切换账号后旧缓存不进入视图。局部同步失败保留该渠道原缓存并显示错误；其他渠道继续同步。

圆通登录会话 Cookie 随 Token 一起加密保存、重新启动后恢复；同步请求绑定当前账号 ID，禁止账号切换后继续写入旧请求的结果。登录页取消后重新核对淘宝账号和可见缓存。
