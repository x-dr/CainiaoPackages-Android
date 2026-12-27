# Agent 开发约束

- 先读 README、docs/ARCHITECTURE.md、docs/TASKS.md、docs/TESTING.md；按 P0 门禁推进。
- Kotlin + Compose 原生；禁止擅自加入服务器或 Google Play Services 依赖。
- 禁止将真实物流、Cookie、token、账号、签名密钥加入代码、测试、日志、CI 或公开仓库。App 内接口数据保留原值；测试使用虚构样例。
- 不绕过验证码、风控及登录授权；TLS 验证失败必须拒绝。网络请求限制到明确授权的 HTTPS 服务。
- 与 iOS 保持业务语义一致；物流签收不等于确认收货，交易状态限淘宝、天猫、闲鱼且需明确字段。
- 支持京东官网独立登录及本人快递只读同步，菜鸟返回的京东包裹正常支持。禁止实现身份码功能。
- 每项提交记录测试证据及阻塞项；不能将未验证状态标记为完成。正式 Release 必须通过 P0、回归测试及签名验收。
