# 我的快递 · Android

独立 Kotlin + Compose Material 3 客户端；iOS 参考项目：[CainiaoPackages](https://github.com/x-dr/CainiaoPackages)。无需独立后端或 Google Play Services。

## Android v1.55.3

对照 [iOS v1.42 至 v1.55 的变更](https://github.com/x-dr/CainiaoPackages/compare/v1.42...v1.55) 完成功能、协议细节与交互体验对齐，基准为 [e83f5fd](https://github.com/x-dr/CainiaoPackages/commit/e83f5fd0717d4f7e9c872abb9d6a78f5673f9791)。真实账号登录、各渠道同步及正式签名发布尚待真机验收。

| 渠道 | 授权方式 | 查询范围 |
|---|---|---|
| 淘宝 / 菜鸟 | 淘宝官网 | 包裹、商品、店铺、亲友件、坐标和轨迹 |
| 京东 | 京东官网独立登录 | 最多 60 单快递收件、30 笔商城订单、第三方运单、商品、驿站与取件码 |
| 中通 | 密码或官网短信登录 | 收寄件、亲友件和驿站（官网登录后提取 Token 加密保存） |
| 圆通 | 图形验证码和短信 | 收寄件和轨迹 |
| 顺丰 | 顺丰官网 | 最多 60 单、轨迹、线路、地址、费用及快递员信息 |
| 丰巢 | 本人短信验证 | 柜内待取件、取件码和格口位置 |
| 拼多多 | 拼多多官网或粘贴 Cookie | 订单、物流和多多驿站（粘贴 Cookie 经 Android Keystore 加密，不挤掉拼多多 App） |
| 小米商城、华为商城 | 各自商城官网 | 订单、商品图和运单（支持小米 SSO 自动续期与华为 CSRF 自动刷新） |

### 使用方法

1. 在「账号」里按「电商平台（5）」和「快递与驿站（4）」连接自己的账号。网页渠道要求系统 WebView 支持独立配置文件。拼多多支持「官方网页登录」和「粘贴 Cookie」双模式，后者支持请求头 Cookie、AccessToken、Set-Cookie、cURL、JSON、Netscape 或单独的 `PDDAccessToken` 值。
2. 首页默认打开「进行中」，顶部两行展示分类下划线标签与 9 渠道圆点筛选条（任意渠道长按均可登录或重登），列表中提供持久化同步状态栏与「待取件按驿站/按时间」「已签收紧凑/标准视图」快捷切换。
3. 待取卡片内嵌取件码通票，点按即可复制并弹出浮动提示；详情页支持下拉刷新、顶部复制菜单（含包裹摘要）、起终点线路条、合并顺丰运单详情以及一键致电快递员/驿站和查看驿站地图位置。长按卡片编辑备注或进入多选，多选复制后弹窗确认数量。
4. 点「查件」输入或粘贴运单号（支持实时格式校验与键盘搜索），从「手动」列表点入时自动刷新实时轨迹。有轨迹的运单自动保存在「手动」并显示相对更新时间，清空「最近查询」前弹出确认，不影响手动记录。连接顺丰与京东时，SF 运单优先走顺丰并补齐顺丰明细；非京东 YT 运单支持圆通公开轨迹兜底。
5. 下拉刷新时可继续浏览。账号页顶部提供连接进度概览、「同步全部账号」与「180 天」快捷入口，各渠道支持单独同步。后台刷新和到站通知默认关闭，首次成功同步不通知。通知默认显示数量，可在账号页开启「通知显示取件详情」。开启后通知中可能包含商品名、驿站和取件码，请留意锁屏隐私。

### 连接京东

在「账号 → 京东 → 登录」打开京东官网，登录本人的账号，看到订单页后点「登录完成」。默认勾选商城订单同步，取消勾选可只同步快递收件。已连接旧版的用户可在账号页点「开启京东商城订单同步」，无需重新登录。重新登录可以重新选择范围。

「京东」渠道显示来自京东的订单和收件。查看所有渠道中的京东快递时，请切回「全部渠道」，在「筛选 → 快递公司」中选择「京东快递」。同一运单合并展示，未发货订单可先按订单号查找。商城或收件列表暂时不可用时，账号页提示「部分更新」，失败部分沿用原缓存。

### 取件与身份码

包裹取件码可直接复制。「待取 → 取件身份码」提供菜鸟、京东官方 App 的启动入口，需在官方 App 内找到对应的取件页面。上游没有独立的个人身份码接口，Android 客户端不生成、不保存身份码，也不会把单号或取件码传给这些启动入口。

### 隐私与限制

- 只使用本人授权的账号。中通短信和滑块验证由官网处理；拼多多粘贴 Cookie 仅保存在本机 Android Keystore，仅向 `yangkeduo.com` / `pinduoduo.com` 官方 HTTPS 域发送，不会绕过验证码或风控。
- 手动输入的运单号和最近查询单独保存在本机，退出账号后仍会保留，可在「手动」和「查件」中分别删除。切换账号后需要刷新才能读取该账号下的物流详情。备注、归档和已授权查询的轨迹按账号组合隔离。
- 服务接口属于非官方集成。平台要求额外验证时，请前往官网完成验证。请勿在日志、截图和问题反馈中公开账号、凭据和真实物流信息。新增流程与界面细节尚待真机验证。

## 构建

JDK 17、Gradle 8.13、Android SDK 36，最低 Android 8.0。可用 Android Studio 导入并选择本地 Gradle 8.13；初始未提交未经验证的 Wrapper JAR，可执行 `gradle wrapper --gradle-version 8.13`。构建命令：`gradle :app:assembleDebug`。GitHub Actions 上传 Debug APK（不作长期签名发布）。

[任务](docs/TASKS.md) · [架构](docs/ARCHITECTURE.md) · [验收](docs/TESTING.md)

## 正式发布

在仓库 Actions secrets 配置长期保存的签名密钥：ANDROID_KEYSTORE_BASE64、ANDROID_KEYSTORE_PASSWORD、ANDROID_KEY_ALIAS、ANDROID_KEY_PASSWORD。不要把 JKS 或密码提交到仓库；密钥需要安全备份。

通过实际设备 P0 验收后，在 Actions 手动运行 Android signed release 并勾选 acceptance_verified。CI 执行回归、Lint、Release 编译、APK 签名、校验及 Releases 发布。同版本禁止覆盖；发布前递增 versionCode/versionName。正式发布尚未执行。

## 致谢

新增渠道的解析和交互参考 [CainiaoPackages](https://github.com/x-dr/CainiaoPackages) 及其注明的 [MaYIHEI/patch 快递脚本](https://github.com/MaYIHEI/patch/tree/main/scripting/express)。
