# 我的快递 · Android

独立 Kotlin + Compose Material 3 客户端；iOS 参考项目：[CainiaoPackages](https://github.com/x-dr/CainiaoPackages)。无需独立后端或 Google Play Services。

## Android v1.55.1

对照 [iOS v1.42 至 v1.55 的变更](https://github.com/x-dr/CainiaoPackages/compare/v1.42...v1.55) 移植，基准为 [e83f5fd](https://github.com/x-dr/CainiaoPackages/commit/e83f5fd0717d4f7e9c872abb9d6a78f5673f9791)。新增渠道的真实登录和同步尚待真机验收。

| 渠道 | 授权方式 | 查询范围 |
|---|---|---|
| 淘宝 / 菜鸟 | 淘宝官网 | 包裹、商品、店铺、亲友件和轨迹 |
| 京东快递 | 京东官网独立登录 | 最近最多 60 单收件、商品、配送信息、取件码和轨迹 |
| 中通 | 密码 | 收寄件、亲友件和驿站 |
| 圆通 | 图形验证码和短信 | 收寄件和轨迹 |
| 顺丰 | 顺丰官网 | 最多 60 单、轨迹、线路、地址、费用及快递员信息 |
| 丰巢 | 本人短信验证 | 柜内待取件、取件码和格口位置 |
| 拼多多 | 拼多多官网 | 订单、物流和多多驿站 |
| 小米商城、华为商城 | 各自商城官网 | 订单、商品图和运单 |

### 使用方法

1. 在「账号」里连接自己的账号。新增网页渠道要求系统 WebView 支持独立配置文件。看到订单或运单页后点「登录完成」，列表验证成功才会替换旧账号。拼多多网页登录可能使手机上的拼多多 App 退出登录。
2. 首页默认打开「进行中」。切到「全部」可一起查看签收件和寄件。先选分类，再选账号渠道，再点一次当前渠道可取消。渠道表示数据来源，快递公司可在筛选中单独选择。签收和交易确认收货分别判断。
3. 点取件码复制，长按卡片编辑备注或进入多选。全选只影响当前列表，可跨分类复制单号、取件码或归档签收件。只有订单号的记录不会混入运单号。账号页可开启驿站分组和紧凑显示。
4. 点「查件」输入或粘贴运单号。有轨迹的运单会保存在「手动」，可下拉刷新或逐条删除。清空「最近查询」会保留手动记录。连接京东后，JD 开头的运单优先查询京东快递轨迹。连接顺丰后，在详情或手动查询 SF 运单时可查看平台提供的运单明细。
5. 下拉刷新时可继续浏览。账号页可单独同步、查看上次成功时间，或通过「180 天」同步所有账号并补查中通历史。登录过期后可长按渠道重登。后台刷新和到站通知默认关闭，首次成功同步不通知。

### 连接京东快递

在「账号」里找到「京东快递」，点击「登录账号」。使用本人京东账号在官网完成登录，看到订单页以后点「登录完成」。应用会验证快递收件列表，成功后在首页显示「京东」渠道。只连接京东也可以同步，无需淘宝账号。

「京东」渠道显示京东账号同步的快递收件。若要查看菜鸟等渠道里的京东快递，请切回「全部渠道」，在「筛选」的「快递公司」中选择「京东快递」。两个渠道的同一运单只显示一次。本次接入不读取京东商城订单列表，不提供身份码。

### 隐私与限制

只使用本人授权的账号。遇到额外验证时请按平台要求操作。Android 版不导入外部 Cookie。中通保留密码登录。接口属于非官方集成，返回内容和可用性会随平台变化。请勿在日志、截图和问题反馈中公开账号、凭据和真实物流信息。

## 构建

JDK 17、Gradle 8.13、Android SDK 36，最低 Android 8.0。可用 Android Studio 导入并选择本地 Gradle 8.13；初始未提交未经验证的 Wrapper JAR，可执行 `gradle wrapper --gradle-version 8.13`。构建命令：`gradle :app:assembleDebug`。GitHub Actions 上传 Debug APK（不作长期签名发布）。

[任务](docs/TASKS.md) · [架构](docs/ARCHITECTURE.md) · [验收](docs/TESTING.md)

## 正式发布

在仓库 Actions secrets 配置长期保存的签名密钥：ANDROID_KEYSTORE_BASE64、ANDROID_KEYSTORE_PASSWORD、ANDROID_KEY_ALIAS、ANDROID_KEY_PASSWORD。不要把 JKS 或密码提交到仓库；密钥需要安全备份。

通过实际设备 P0 验收后，在 Actions 手动运行 Android signed release 并勾选 acceptance_verified。CI 执行回归、Lint、Release 编译、APK 签名、校验及 Releases 发布。同版本禁止覆盖；发布前递增 versionCode/versionName。正式发布尚未执行。

## 致谢

新增渠道的解析和交互参考 [CainiaoPackages](https://github.com/x-dr/CainiaoPackages) 及其注明的 [MaYIHEI/patch 快递脚本](https://github.com/MaYIHEI/patch/tree/main/scripting/express)。
