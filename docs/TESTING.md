# 验收

- CI：运行 testDebugUnitTest、lintDebug、assembleDebug；使用虚构数据验证模型、解析、筛选和同步；不代表真实接口已验证。
- P0：安装 APK，官方网页本人登录、退出、重启持久化；合法 HTTPS 目标域 Cookie 可见；实际列表、分页、轨迹及 token 更新成功。遇风控停止，不绕过。
- P1-P3：空列表、畸形返回、断网保留缓存、签收无取件码、店铺与手机号保留接口原值、搜索和 AND/OR 筛选、复制、归档、手动查询。跨账号缓存不可混用。
- P4-P5：通知权限拒绝、默认关闭、系统后台调度、首次同步不通知、取件码变化；桌面小组件刷新、退出清理。
- P6：稳定签名及覆盖升级、APK 校验值、Release 资产。正式发布要求 P0 和上述真机证据。

## 验收记录 · 2026-12-14

- CI：提交 `cf97a37`，[49199446551](https://github.com/x-dr/CainiaoPackages-Android/actions/runs/49199446551) 成功，单元测试、Lint、Debug APK 构建与上传通过。
- 真机：项目所有者反馈“真机验证可用”。未提供具体设备型号、系统版本、各测试项或签名升级记录；不将未单独确认的专项检查标为通过。
- 发布：尚未配置或验证长期签名密钥，正式 Release 未执行。

### 小组件修复验收 (0.1.1)

用户反馈旧版未出现小组件；根因尚未由设备日志证实。验证新版本：账号 → 添加桌面小组件，系统识别状态及数量正确；支持固定时弹系统确认框；不支持时通过桌面选择器；缩放、空数据、登录后刷新、注销均正常。

### v1.30 界面回归（待验证）

检查列表密度及两行分类、淘宝渠道、长标题/运单号、浅深色和大字体、详情摘要、轨迹展开/收起及长按复制、账号状态、退出确认、通知和小组件入口。中通/圆通不可发起未实现的登录。CI 与真机结果分别记录，未验证不标记通过。

### v1.31 多渠道验收（未验证）

使用本人测试账号逐项验证中通密码登录、圆通图形码/SMS、错误验证码、独立注销、重启恢复、Token 过期、只登录中通/圆通时同步及 Widget、单渠道失败缓存保留、切换账号不读取旧缓存。对照官网逐窗口/分页数量，确认亲友件与寄件，验证同单合并后渠道筛选及原始轨迹。禁止记录真实凭据或物流数据。正式签名发布仍须通过真机门禁。


## v1.42 Android 同步升级
- 移除桌面小组件及入口；保留 WorkManager 到站通知。applicationId、Keystore 别名、长期签名工作流均不变。
- 登录过期状态按账号身份持久化；认证请求门禁、中通 S209、分渠道并发及独立刷新、90 秒整体超时；中通仅在 24 小时内完成全量且已有包裹均签收时使用 30 天增量，其余保持 180 天完整范围。
- 5 分钟轨迹缓存；多选换行复制单号/取件码、批量归档、账号组合隔离备注、紧凑已签收行、按驿站分组；Coil 缓存和 220 px 缩略图。
- 登录重新授权会生成新的 Android 账号身份；旧身份的缓存不会混入新会话。没有新增第三方依赖。
- 测试与 Lint 独立于 APK 编译步骤；真实接口、真机和正式签名验收待确认，发布仍须原有 acceptance_verified 门禁。历史小组件记录不代表本版本仍支持。

## Android v1.55 验收

参考 iOS `e83f5fd`，Android 版本号 1.55，versionCode 6。使用 JDK 17、Gradle 8.13 和 SDK 36。回归检查仅使用虚构数据。首次运行发现顺丰费用可见性、小米自提标记缺失时的空指针异常，已为可选字段增加空值处理。

### 本地验证结果

- `gradle --offline --max-workers=3 :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --continue` 成功。30 项测试全部通过，0 跳过，包含原有 10 项、渠道与缓存 11 项、列表和同步 9 项。覆盖同时刷新、取消后接续、同步期间的本地编辑和账号切换隔离。
- Lint 报告 0 错误、17 警告。包括依赖更新、KTX 建议、旧版备份配置、网页登录所需的 JavaScript 和 WebView 多配置文件能力检查。运行时在访问独立配置文件前检查 `MULTI_PROFILE`，旧设备的提示流程仍待验证。
- `apksigner verify --verbose` 通过 APK v2 调试签名检查。`aapt dump badging` 和 `apkanalyzer manifest` 确认包名 `io.github.xdr.cainiaopackages`、版本 1.55 (6)、最低 API 26、目标 API 36，禁用明文传输和备份。交付的 Debug APK 已通过 SHA-256 文件校验。
- [PR #2 的 Android CI](https://github.com/x-dr/CainiaoPackages-Android/actions/runs/52066639046) 已通过。未执行正式签名工作流。

### 待真机验证

- 在支持独立配置文件的系统 WebView 上分别登录顺丰、拼多多、小米和华为。取消登录、切换账号、注销和重启后检查数据隔离。旧 WebView 应提示升级，淘宝、中通、圆通不受影响。
- 用本人账号验证丰巢短信和错误码处理。需要滑块时应停止发送，检查格口、柜件和实际取件码。核实顺丰分页、签收状态、费用隐藏、地址和快递员信息。商城对照订单、物流、图片和驿站。遇到平台风控立即停止。
- 对照首页「进行中」「全部」「签收」「寄件」和渠道计数，检查无运单号订单、同单多来源、筛选、跨分类多选、取件码复制、签收归档与恢复。检查大字号、深浅色和长列表快速滚动。
- 验证手动查询、最近查询清空、手动记录下拉刷新、断网保留旧轨迹和单条删除。检查前后台重复触发、通知权限、首次静默和取件码变化通知。
- 未连接 Android 真机，未使用真实账号，未执行正式签名或升级验收。正式发布仍须通过 P0 和原有签名验收。

## Android v1.55.1 京东快递

### 本地验证结果

- `gradle --offline --max-workers=3 :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --continue` 成功。41 项单元测试全部通过，0 跳过。Lint 报告 0 错误、17 警告。
- 新增 11 项京东测试，仅使用虚构数据。覆盖登录域名、有效空列表、异常响应、收件分页上限、重复分页、状态与收件取件码、菜鸟同单合并、子母单和隐藏轨迹、补查失败与取消、过期后手动查询的渠道选择。
- `apksigner verify --verbose` 通过 APK v2 调试签名检查。与本地 v1.55 调试包的签名证书一致。已用 `aapt` 和 `apkanalyzer` 核对版本 1.55.1 (7)、最低 API 26、目标 API 36、禁用备份与明文传输。交付的 Debug APK 已通过 SHA-256 校验。

### 待真机验证

- 当前环境无 Android 设备，未使用真实京东账号。待检查单独登录京东、取消、重启、过期重登、切换账号、独立退出及缓存隔离。
- 对照京东官网检查最近最多 60 单收件、分页、子母单轨迹、待自提取件码及签收清码。与菜鸟同时登录后，检查同单合并、渠道和承运商筛选、手动查件、断网恢复与到站通知。
- 未执行正式签名、覆盖升级和发布验收。正式发布仍需完成 P0 和回归验证。

## Android v1.55.2 上游功能补充

Android 版本号 1.55.2，versionCode 8。对照上游 `e83f5fd`，所有样例使用虚构数据。

### 本地验证

- `gradle --offline --max-workers=3 :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --continue` 成功。59 项单元测试全部通过，0 跳过。新增 18 项测试，覆盖京东商城订单与快递关联、子母单、多层轨迹、活跃订单补查、异常数据、取消和部分失败、登录域名、手动查件、账号隔离、通知预览和中通驿站。
- Lint 0 错误、19 警告。包括 9 项 KTX 建议、4 项依赖更新、3 项 WebView 功能检查、2 项 JavaScript 提示和 1 项备份配置提示。未关闭检查。首轮发现登录退出代码的缩进提示，已拆开相邻语句。异常测试改为校验协程取消的类型和消息，避免依赖异常对象引用。
- `apksigner verify --verbose` 验证 APK v2 签名通过。与本地 v1.55.1 调试包证书一致。`aapt dump badging` 和 `apkanalyzer manifest print` 确认版本 1.55.2 (8)、最低 API 26、目标 API 36、禁用明文传输与备份。交付的 Debug APK 已通过 SHA-256 校验。

### 待真机验证

- 无 Android 设备、无真实账号测试结果。验证旧京东授权升级、首次登录时取消或勾选商城同步、只连京东、退出重登及切换账号。对照官网核实快递和商城分页、第三方承运商、拆单、自提码、配送员、过期和部分更新提示。
- 验证中通官网短信与滑块、取消登录、密码与网页登录切换、拼多多订单与多多驿站。平台要求补充验证时停止自动请求，返回官网处理。中通官网会话能否用于收件查询、京东商城是否还要求额外的官方请求参数均未实测。
- 未登录查件、手动列表刷新、多选与删除、切换账号后只保留手输号码、详情补查、到站提醒和锁屏隐私待验证。检查菜鸟和京东 App 已安装、未安装两种启动行为。入口仅启动官方 App，不提供原生身份码。
- 本次仍是调试构建。未执行正式签名、真机覆盖安装和 Release 发布。

## Android v1.55.3 完整上游对齐

Android 版本号 1.55.3，versionCode 9。对照上游 `e83f5fd`，所有单元测试样例均使用虚构数据，不包含真实运单、账号、Cookie 或 Token。

### 本地验证

- `gradle --no-daemon --offline --max-workers=3 :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --continue`（通过本地临时镜像脚本预缓存依赖后离线复测）成功。**69 项单元测试全部通过，0 失败，0 跳过**：`BrowsingTest` 9 项、`ChannelTest` 11 项、`JdExpressTest` 11 项、`ParcelTest` 10 项、`UpstreamTest` 18 项，以及新增 `UpstreamParityTest` 10 项（覆盖拼多多 11 种粘贴 Cookie 格式与诊断报错、双域 Cookie 合并、相对/跨年日期规范化、菜鸟坐标与 Logo 分离解析及未签收隐藏码、`PickupText`「已投递」、京东「已评价」与完整表单参数、`StoreParser` `__NEXT_DATA__` 解包与非空优先、小米 SSO 白名单续期与恶意跳转拦截、华为 CSRF 刷新、京东 `__jda` 提取、`ReadPolicy` 禁止重试 TLS/认证/取消、SF 优先路由与 YT 公开兜底、手动刷新元数据保留以及时间/拨号/地图格式化）。
- Lint 报告 **0 错误、0 警告**（实质修复 11 处代码/配置告警并补齐 Android 8–11 `backup_rules.xml` 与 WebView `onRenderProcessGone` 渲染进程崩溃兜底；升级 `activity-compose:1.13.1`、`webkit:1.18.0`、`work-runtime-ktx:2.12.0` 及兼容 SDK 36 / AGP 8.13.2 的最高 `compose-bom:2026.06.01`；对 4 处 `check(commit())`、2 处官方登录页 JS 与 1 处 `compose-bom` 版本锁定保留了带安全/兼容说明的精确局部标注）。
- `apksigner verify --verbose` 验证 `app-debug.apk` 通过 APK Signature Scheme v2 签名校验（1 signer）。`aapt dump badging` 与 `apkanalyzer manifest print` 确认 `package="io.github.xdr.cainiaopackages"`、`versionCode="9"`、`versionName="1.55.3"`、`minSdkVersion="26"`、`targetSdkVersion="36"`、`allowBackup="false"`、`fullBackupContent` 禁用与 `usesCleartextTraffic="false"`。
- Debug APK SHA-256：`d63e5d229da6b1a729baa60c51437fce89b037b8fb98a334e7009759f784fbf5`。

### 待真机验证与阻塞项

- 当前云端 Linux 环境无 Android 真机/模拟器，未使用任何真实账号或真实接口完成端到端实测。
- 待使用本人账号在真机逐项验证：拼多多粘贴 Cookie 与网页双模式切换及重启恢复、中通官网短信提取 `OFFICIAL_TOKEN` 并查询收件、小米商城过期触发 SSO 自动续期、华为商城 `200917` 自动刷新 CSRF 与完整详情、京东商城完整表单参数同步与反查顺丰明细、圆通图形码点击换图与错误保留、详情页快捷拨号与地图定位跳转、9 渠道筛选条与深浅色/大字号滚动表现。
- 本次构建为 Debug 签名包，未执行正式 Release 签名、真机覆盖升级及 GitHub Releases 发布；正式发布仍须通过真机 P0 门禁与 `acceptance_verified` 签名验收流程。

### 京东 WebView 登录修复验证

- 根因：Android 系统 `WebView` 默认自动附带 `X-Requested-With: io.github.xdr.cainiaopackages`，经 `trade.m.jd.com` 跳往 `plogin.m.jd.com/user/login.action` 时会被京东网关重定向至 `noticeWarning.html`。已改为直接进入官方 `/login/login` 入口、兜底重写主框架 `/user/login.action` 跳转，并为 `WebAccountLogin` 统一设置 `MOBILE_BROWSER_UA`。
- 本地验证：`gradle --no-daemon --max-workers=3 :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --continue`（通过临时镜像 init script）成功；**70 项单元测试全部通过（0 失败、0 跳过）**，新增 `JdExpressTest.jdLoginEntryAndActionRewriteAvoidWebViewBlock`；Lint **0 错误、0 警告**；`apksigner verify` 通过 v2 调试签名校验，Debug APK SHA-256：`9386fb5afb7ae6321ba1cc289f454c8241976fed6b8911b3ecc046e91673a855`。
- 待真机验证与阻塞项：当前云端环境无 Android 真机，完整京东交互登录（短信/密码、滑块验证、跳回 `trade.m.jd.com` 订单页及点击「登录完成」验证 `lop-proxy.jd.com` / `api.m.jd.com`）仍待真机实测确认。

