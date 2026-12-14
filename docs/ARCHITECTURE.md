# Android 架构

独立仓库，单 app 模块起步。UI: Compose Material 3 + ViewModel/StateFlow；未来 data: repository + OkHttp + Kotlin Serialization + Room；设置 DataStore；后台 WorkManager；桌面 Glance。P0 仅实现登录壳层，暂不引入尚未使用的依赖。

## 技术基线

- Kotlin 2.2.21 + Compose 编译器同版本；AGP 8.13.2 / Gradle 8.13 / JDK 17 / SDK 36；选择兼容基线，不声称是最新。
- applicationId 暂定 io.github.xdr.cainiaopackages；发布前锁定。版本 0.1.0 / versionCode 1。
- 不复制 iOS 源码，独立实现业务规则；参考 iOS 的模型、解析和筛选测试。

## P0 门禁

真实设备使用本人账号网页登录；检查 CookieManager 对目标 HTTPS 域的会话可见性。登录成功与接口成功分开。随后验证已授权的只读包裹列表、token 生命周期、分页和物流详情；禁止绕过服务端限制。未通过则停在 P0 并记录阻塞。

## 隐私

Cookie 存于系统 WebView；不导出、不记录。后续缓存分账号隔离，退出清除；不要将真实信息放进测试 fixtures。应用显示保留接口原值，不主动反解掩码。后台通知可配置，默认不暴露完整物流隐私。
