# Android 架构

单 app 模块 Kotlin + Compose Material 3；ParcelParser / FilterGroup 纯业务模块；OkHttp 只读 MTOP；CookieManager 共享官方 WebView 登录态，禁止跨域重定向、日志输出与 TLS 降级；Kotlin Serialization 原子 JSON 缓存通过账号哈希隔离；WorkManager 后台刷新与通知；Coil 商品图片（限可信 HTTPS 域）。不使用服务器或 Google Play Services。

采用兼容性优先的 Kotlin 2.2.21、AGP 8.13.2、Gradle 8.13、SDK 36、JDK 17。applicationId 为 io.github.xdr.cainiaopackages。

原子 JSON 与 Compose 本地状态为当前轻量实现，未引入 Room 或 ViewModel；后续可按规模拆分，不影响业务模型。

账号实际授权必须真机验证，禁止绕过验证码/风控，Cookie/真实包裹数据不进入仓库与日志。

## 多渠道账号（v1.31）

中通、圆通使用独立 HTTPS OkHttp 客户端，禁重定向；圆通验证码会话使用内存 CookieJar。每次登录生成独立账号 ID，AES-GCM + Android Keystore 加密 Token 与手机号。分渠道原子缓存按账号 ID 验证，聚合视图按运单号和寄收方向合并；手动查询的详细结果和归档按当前账号组合隔离。登出仅移除该渠道凭据及缓存；切换账号后旧缓存不进入视图。局部同步失败保留该渠道原缓存并显示错误；其他渠道继续同步。

圆通登录会话 Cookie 随 Token 一起加密保存、重新启动后恢复；同步请求绑定当前账号 ID，禁止账号切换后继续写入旧请求的结果。登录页取消后重新核对淘宝账号和可见缓存。

## v1.42 Android 同步升级
- 移除桌面小组件及入口；保留 WorkManager 到站通知。applicationId、Keystore 别名、长期签名工作流均不变。
- 登录过期状态按账号身份持久化；认证请求门禁、中通 S209、分渠道并发及独立刷新、90 秒整体超时；中通仅在 24 小时内完成全量且已有包裹均签收时使用 30 天增量，其余保持 180 天完整范围。
- 5 分钟轨迹缓存；多选换行复制单号/取件码、批量归档、账号组合隔离备注、紧凑已签收行、按驿站分组；Coil 缓存和 220 px 缩略图。
- 登录重新授权会生成新的 Android 账号身份；旧身份的缓存不会混入新会话。没有新增第三方依赖。
- 测试与 Lint 独立于 APK 编译步骤；真实接口、真机和正式签名验收待确认，发布仍须原有 acceptance_verified 门禁。历史小组件记录不代表本版本仍支持。

## v1.55 渠道与刷新

- `WebSite` 限定各网页登录渠道的 HTTPS 域名。AndroidX WebKit 1.14.0 提供独立配置文件，每次登录创建新的临时配置文件，验证列表成功后才保存其随机标识。取消和退出清理该配置文件，淘宝保留默认配置文件。设备缺少多配置文件支持时提示更新。丰巢复用 Android Keystore 加密存储，短信挑战只在登录页存活。
- `WebParcelClient` 限制每个平台的查询主机，禁自动跳转。顺丰分三页、每页 20 单，未签收件分批获取轨迹。三家商城最多读取三页，拼多多最多补查 5 个活跃订单，小米和华为各 6 个。网页内嵌数据只解析 JSON。遇登录过期停止该账号同步。
- `ParcelMerger` 保持分渠道原始缓存不变，按收寄方向、运单号和带平台前缀的订单号关联。不同运单不会因共用订单号而合并。无运单号的丰巢柜件仅在取件码唯一对应待取件时补全。签收清除取件码。订单号不参与运单号批量复制。
- `RefreshCoordinator` 按账号组合、渠道和全量标志复用进行中的请求。原调用取消时，仍在等待的调用可接续刷新。每个渠道成功后更新内存中的来源数据，生成一次列表供进度和通知共用。账号身份变化时丢弃旧结果，单渠道失败保留其缓存。
- `ParcelList` 分别计算按当前渠道统计的分类数、按当前分类统计的渠道数。手动记录单独刷新，不受高级筛选影响，沿用 Android 的账号组合隔离。轨迹缓存键包含账号、渠道、运单号和订单号。

## v1.55.1 京东快递

- 京东沿用独立的 WebView 配置文件。仅允许京东官网 HTTPS 登录，查询限定在 `lop-proxy.jd.com`。只有返回有效的收件列表才保存新账号，空列表有效。HTTP 401 或平台过期码 3 暂停该账号同步。
- `JdExpressClient` 查询本人快递收件，每页 20 单，最多 3 页。按完整运单号去重，列表缺失、格式错误和重复分页时不覆盖原缓存。最多为 5 个未签收件补查最新轨迹，可选轨迹失败时保留列表，过期及取消继续向上传递。
- 收件自提码读取 `receiveCode` 或 `waitSelfMessage`，排除寄件用的 `pickupCode`。仅轨迹查询将 JD 子单号转成主单号，原始运单保留。轨迹不显示平台标记隐藏的节点。
- 区分京东账号渠道和京东快递承运商。手动查询 JD 运单时，已连接的京东账号过期会提示重新登录，未连接时可使用菜鸟。点开多渠道合并的包裹时，可通过原有来源查询。独立京东件的轨迹不会转发给其他渠道。

## v1.55.2 上游功能补充

- 京东快递和商城共用用户选择的独立配置文件。商城授权随配置文件标识保存，旧账号默认不读取商城。快递仅访问 `lop-proxy.jd.com`，商城限定 `api.m.jd.com` 的订单列表和订单物流查询。请求根据目标 URL 使用同站授权，不在源码配置用户凭据。
- `JdClient` 分别读取 3 × 20 单快递、3 × 10 单商城。商城优先补查活跃实物订单，再查已完成实物订单，最多 5 单，连续两次补查失败停止。各列表有独立超时。单侧失败保留同一账号对应部分的记录并显示「部分更新」，两侧均失败保留旧快照。登录过期和协程取消停止该次同步。
- `JdOrders` 解析嵌套订单和字符串形式的物流数据，过滤取消、退款等订单，排除收货地址和隐藏轨迹。仅用明确的订单号或运单关联字段进行唯一匹配，订单号不能当作运单号。保留来源数据，在展示层合并。详情支持查询配送员，商城反查出顺丰单号且没有轨迹时可使用已连接的顺丰账号补查。
- 中通短信登录使用独立 WebView 配置文件，官网完成短信及滑块验证，校验收件接口后保存。密码方式沿用 Keystore。手动查询中通、圆通使用各自公开轨迹服务，账号详情可补全中通取件点。拼多多订单和驿站支持网页数据与站内接口两种来源。
- `manual-index.json` 仅保留用户手动输入的运单号、时间及最近查询。详细轨迹保留在账号组合隔离的元数据中。切换账号时只恢复单号，匹配的账号和更新时间都一致才恢复完整手动轨迹。
- 到站通知预览默认关闭。启动菜鸟、京东 App 仅使用明确的包名，不附加物流、订单、账号或验证码数据。

## v1.55.3 完整上游对齐

- **拼多多多格式 Cookie 导入与双域请求**：新增 `PastedCookieParser` 与 `CookieJarUtil`，支持标准 Cookie、请求头、Set-Cookie、cURL、JSON（含 Cookie-Editor）、Netscape、DevTools 表格、URL 编码及裸 Token 导入，校验 `PDDAccessToken` 并通过 `CarrierCredentials`（Android Keystore AES-GCM）加密存储。`WebParcelClient` 引入 `CookieSource` 抽象兼容独立 WebView 配置文件与加密 Cookie 源，拼多多代理接口附带 `?pdduid=`、`AccessToken` 请求头与 `yangkeduo.com` / `pinduoduo.com` 合并 Cookie。
- **渠道协议与自动续期对齐**：中通官网短信登录提取 `OFFICIAL_TOKEN` 至 `x-token` 并转存 Keystore（同时兼容旧版 WebView 会话）；小米商城补齐 `X-User-Agent` 并在 `10001002` 时经 `mi.com` / `xiaomi.com` HTTPS 白名单自动执行 SSO 续期（上限 6 跳，拒绝非官方域跳转）；华为商城通过文本解析 `openapi.vmall.com/csrftoken.js`（不执行脚本）预取和在 `200917` 时自动刷新 `CSRF-TOKEN`，并拉取完整订单详情字段；京东商城对齐完整 `callOrderAPI` 表单与 `__jda` 提取 `openudid/uuid`。
- **弹性只读重试与解析语义**：`NetworkCall.ReadPolicy` 仅对幂等只读接口在临时网络异常或 502/503/504 时执行最多 1 次重试，严格排除 `SSLException`、认证错误、限流与协程取消。补齐 `CarrierParser.normalizeTime`（相对日期与跨年 `MM-DD`）、`Parcel` 的 `logoUrl`/`coordinate`/`stationCoordinate` 分离解析、未签收 `needSms` 隐藏码、`PickupText`「已投递」、京东「已评价」、`StoreParser` 的 `__NEXT_DATA__` `initialState` 解包及非空字段优先、单件补查失败 `continue` 容错、SF 优先于 JD 路由、京东反查 SF 后补拉顺丰明细、非京东 YT 公开轨迹兜底以及手动刷新保留原快递公司与状态。
- **设计系统与交互对齐**：新增 `ParcelTheme.kt` 明暗自适应设计 Token 与共享组件（`ParcelBadge`、`ParcelSectionHeader`、`ParcelEmptyCard`、`CopyToastBanner`、`InlineCopyButton`），未新增第三方依赖；补齐 9 渠道全显长按登录、首页持久化 `SyncStatusBar`、待取/签收内联视图切换、详情页快捷拨号/地图/顶部复制菜单/合并顺丰详情/下拉刷新、分组账号页与顶部同步概览、筛选弹窗分组计数与清除、查件页自动查单与确认清空。
- **依赖与稳定性加固**：在保持 Kotlin 2.2.21 / AGP 8.13.2 / SDK 36 兼容前提下升级 `compose-bom` 至 `2026.06.01`、`activity-compose` 至 `1.13.1`、`webkit` 至 `1.18.0`、`work-runtime-ktx` 至 `2.12.0`；补充 Android 8–11 `backup_rules.xml` 全量禁备份配置，并为官方登录 `WebViewClient` 实现 `onRenderProcessGone` 避免渲染进程崩溃导致宿主闪退。

