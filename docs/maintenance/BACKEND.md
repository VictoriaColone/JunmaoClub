# 君茂竞技 · 后端维护手册

当前源码的品牌为「君茂竞技」（Junmao Esports）。品牌配置、官方商品展示、新用户默认欢迎语和新支付交易描述使用当前名称。

2026-11-27 本地代码已接入可选 Redis，阿里云部署尚未启用。见 [Redis 接入](../SERVER.md#接入-redis)。

2026-11-26 本地改名：`GET /v1/club`、新账户欢迎文案和微信收银台新交易描述使用「君茂部落」。旧官方商品由目录接口以新名称展示，新订单使用当前展示标题生成快照，历史快照保留。改名没有新增数据库迁移，云端验收环境仍运行原部署版本。

| 项目 | 当前基线 |
|---|---|
| 产品版本 | **1.1.18**，前后端共用产品版本 |
| 发布状态 | **1.1.18 生产后端及网关已部署**。小程序已上传开发版，未提交审核 |
| 核对日期 / 初始源码基线 | 2027-01-01，Asia/Shanghai / `33695dc` |
| 数据库结构 | 本地与生产均为 **V54**，详见下方记录，详见[迁移记录](DATABASE.md) |
| 公网浏览器来源 | `veteranclub.icu`、`junmaoclub.com`、`junmaoclub.cn` 各自的 `https://www.*` 与 `https://ops.*`，均使用同源 `/api/` |
| 配套手册 | [前端：页面与入口](FRONTEND.md) · [数据库：表与字段](DATABASE.md) |

## 2027-01-01 · 1.1.18 开发记录

### 俱乐部佣金和介绍人结算（生产已部署 V54）

- 本店管理员用 `GET/PATCH /v1/admin/club-default-commission` 读写 `defaultCommissionBps` 和 `referralBps`，初始值为 1500 和 200 基点。旧请求省略返点时沿用现值。返点不能超过默认抽佣或本店已入驻陪玩的最低抽佣。成员单独调佣也不能低于返点。平台、俱乐部独立抽佣及合计上限沿用原规则。
- `POST /v1/orders` 选填 `referrerId`，传入时需指定商品。创建订单和支付时核验该账号有效且有商品所属俱乐部的陪玩资格。无需同游戏、同服务或正在接单。下单人、接单人具备该资格均可被选择。介绍关系不授予订单访问、联系信息或履约权限。订单仅向下单人和有权限的后台展示介绍人，比例和返点金额仅后台可见。
- [CommissionAmounts](../../server/src/main/java/cn/normanclub/business/CommissionAmounts.java) 按订单锁定返点比例。确认完成时以扣除已确认退款后的净额乘以比例，按分向下取整一次，从俱乐部收益中支付。无介绍人时不支付。团队服务报酬不变，若介绍人也参与服务则合并为同一笔收入。净额为 100 元、平台 0%、俱乐部 15%、返点 2% 时，服务报酬 85 元、推荐返点 2 元、俱乐部收益 13 元。
- `earnings` 汇总服务报酬和推荐返点，`team[].earnings` 仅为服务报酬。钱包结算明细的 `referralAmount` 为其中的返点金额。退款按原比例重算并冲回，收入受原冻结期、提现规则、真实到账和金币对账约束。未验证真实支付。
- 本地集成测试覆盖资格与跨店隔离、比例上下限、快照、确认记账、同人合并、部分和全额退款及模拟金币对账。331 项服务端测试通过，包含独立 Redis 测试。隔离构建首次缺少历史迁移样例，补齐仓库内的 SQL 文件后相关用例重跑通过。
- 2027-01-01 备份 RDS、服务包、前端和网关配置后切换至 `4abe7cd`，健康检查为 UP。三域源站核验用户端公共默认值、俱乐部陪玩目录、未登录后台接口拒绝访问、来源隔离及商品查询。`junmaoclub.com` 同时完成公网核验，其余域名未变更解析。

### 首页商品及俱乐部付费广告（生产已部署 V53，初始未开放预约）

- [接口定义](../../server/openapi.json)和 [HomeAdController](../../server/src/main/java/cn/normanclub/admin/HomeAdController.java) 使用后台会话，写入校验 CSRF。前缀为 `/v1/admin/home-ads/{kind}`，列表为 `products` 或 `clubs`。官方可读 `GET /slots`、`GET /reviews` 和 `GET /reviews/{id}/cover`。仅可操作的官方管理员能用 `PATCH /slots/{number}` 设日价和开放状态，用 `POST /reviews/{id}` 审核。没有投放天数设置。
- 本店主理人或自营店管理员用 `GET /available?targetId=…` 选本店卡片，用 `POST /checkout` 预订，`GET /mine` 与 `GET /mine/{id}` 查本店记录。官方审核列表只显示已核实付款的申请。列表每页 20 条。禁止客户端指定金额、时长和俱乐部归属。
- [HomeAdService](../../server/src/main/java/cn/normanclub/business/HomeAdService.java) 用北京时间、自然日和闭区间。仅当选择今天起投且今天过审时立即投放，今天剩余时段免费。未来起投从所选日零点开始，全期计费。最少买 1 天。起止日期均须位于今天至今天加 14 天之内。计费开始即审核截止时间。选 1 至 3 号且今天是 1 号，收两天。此时选 3 至 5 号，收三天。
- 预约锁定列表，复核报价日、价格修订号与卡片版本，排除同位或同卡重叠，空闲区间覆盖赠送时段。付款窗口最长 10 分钟，距审核截止不足或等于 60 秒时不再接受该档期。外部调用在预约事务提交后执行。审核通过且在档期内的卡片才参与原有推荐排序，其他筛选和价格排序保持原规则。改动关键素材、下架或停业会暂停展示，恢复所审内容后才可恢复展示。
- 广告使用现有微信直连 Native 通道和 `/v1/payments/notify/wechat`，复用 APIv3 公钥验签、解密与渠道配置。核实商户、应用、交易渠道、订单、金额和币种后才自动送审。广告单与用户支付、收益、热度、虚拟支付隔离。未付款过期先查询再关单，逾期确认收款、付款时卡片失效、审核拒绝或超时都申请全额原路退款。每单只用一个退款单号，重试前先查原退款，通知或查单确认成功才记已退款。关闭或异常退款进入「退款异常」，由运营核对商户平台原单。
- `HomeAdRunner` 受 `jobsEnabled` 控制，独立线程每轮结束 5 秒后查下批，最多 20 单，租约 120 秒。处理订单查单、关单、审核超时和退款核验。请监控超期任务、支付核验异常和退款异常。
- 本地服务端 326 项测试通过，无跳过，覆盖预约并发、重复通知、延迟到账、审批权限、档期、退单幂等、SDK 参数及签名样本。未进行真实资金联调。详见[支付核对记录](#首页广告微信-native-支付核对记录)。
- 2027-01-01 北京时间 10:33，生产已切至 `d5cc400`，版本目录为 `/opt/junmao-production/20270101-1-1-18-ads-d5cc400`。旧服务包、前端、网关和服务配置保存在同级 `ops-20270101-1-1-18-ads-d5cc400/backup/`。已复核发布文件校验值，服务健康状态为 `UP`，Nginx 配置检查通过。三套域名源站的公开商品搜索、筛选、价格与热度排序正常，广告可用档期、定价列表与审核列表均拒绝未登录访问（HTTP 401）。
- 生产定时任务和 Native 通道已启用。商品和俱乐部各五个坑位默认关闭，保留原排序。网关通知入口已检查，微信真实支付与退款回调仍待联调。

### 产品版本标识（此前已发布到开发版）

- 按所有者指令从 1.0.2 调整为 1.1.18，已核对两个前端入口与 API 产品版本。小程序开发版同步为 1.1.18（1118）。本次版本标识调整不改变构建坐标、迁移版本或历史发布快照。

## 2027-01-01 · 1.1.18 商品目录、玩法和封面（生产 V52）

- `GET /v1/catalog/products` 省略 `serviceType` 时返回组队与护航商品。可指定 `playCategory`。单俱乐部非收藏查询的第一页返回该店当前游戏范围内的全部在售玩法 `playCategories`，不受当前页或已选玩法限制。游戏 ID 来自平台游戏目录。
- `sort` 支持 `recommended`、`priceAsc`、`priceDesc`、`heatAsc` 和 `heatDesc`。仅默认排序使用商品广告位。按排序值、商品 ID 和配置版本续页。切换筛选或排序需要重新查询第一页。
- `heat` 由同店同商品已支付订单的 `copies` 求和，排除未付款、已取消和已全额退款。部分退款保留原购买份数。小时数不作份数。无订单为 0，前端少于 100 份隐藏。创建与修改商品均拒绝传入 `heat`。
- `POST /v1/admin/products` 要求非空 `playCategory`（1～16 字，保留「全部」）。`PATCH /v1/admin/products/{id}` 可改类目。`cover` 接受最长边 640 像素的方形 JPEG 数据 URL，解码上限 45 KiB，省略保留，空串移除。服务端重新编码，列表只发 `coverUrl`。下架的封面只供本店有权限的人员预览。商品服务类型仍决定下单规则。
- 网关沿用 64 KiB 的普通请求上限。商品新增、编辑只对匹配 JPEG 数据 URL 格式的 `cover` 字段沿用图片字段处理，其他字段继续检查。发布时同步 `deploy/public/junmao-waf.conf`，在带 Nginx 和 ModSecurity 的环境运行 `deploy/public/verify_waf.py` 验证。
- 本地 HTTP 集成测试覆盖混排、跨页排序、玩法、有效份数、拒绝手填热度和图片权限。升级顺序为备份、V52 和后端、管理后台及用户端。详见 [OpenAPI](../../server/openapi.json)。
- 2027-01-01 上海时间 08:45，已部署 `bbd10e1` 至 `/opt/junmao-production/20270101-1-1-18-catalog-bbd10e1`。备份及切换记录在同级 `ops-20270101-1-1-18-catalog-bbd10e1`。Java 21 生产构建，含临时 Redis 集成测试在内的 320 项本地测试全部通过。[GitHub Actions](https://github.com/VictoriaColone/JunmaoClub/actions/runs/53063874289) 的 MySQL 8.4 集成测试、验收包测试和前端构建均通过。20 项网关单测、服务器本机隔离的 Nginx 和 ModSecurity 测试、生产 `nginx -t` 均通过。服务健康状态为 UP。
- 三套域名的源站均已核对 83 个发布文件、页面与入口资源、商品混排、搜索、玩法筛选、价格及热度排序、管理接口鉴权和支付通知隔离。公网 `junmaoclub.com` 复验通过。临时分块及本机阿里云 OAuth 配置已清理。未在生产发起订单或修改商品。

## 2026-12-30 · 1.0.2 俱乐部提现开放日与冻结期（已部署）

- `GET /v1/admin/club-withdrawal-settings` 返回会话所属俱乐部的规则。`PATCH` 要求同时提交 `withdrawalDays`（1 至 7 对应周一至周日，至少选一天，不得重复）与 `freezeDays`（0 至 30 的整数）。默认每周二、周四开放，冻结 7 天。仅营业或暂停营业的本店管理员可以读写，更新时锁定俱乐部，有变化才写审计。详见 [OpenAPI](../../server/openapi.json)。
- 买家确认或系统自动确认完成时，[钱包服务](../../server/src/main/java/cn/normanclub/wallet/WalletService.java)按订单所属俱乐部当时的冻结期计算每笔真实收入的 `release_at`，一天为 24 小时。改配置不重算已入账收入。普通微信须核实实付，金币收入还须通过渠道对账。对账提前完成不缩短冻结期，晚于到期时间也不重新计时。原有售后暂停、模拟收入限制继续生效。
- `GET /v1/wallet` 的 `clubs[]` 增加 `withdrawalDays`、`freezeDays` 和服务端按北京时间判断的 `withdrawalOpenToday`。未对账金币收入计入 `virtualPending`，已对账但冻结期未满的收入计入 `pending`。非开放日保留 `available` 已解冻额。已申请提现的锁定额仍为 `frozen`。
- `POST /v1/wallet/withdrawals` 对银行卡和微信收款码均校验当前开放日和该店已解冻金额，非开放日返回 409。变更开放日适用于所有新申请，不影响已提交的审批、付款、撤销及原申请的幂等重试。平台虚拟支付提现任务及俱乐部结算规则不变。
- 本地后端构建成功，316 项测试通过，未配置独立 Redis 的 2 项集成测试跳过。H2 和接口测试覆盖权限隔离、星期切换、冻结期边界、历史解冻时间、金币提前对账、两种提现方式及申请重试。测试未连接真实支付渠道。
- 18:43（北京时间）生产服务已切换至 `2241cb2`，重启期间公网请求曾短暂返回 502，随后恢复 200。核对健康状态、服务包、网关、83 个发布文件及三个域名的源站隔离。各域名匿名请求提现设置、成员钱包均返回 401，旧建群页面仍返回 404。公网 `junmaoclub.com` 隔离检查通过。未发起真实提现。

## 2026-12-30 · 1.0.2 撤回自营接单建群功能

- 生产后端和网关已恢复到 12 月 26 日的 `cf5f42e` 部署。接单不再创建建群任务或向企微推送，客服管理、企微通讯录选人和建群确认接口已撤下。企微应用设置保留，服务不再加载该应用的配置和凭据。
- 核验了服务包、网关和服务配置。健康检查和三个站点的俱乐部信息接口均返回 200。未恢复整库，已执行的迁移和业务数据保留。

## 2026-12-26 · 1.0.2 虚拟支付提现成功时间

- 官方管理员通过 `GET /v1/admin/wallet/virtual-settlement` 查看 `withdrawals[].successConfirmedAt`。仅成功记录返回系统查单确认成功的 Unix 毫秒时间，其余状态为空。原 `createdAt` 仍表示发起时间。
- [只读历史查询](../../server/src/main/java/cn/normanclub/wallet/VirtualWithdrawalHistory.java)复用同一条查询，不调用微信，不改提现任务、账户、金额或权限。接口测试分别校验两笔成功记录的发起与确认时间，以及其他三种状态不返回成功时间。
- 上海时间 22:13 部署 `cf5f42e`，服务恢复健康。已用生产包的查询类和只读连接核对历史记录，匿名访问接口返回 401。服务端 310 项测试通过，含补齐隔离目录中旧迁移脚本后的复测。

## 2026-12-26 · 1.0.2 官方管理员授权与只读隔离（已部署生产）

- [登录服务](../../server/src/main/java/cn/normanclub/auth/AuthService.java)在密码签发、微信扫码识别及电脑领取时检查工作站。官方入口要求启用的官方管理员。旧客户端省略 `workspace` 沿用俱乐部登录，仍须通过各资源的服务端鉴权。`GET /v1/auth/session?workspace=official` 对无权限账号返回 403。管理会话中的 `official` 只表示归属，`officialAdmin` 标识官方工作站权限，权限来源为服务端当次查库结果。
- [权限判断](../../server/src/main/java/cn/normanclub/security/Actor.java)仅认 `club_id=official` 下的 `admin` 或显式授权的 `viewer`。注册用户目录、官方管理员目录、跨俱乐部查询、平台游戏、分享、广告位、开关、虚拟支付对账及平台提现历史均使用此边界。原财务、客服与普通访客保留各自俱乐部内的权限，不能使用官方专属接口。
- 可浏览管理员按 `viewer` 签发，禁止业务写请求及方法覆盖，保留本人管理微信登录绑定、配对和退出。用户联系与收款详情、俱乐部收款详情及管理写操作仍要求官方 `admin`。具体请求见 [OpenAPI](../../server/openapi.json)。
- [StaffService](../../server/src/main/java/cn/normanclub/admin/StaffService.java) 的 `GET /v1/admin/staff?adminsOnly=true` 仅返回官方管理员。可浏览账号始终限定为管理员目录。可操作账号沿用无筛选参数的员工列表和旧 `role` 创建方式，普通 `viewer` 不获官方权限。新增官方管理员用 `POST /v1/admin/staff` 提交 `username`、`name`、`password` 和 `access`（`view` 或 `operate`）。`PATCH /v1/admin/staff/{id}` 每次仅提交 `access` 或 `disabled`。只有已有官方管理员可被调权。原员工启停保留，其他俱乐部账号不可修改。
- 创建和变更时在事务内锁定可操作管理员并复核操作者。禁止修改自身或内置管理员，至少保留一位可操作账号。实际变更撤销目标会话和挑战，轮换已绑定微信的绑定标识，已确认的旧扫码请求无法兑换新会话。恢复需重新登录，保留微信绑定。
- 本地服务端 310 项测试通过，含 Redis 集成测试。覆盖密码、扫码模拟、旧会话、只读限制、旧访客与第三方主理人拒绝、已失权操作者及本人和内置账号保护。发布先执行 [V47](DATABASE.md)，再更新服务和管理后台。
- 上海时间 21:56 部署 `20cd64c`，服务健康检查为 `UP`。三域源站和已解析的 `junmaoclub.com` 公网入口通过隔离检查。匿名访问官方会话、管理员目录和用户目录均返回 401，扫码登录状态接口可用。网关仅切换静态目录，保留 WAF 规则。生产验证未登录真实账号或变更权限。

## 2026-12-26 · 1.0.2 管理员服务号扫码登录（已部署生产）

- [StaffWechatController](../../server/src/main/java/cn/normanclub/auth/StaffWechatController.java) 和 [StaffWechatService](../../server/src/main/java/cn/normanclub/auth/StaffWechatService.java) 为官方、俱乐部后台共用。已启用的管理账号才可绑定，单个微信只能绑定一个管理账号。普通用户身份、手机号、昵称及用户端微信绑定均不用于授予管理权限。
- 复用现有服务号凭据与 [微信网页授权](https://developers.weixin.qq.com/doc/service/guide/h5/auth.html) 的 `snsapi_base`。后台 `ops` 只能为同一主域的 `www` 生成二维码，回调固定为 `https://www.<主域>/mobile/static/staff-wechat/confirm.html`。每站需启用 HTTPS、安全 Cookie、精确的两条允许来源和该站网页授权，微信侧须允许对应的完整 www 域名。不得把浏览器给出的跳转地址直接拼入授权请求。
- 电脑、手机使用各自的短期 Secure、HttpOnly、Host-only Cookie。二维码只有随机票据，手机在交换微信凭据前消费一次性 state，回调与确认分别校验手机 Cookie。原电脑持有独立凭据，领取时加行锁校验站点、工作站、账号状态、归属和绑定版本，再通过原 staff 会话入口发放登录 Cookie。官方工作站只允许官方 admin，俱乐部沿用账号角色和范围。未确认、取消、过期、重复领取都不能登录。
- 绑定、换绑要验证管理密码、原会话、CSRF 和手机配对码。每个请求最多尝试五次配对。确认绑定或解绑后撤销其他管理会话，运维重置管理密码同时移除微信绑定。手机不发放管理会话，用户的原登录状态独立保留。
- 发布顺序见 [V46](DATABASE.md)。三套域名一并更新 [网关](../../deploy/public/isolated.py)，完成 `nginx -t` 后重载。轮询继续受后台、写请求和 API 限流。
- 上海时间 20:43 已部署 `b4e6c43` 至 `/opt/junmao-production/20261226-1-0-2-staff-wx-b4e6c43`。已备份旧包和配置，保留原 WAF 及一键登录覆盖文件。健康状态为 UP。三个主域通过源站校验，`junmaoclub.com` 公网复测通过。验证了两个后台的扫码入口、二维码生成、轮询、手机授权地址、取消及失效，未代管理员进行真实微信授权。临时上传公钥和本机 CLI 临时配置已清理。


## 2026-12-26 · 1.0.2 两个新站接入本机号码一键登录

- 14:22 在阿里云号码认证服务中完成两套 H5 方案配置。「君茂竞技COM」对应 `https://www.junmaoclub.com`，「君茂竞技CN」对应 `https://www.junmaoclub.cn`。源地址不带末尾斜杠，页面地址在源地址后加 `/`。原站继续使用原方案。
- 14:24 生产服务通过 `95-junmao-h5-phone-sites.conf` 引入仅 root 可读的 `/etc/norman-club/h5-phone-sites.env`，分别设置 `H5_COM_PHONE_SCENE` 和 `H5_CN_PHONE_SCENE`。后续换包须保留该覆盖文件。变更前配置保存在 `/opt/junmao-production/ops-20261226-h5-phone`。仅重启服务加载配置，未修改程序包、数据库、网关和 DNS。
- `H5SiteTest` 与 `AliyunH5PhoneLoginTest` 共 7 项通过。源站使用各自域名验证三站的 `GET /api/v1/auth/phone/channels` 与 `POST /api/v1/auth/phone/h5/token`，均返回 200 和有效的令牌字段，响应禁止缓存。跨站请求返回 403。COM 站公网复测通过，CN 站保留暂停解析。
- 控制台显示两套方案均已同步至移动、联通和电信。未执行真实取号、注册或登录。新建 H5 方案的中国移动生效时间受运营商审核影响，见[阿里云号码认证方案说明](https://help.aliyun.com/zh/pnvs/user-guide/number-certification-program-management/)。

## 2026-12-26 · 1.0.2 三域名同步部署

- 生成生产网关时始终指定 `--extra-domain junmaoclub.com --extra-domain junmaoclub.cn`，保留 `veteranclub.icu`。三套根域、www、ops、api、notify 使用同一版本的页面、接口及访问控制，发布范围不取决于当时的 DNS。证书、备案号、站点凭据和回调地址按各自域名配置。
- 三个 www 站点统一保留微信支付通知及虚拟支付推送的精确兼容路径，沿用 notify 入口的限流和验签。域名独立的 notify 仍为各站新交易的通知入口。
- 网关单测 19 项通过，含三套规则的一致性比较。在源站运行 `python3 deploy/public/check_origins.py --local --domain all` 可绕过 DNS，按各站主机名检查证书、跳转、静态资源、来源隔离、鉴权与回调路径。启用解析时需另测公网和第三方渠道。
- 生产部署提交 `04ead23`，上海时间 14:06 切换完成。网关 15 个 HTTPS 主机、9 个页面入口、各站备案号、微信校验文件和静态资源均通过源站验证。WAF 配置未变。公网复测 `junmaoclub.com` 通过，另两域解析仍暂停。未变更 DNS。
- 三站的微信网页登录、短信、JSAPI 及 Native 开关均为开启。两个新站的本机号码认证于当日 14:24 补齐，见上方记录。未代用户发短信、登录或下单。

## 2026-12-26 · 1.0.2 平台和俱乐部独立抽佣（已部署生产）

- 新建订单写入 `independentCommission=true`，锁定当时的平台比例。成员加入订单时锁定所在俱乐部对该成员的比例，个人配置优先于入驻默认值。审核、改比例、指定成员、付款、接单、改派和协作均检查比例。平台比例与默认值、每位成员的比例分别合计不得超过 10000 基点，允许任一方为零。
- 计费基数为订单金额减已确认退款，单位为分。平台抽佣按基数乘平台比例向下取整。多人先均分基数，余分按加入位置分配。每人先按原规则计算其份额扣除俱乐部抽佣后的金额并向下取整，再减去该人应分摊的平台抽佣，最低为零。各人分摊的平台金额按相邻累计份额的抽佣差计算，合计等于整单平台抽佣。
- 订单列表、详情、记账及退款共用 `CommissionAmounts`。既有订单按原规则计算，旧成员抽佣已含平台份额，不能再次扣除。仅明确入账的渠道手续费调整减少对应成员的报酬，报表从俱乐部应收中剔除该手续费。常规下单与对账不自动新增手续费。成员提现与俱乐部应收结算仍独立。
- 配套 V45。用隔离库验证新旧规则、零比例、合计上限、订单快照、多人尾差、退款、成员入账与报表。本地累计通过 299 项服务端测试，含临时 Redis 上补跑的两项集成测试。未发起真实渠道转账。

## 2026-12-23 · 1.0.2 微信支付异步回调域名按当前 H5 站点自动跟随（已部署生产）

- `H5Site.notifyOriginFor` 与 `WechatConfig.notifyUrl(siteOrigin)` 支持按发起下单的 H5 站点白名单自动路由微信支付（JSAPI、Native、H5）异步通知地址：`www.junmaoclub.com` 对应 `https://notify.junmaoclub.com/api/v1/payments/notify/wechat`，`www.junmaoclub.cn` 对应 `https://notify.junmaoclub.cn/api/v1/payments/notify/wechat`，`www.veteranclub.icu` 及默认回退对应 `https://notify.veteranclub.icu/api/v1/payments/notify/wechat`。
- `PaymentController` 与 `PaymentService` 在 `creating` 阶段将经过白名单核验的 `siteOrigin` 写入临时参数，由后台预下单任务 `WechatGateway` / `WechatWebPrepay` 读取并签发对应域名的 `notify_url`，确保阿里云上任意启停其中 1～2 套域名时，其余在用域名的微信支付下单与异步回调闭环不受影响。
- 验证：`H5SiteTest`、`WechatWebPrepayTest` 及 `cn.normanclub.payment.*Test` 全量支付单测全部通过；无数据库迁移，Flyway 保持 **V44**，产品版本保持 **1.0.2**。
- **生产部署**：2026-12-23 17:11（上海时间）切换至 `/opt/junmao-production/20261223-1-0-2-failover`（drop-in `zzzzzzzzzz-junmao-20261223-failover.conf`，原配置备份于 `/opt/junmao-production/ops-20261223-1-0-2-failover`，JAR SHA-256 `d3fb5ddfd483ebbc19cd14a3617c5e0ef4e979e31e6687ccb8dad58eb0ef184a`），`127.0.0.1:8092/actuator/health` 返回 `UP`，三套域名的 H5、后台、小程序 API 与支付通知隔离核验通过；临时 SSH 公钥与阿里云 CLI OAuth 凭据已清理。

## 2026-12-23 · 1.0.2 启用 junmaoclub.com 与 junmaoclub.cn 全站多域名（已部署生产）

- 阿里云 DNS 已为 `junmaoclub.com`、`junmaoclub.cn` 补齐 `@`、`www`、`ops`、`api`、`notify` A 记录指向生产机；Certbot 通过 HTTP-01 webroot（`/var/www/junmao-acme`）签发 `junmaoclub.com` 与 `junmaoclub.cn` 两张 5-SAN 正式证书并接入 `certbot.timer` 自动续期（旧单主机过渡定时器 `junmao-h5-webroot.timer` 已停用）。
- `deploy/public/isolated.py` 新增 `--extra-domain` 支持输出多套全站分域策略（共用 ModSecurity WAF、限流与上游）；生产 `/etc/nginx/conf.d/junmao-public.conf` 已切换为 `veteranclub.icu`、`junmaoclub.com`、`junmaoclub.cn` 三域共 15 个主机并存。
- 服务端新增覆盖配置 `zzzzzzzzz-junmao-20261223-domains.conf`：`--club.allowed-origins` 扩展为三域的 `www` 与 `ops` 共 6 个精确 HTTPS 来源，同时启用 `H5Site` 独立站点配置（`com` 备案号 `赣ICP备2026033610号-3`、`cn` 备案号 `赣ICP备2026033610号-4`，两站均已开启 `wechat=true`、`jsapi=true`、`native-pay=true`，支持服务号网页授权登录/绑定、微信内 JSAPI 支付与 PC 端 Native 扫码支付）。
- 公网实测 3 套域名共 15 个 HTTPS 入口：根域 302 跳 `www`、`www` 首页及各自备案号返回、`MP_verify` 校验文件、跨域 `403` 拦截、`ops` 及 `/admin/official` 与管理 API `401` 鉴权、`api` 目录读取、`notify` 回调隔离全部通过；临时 SSH 公钥与阿里云 CLI OAuth 凭据已清理。

## 2026-12-23 · 1.0.2 后台日期查询（已部署生产）

- 新增 `GET /v1/admin/orders`。仅按员工会话所属俱乐部查询，使用既有员工订单视图。按下单日期、关键词、游戏、类型分组统计各状态笔数，再按选中状态分页。创建时间和订单号倒序，默认每页 8 笔，最多 200 笔。普通订单接口和大厅行为不变。
- 官方 `GET /v1/admin/clubs/reports/orders` 按下单日期筛选，`GET /v1/admin/clubs/reports/revenue` 按完成日期筛选。打手列表不接受日期。官方收益查询仍兼容老后台的 `cutoffDate`，不能与 `endDate` 同传。批量结算写接口继续核对截止日期、指定订单与金额。
- 本店 `GET /v1/admin/wallet/overview` 与 `GET /v1/admin/wallet/revenue` 使用同一完成日期范围，覆盖汇总、来源、陪玩资金及明细。筛选不影响实际付款、资金解冻和提现审批。
- 日期参数为可选的 `startDate`、`endDate`，格式 `YYYY-MM-DD`。按上海自然日包含首尾两天，省略任一端即不限该端，日期无效或倒置返回 400。先更新服务端，再更新管理端。已在本地通过接口、权限、日期边界、批量结算和验收测试，详见 `server/openapi.json`。
- 2026-12-23 已部署到生产（功能提交 `a71b4e49`）。启动后健康检查为 `UP`，五个报表查询接口的匿名请求均返回 401。H5、管理后台、小程序接口与微信通知入口的隔离检查通过。生产验证未执行结算或支付操作。

## 2026-12-22 · 1.0.2 小程序受限测试账号（已部署生产）

- 用户密码登录沿用现有 BCrypt 校验、请求限流和凭据变更复查。仅在本项目小程序请求、用户 Bearer 模式、没有命中普通手机号时查找独立测试凭据。来源信息只用于区分客户端。每次请求还会核对会话、账号、凭据和接单资料。普通用户的注册、实名、微信绑定、付款及 H5 登录流程保持原样。
- 测试账号的 `GET /v1/account/identity` 返回 `status=simulated`、`verification=not_verified`、`adult=false`、`canOrder=true`。只有服务端预置账号享有下单资格。未登记真实姓名、证件、年龄或同意记录，也不允许提交这些资料。运营端按真实登记情况显示。
- 写操作限定为退出、买方下单、取消、确认、退款及对应虚拟支付流程。禁止接单、入驻、提现、独立充值、绑定微信、改资料和管理操作。旧账号的年龄门槛和小程序 iOS 商品策略仍然生效。
- 测试账号的微信绑定查询使用 `orderPaymentByCode` 单独表示订单付款能力。通过微信服务端换取当次登录凭证，付款人保存在原支付上下文。重试和扣款匹配原 OpenID，退款缓存另校验账号、支付单和付款人。未建立共享账号的微信登录绑定。余额不足按差额唤起正式收银台，充足时正常扣金币。支付成功实际进入履约流程。
- 已核对发布前全量备份、服务包及切换后的健康状态。服务端 290 项测试中 288 项通过、2 项 Redis 集成测试跳过。生产验证覆盖密码登录、会话、模拟身份、个人资料、微信付款能力和退出失效，未在生产发起订单或扣款。停用时先禁用账号并撤销会话，妥善处理未结订单及退款后再移除专用凭据或回退服务。

## 2026-12-22 · 1.0.2 小程序分享配置与封面接口（已部署生产）

- 官方管理员使用 `GET /v1/admin/share` 读取 `title`、`imageUrl`、`revision`。保存使用 `PATCH /v1/admin/share`，须携带员工会话、CSRF、`title`、`expectedRevision`。标题按公开内容规则校验，过期版本返回 409，保存和审计在同一事务内完成。审计只记录操作和版本，省略图片及 URL。
- 不提交图片字段时保留原图。传 `cover` 上传 5:4 的 JPEG 数据，服务端限制 420 KiB 及 1000 × 800 像素并重新编码。传 `imageUrl` 设置公开 HTTPS 地址，空字符串恢复包内图。二者互斥，服务端不请求外链。
- `GET /v1/catalog/share` 公开返回标题和图片地址。上传图地址为 `/v1/catalog/share/cover?v=上传时的配置版本`，仅当前图片可下载。只改标题时此地址保持不变。微信客户端自行解析 API 根地址，外链直接传入分享参数。
- 已更新网关配置和 WAF，员工域名放行分享封面 GET，管理接口 `/api/v1/admin/share` 的上传请求体上限为 768 KiB。二进制字段处理仅限该路径 PATCH 的 `cover`。本地 Spring 集成测试已验证授权、CSRF、并发冲突、图片读写和回退，网关配置渲染测试通过。
- 上海时间 11:57 已切换至 `/opt/junmao-production/20261222-share-v44-7b2be92c`，JAR SHA-256 为 `7b2be92c70b4ce11577728828b94e8150742665a84fa055ac40d267f7bb03227`。原提现展示配置和用户 H5 保持不变。生产机隔离网关验证通过，应用重启 37 秒后恢复健康，已核对公网分享响应、鉴权和域名隔离，11:58 复查通过。
- 备份、切换记录和回滚脚本保存在 `/opt/junmao-production/ops-20261222-share-v44-7b2be92c`。当前服务仍依赖前一版本的提现展示环境文件，须保留原目录。

## 2026-12-22 · 1.0.2 虚拟支付渠道提现查询（已部署生产）

- `GET /v1/admin/wallet/virtual-settlement` 在原有官方管理员、财务、只读员工权限内增加 `withdrawals`。每笔返回 `createdAt`（发起时的 Unix 毫秒）、`withdrawNo`（商户提现单号）、`amount`（分）和 `status`。状态 `submitted / processing / succeeded / failed` 分别显示待确认、提现中、提现成功、提现失败。查询只读本地记录，微信查单仍由现有定时任务完成。
- [微信虚拟支付提现查单](https://developers.weixin.qq.com/miniprogram/dev/server/API/VirtualPayment/api_query_withdraw_order.html)未提供出入款账户。可选环境变量 `WECHAT_VIRTUAL_WITHDRAW_ACCOUNTS` 仅用于显示 `sourceAccount`、`destinationAccount`，留空即可只返回核心字段。每项格式为 `首笔提现单号:出款账户:脱敏入款卡号`，多项用英文逗号分隔，两项账户均可留空。卡号仅允许首尾各两位数字和中间 8 至 15 个星号，禁止填入完整卡号。
- 切换账户时保留原项，追加新账户首笔提现单的配置，重启后按同一小程序、同一 Offer 和业务日期匹配。配置无效时隐藏账户，保留提现列表，不改变微信绑定的银行卡和实际出款流程。已在本地验证跨渠道隔离、换卡、无账户与非官方账号拒绝访问。
- 上海时间 10:21 部署至 `/opt/junmao-production/20261222-xpay-history-e5244b54`，JAR SHA-256 为 `e5244b544abfc85965d9d66e59d1752f739a4011fab26faa6859770361d3b8dd`。服务约 37 秒后恢复健康，公网分域检查通过。用部署包中的查询类在只读连接下验证返回顺序、发起时间、状态及账户脱敏。283 项服务端测试通过，2 项依赖 Redis 的测试跳过。
- `/opt/junmao-production/ops-20261222-xpay-history-e5244b54` 保存备份、切换记录和回滚脚本。生产服务从此目录的 `withdrawal-display.env` 读取可选展示信息。继续保留此文件及其目录，维护时仅写入脱敏资料。若停用该配置，先将对应环境变量置空，避免服务启动时缺少环境文件。

## 2026-12-21 · 1.0.2 官方管理员认证更新

- 生产已原地更新官方管理员登录名、显示名和密码，并撤销旧会话。经公网登录、会话读取、退出及退出后访问验证，账号仍为官方 `admin`。服务未重启，接口和数据库结构不变。
- 本地源码同步了新环境的管理员初始化、命令行默认显示名和验收登录名。启动时兼容旧账号，并核对官方归属、管理员角色及启用状态。俱乐部主理人注册保留新旧两个登录名，忽略大小写。此项源码调整未单独部署。
- 本地验证覆盖首次创建、重启保留密码、旧账号不重复创建和主理人保留名校验。服务端 280 项通过，未配置测试 Redis 的 2 项跳过，另有 9 项 HTTP 验收通过。

## 2026-12-20 · 1.0.2 移除旧单未付补币对新下单的阻塞（无数据库迁移）

- 修复 `WechatVirtualPaymentGateway.prepare()`：
  - 历史订单的未支付补币单（微信查单为 `not_created`/`not_found` 或 `status=1` 未支付 `pending`）无论原订单是否取消、也不设 10 分钟等待，均不再阻塞新订单发起差额补币；
  - 同一付款单若在 iOS 中途取消支付导致微信停留在 `status=1`（`orderType >= 0`），再次点击支付时直接签发新的补币单号，避免被旧单锁死或触发 `-15002`；
  - 仅在微信已确认扣款待入账（`paid`）或同单查单处于 `DATA_GENERATING`（`orderType == -1`）时返回 `recharge_pending` 防止重复扣款。
- 验证：服务端 `WechatVirtualPaymentGatewayTest`（7/7）全部通过；Flyway 保持 **V43**，产品版本保持 **1.0.2**。
- **生产部署**：2026-12-20 12:17（上海时间）切换至 `/opt/junmao-production/20261220-1-0-2-ios-coin-9162c4f`（drop-in `zzz-junmao-20261220-1-0-2-ios-coin-9162c4f.conf`，JAR SHA-256 `cfbea9300fcb8b84a9b5fbe6571ff17c00f0657e0a70770811301aade9c0db17`，无数据库迁移），`/actuator/health` 返回 `UP`，`https://api.veteranclub.icu/api/v1/catalog/games` 返回 `200`，临时 SSH 公钥与阿里云 OAuth 配置已清理。

## 2026-12-20 · 1.0.2 平台游戏目录可配置与图标接口（V43，已部署生产）

- `GET /v1/catalog/games` 改为读取数据库 `platform_game` 表（按 `sort_order, created_at` 排序），新增 `iconUrl` 与 `sortOrder` 字段；新增公开接口 `GET /v1/catalog/games/{id}/icon` 返回重编码后的透明底 PNG 游戏图标（`Cache-Control: public, max-age=86400`）。
- 新增官方平台管理员接口（仅官方后台可调用）：`GET /v1/admin/games`（`admin`/`viewer`）、`POST /v1/admin/games`、`PATCH /v1/admin/games/{id}`、`DELETE /v1/admin/games/{id}`（均记录审计日志）。
- `GameIconImage` 校验并重编码上传的 PNG/JPG 图标为 128×128 以内的干净 PNG；删除游戏时自动保护平台至少保留 1 款游戏，且若已被商品、订单、入驻资格或申请引用则拒绝删除（返回 `409`）。
- 同步更新 `OrderService`、`CatalogService`、`HomeRankingService`、`AdminService` 均读取动态游戏目录；同步更新 `deploy/public/isolated.py` 放行小程序 `GET /api/v1/catalog/games/{id}/icon` 及后台 `/api/v1/admin/games` 128 KiB 请求体上限。
- **生产部署**：2026-12-20 08:55（上海时间）完成 RDS 手工快照 `3283381637`；09:06 切换至 `/opt/junmao-production/20261220-1-0-2-v43-86757c0`（drop-in `zz-junmao-20261220-1-0-2-v43-86757c0.conf`，JAR SHA-256 `fb6fcd49b12bb99fbea60faace78f2296a04c7d17df1d0ba887562268b4046ee`），Flyway V43 迁移成功（耗时 `0.095s`），健康检查 `UP`，公网 `GET /api/v1/catalog/games` 已返回 `platform_game` 目录（含 `sortOrder` 与 `iconUrl`），匿名访问 `/api/v1/admin/games` 返回 `401`。

## 2026-12-19 · 1.0.2 自营俱乐部管理与自动结算（V42 已部署生产）

- 内置官方俱乐部与其他已入驻俱乐部同样开放运营状态、平台分佣、收款方式和自营属性的官方管理接口。官方账号权限仍按账号所属俱乐部确定；暂停仅暂停该店经营，保留已有订单处理、官方管理和恢复能力。
- 新自营、合作订单均使用下单时锁定的约定平台分佣比例。平台收益按订单净额与该比例计算，俱乐部应收为净额扣除平台收益，俱乐部余额为应收再扣陪玩报酬。按所有者确认，官方俱乐部历史未记录比例的订单补记为 0%，新订单初始平台分佣为 0%；三方俱乐部审核入驻时填写约定比例，已经保存的比例保留，后台调整仅影响之后的新订单。
- 自营订单在确认完成、原付款已核验、成员报酬完整记账且无处理中退款时自动记为已结算。内部记账不生成对外付款流水，也不额外占用小程序渠道到账凭证；退款时按订单净额自动核算。合作订单沿原有渠道到账核验、实际人工付款登记和批量结算，成员提现仍按各自渠道资金状态独立办理。
- 普通服务端全量 278 项测试中 276 项通过，2 项可选 Redis 测试跳过；最终 V42 费率范围及 HTTP 收益汇总补测 5 项通过。
- **生产部署**：2026-12-19 21:58（上海时间）完成 RDS 迁移前手工快照 `3282793403`；21:59 切换至 `/opt/junmao-production/20261219-1-0-2-v42-ed5181c`（drop-in `zz-junmao-20261219-1-0-2-v42-ed5181c.conf`，JAR SHA-256 `8a6eafe72933efa36e9081b2cf17f88d0371a339eaadc533cacc0ec70f93d0c9`），Flyway V42 迁移成功（耗时 `0.241s`），健康检查 `UP`，公网 `ops.veteranclub.icu` / `www.veteranclub.icu` / `api.veteranclub.icu` 核验通过，匿名访问 `/api/v1/admin/clubs` 返回 `401`。

## 2026-12-19 · 1.0.2 源码发布构建

- 功能提交 `2be5f7f` 已推送主分支。GitHub 普通后端 MySQL 8.4 与验收构建、前端测试及构建工作流成功；静态演示发布成功。普通生产 JAR 使用 Java 21 构建，SHA-256 为 `69d846168798d639bb22047a5c61c3b3da0d22a960dcc7776f597763eba84606`。
- 2026-12-19 15:45（上海时间），RDS 迁移前全量快照 `3282470111` 完成。15:46 新包启动并执行 V39–V41，服务健康状态 UP。生产发布目录 `/opt/junmao-production/20261219-1-0-2-2be5f7f`，备份及部署记录 `/opt/junmao-production/ops-20261219-1-0-2-2be5f7f`。原启动参数和生产设置保留。
- 上线核验确认 H5、管理后台、小程序 API 和微信支付通知的公网来源隔离通过；未在生产创建真实交易或登记结算。
- 网关新增 `/api/v1/admin/clubs/` 子路由时，Nginx 自动将无尾斜杠列表路径重定向为 301。15:54 修复为精确 `/api/v1/admin/clubs` 代理，保留权限、WAF 和限流，`nginx -t` 及重新加载通过。匿名管理请求恢复 401，登录后的俱乐部列表与收益报表 200。新旧网关配置均备份在本次发布目录，修复后公网分域回归通过。
- 两个预留 H5 域名的服务器回环 TLS、跳转和隔离检查通过；本机 DNS 解析未能完成公网验收，沿用本次部署前的域名配置。

## 2026-12-18 · 1.0.2 合作俱乐部批量报酬结算（本地开发）

- 官方收益报表 `GET /v1/admin/clubs/reports/revenue` 可传 `clubId` 及 `cutoffDate`，按订单完成时间小于上海自然日次日零点筛选，分页及汇总用相同范围。
- `POST /v1/admin/clubs/reports/revenue/batch-settle` 接收一个俱乐部、截止日期、1 至 100 笔明确选择的订单及各单全额未结金额、唯一请求编号和可选付款流水。按订单标识顺序锁单，重新核对收款资料、订单归属、完成日期、渠道核验、售后状态及未结金额。同一事务登记批次头和各单明细。全部订单均满足条件才可登记整批人工已付款。
- 相同请求编号与相同内容（包括忽略顺序的选单列表）返回原登记结果，内容变更返回冲突。单笔和批次的非空付款流水由 V41 统一唯一约束，单笔和批量仍共用订单核销状态，保持原本两级收益结算独立。
- 全量后端测试 276 项，274 项通过，2 项依赖本地 Redis 的测试跳过。专项测试覆盖上海截止边界、跨店与重复选单拒绝、同一付款流水互斥、原子回滚、并发幂等及 V40→V41 历史记录回填。另通过实际 HTTP 批量结算及权限验证，未发起真实付款。

## 2026-12-18 · 1.0.2 俱乐部合作服务报酬与两级收益（本地开发）

- 用户在君茂统一销售模式下付款。营业中的合作俱乐部在登记有效收款资料后可使用现有 H5 微信支付与小程序金币支付。商户及渠道签名仍由原平台账号负责。新订单锁定俱乐部财务属性、约定平台抽佣及后续接单成员抽佣。既有订单快照不随配置变化。
- 官方收益管理按真实已完成订单计算平台及俱乐部应收。合作订单应收为净额扣平台抽佣，含陪玩报酬。俱乐部经营利润为应收扣成员报酬，渠道手续费使用既有平台承担口径。自营订单净额扣成员报酬归平台，无合作俱乐部外部结算。
- 合作订单实际报酬结算由官方管理员核验渠道到账、付款对象及金额，人工付款后调用 `POST /v1/admin/clubs/reports/revenue/{orderId}/settle` 记录该单全额及可选付款凭证。一单仅核销一次，重复请求按原记录核对。小程序先核验覆盖成员报酬的渠道实到账款，继续核验覆盖全额俱乐部应收的剩余额度，按各自状态推进。待售后、未完整记账及数据异常的订单暂不可核销。俱乐部报酬已实际支付或成员提现已冻结/付款的退款走人工协调处理。
- 俱乐部财务按会话俱乐部管理本店成员钱包、提现详情与确认付款。平台对俱乐部的报酬结算与俱乐部对成员的提现付款各自独立。H5 已完成并已核实付款的订单立即记入该店成员可提现余额；小程序按成员实际应得报酬核验渠道到账后解冻。俱乐部可先使用自有资金付款，平台应付报酬仍按原订单金额核销。提现 API 可传 `clubId`，旧客户端省略时沿用内置官方俱乐部；禁止跨店冻结或出款。停止运营不妨碍处理现有账务，仍有俱乐部待结报酬、成员未付余额或处理中提现时禁止清退。
- 入驻新增 `defaultCommissionBps`、银行与双收款码资料。官方管理员专用 `GET/PATCH /v1/admin/clubs/{id}/payout` 读取、修改并记录审计；敏感银行卡号与户名加密存储，列表仅返回配置状态。`GET/PATCH /v1/admin/club-default-commission` 为本店默认成员抽佣。平台抽佣、默认值及成员费率之间校验以保证合作报酬可分配。自营标记仅官方管理员可通过 `PATCH /v1/admin/clubs/{id}` 调整，俱乐部管理员直接调用也返回 403；官方权限继续按官方俱乐部身份校验。
- 双收款码的 JSON 请求上限由服务端 64 KiB 扩至指定入驻和收款资料写接口的 128 KiB。网关同一后台路由支持该请求，WAF 仅对对应的两个图片字段应用二进制校验豁免；每张图片仍独立验证并重编码。
- 本地 H2 全量后端测试 274 项，272 项通过，2 项需要本地 Redis 的测试跳过。覆盖 H5 俱乐部先付成员、平台随后结算、微信虚拟支付两阶段凭证核验与原凭证增量分配、跨店出款隔离、自营操作权限及 V39–V40 迁移。网关 12 项配置测试通过。尚未部署及实付验收。

## 2026-12-17 · 1.0.1 小程序虚拟支付自动提现（已部署并启用）

- [定时任务](../../server/src/main/java/cn/normanclub/payment/VirtualWithdrawalRunner.java)独立使用 `virtualWithdrawalScheduler`，要求生产虚拟支付、定时任务和 `WECHAT_VIRTUAL_AUTO_WITHDRAW_ENABLED=true` 均开启。新增配置默认关闭。无需新增 HTTP 权限或接口。使用原小程序 AppID、AppSecret 和现网 XPay AppKey，不读取普通微信支付商户凭证。
- 北京时间每天 08:00 按微信返回的[可提现余额](https://developers.weixin.qq.com/miniprogram/dev/server/API/VirtualPayment/api_query_biz_balance.html)全额[创建提现单](https://developers.weixin.qq.com/miniprogram/dev/server/API/VirtualPayment/api_create_withdraw_order.html)。只认 `env=0`、成功响应、币种 CNY 和精确到分的元字符串。收款去向沿用微信配置。余额为零记录空账日。查询中断、服务重启可在 08 点这一小时内补查，其他时段不补发提现。
- 同一应用、支付项目、上海自然日只预留一笔，先提交数据库再向微信发起请求。已预留的记录即使超时也只按原单号[查单](https://developers.weixin.qq.com/miniprogram/dev/server/API/VirtualPayment/api_query_withdraw_order.html)。每五分钟检查到期记录，核对单号、微信单号、金额和状态。只有微信返回状态 2 才记录成功。状态 3 记录失败。回执缺失或不匹配保留待核对状态，排查时按原单号查微信提现记录，禁止删行后重发。
- 该任务不改订单、金币、成员收益、成员提现、售后和结算解冻。普通微信支付商户的自动提现沿用原配置。暂停时将新增配置置为 false 并重启，期间也会暂停本任务查单，恢复后按原单续查。
- 北京时间 14:10 上线服务端 `20261217-xpay-eaeb5504`。发布包基于 `1d1965e` 及本次服务端工作区改动构建，SHA-256 为 `eaeb5504fa2eb5a504b0646c088b5926ad20348ec2595fdd1d053bb304fdd0a1`。新服务配置为 `99-zs-xpay-withdraw.conf`，旧包、配置和切换记录在生产机 `/opt/junmao-production/ops-20261217-xpay-eaeb5504`。本次未更换网页或小程序版本。
- 启动日志、独立调度线程、健康检查和公网配置、游戏、支付渠道均已核对。微信现网可提现余额只读查询成功，启用时未补提。首次排期为 2026-12-18 08:00，到时以 `wechat_virtual_withdrawal` 的当日记录和微信查单结果验收。上线检查未验证真实资金到账。

## 2026-12-16 · 1.0.1 完整部署与支付兼容核验

- 上海时间 19:20 上线 `a742054`，目录为 `20261216-switch-a742054`，服务配置为 `99-zr-switch.conf`。已备份旧服务包、服务配置和 Nginx 配置，保留上一版发布目录。备份与切换记录位于生产机 `/opt/junmao-production/ops-20261216-switch-a742054`。
- 后端 256 项测试通过。部署包 SHA-256 为 `8057b31dae3666d5ee3492521a7a503e3c01d50e36478643cd9c82083963a561`。支付模块与 19:02 单独上线的修复逐项一致。启动时 Flyway 执行 V33 并校验，健康检查恢复 UP，随后切换 H5 和管理后台。
- 核对小程序公网配置，iOS 下单开关为开启。游戏目录、支付渠道接口均返回 200，微信虚拟支付已启用。H5 的俱乐部配置不返回小程序开关。匿名访问官方开关管理接口返回 401。未在生产环境切换开关或发起真实扣款。

## 2026-12-16 · 1.0.1 旧充值影响新订单的修复（支付服务已部署）

- 上海时间 19:02 完成生产切换。在 `6c28927` 的 V32 代码上单独构建支付修复，包含原单差额充值和 `confirmRechargeId` 到账核验的服务端兼容。新包 SHA-256 为 `bea290454166d53b026ca948b64fe29ddbb4aeeaa837619fccd0c1db16a485a8`。比对包内容，仅 6 个支付源文件及其内部类有差异。旧包备份与校验记录保存在生产机 `/opt/junmao-production/ops-20261216-coin-checkout-6c28927/`。
- 重启期间服务短暂不可用。健康检查恢复 UP，数据库已校验 32 项迁移。小程序公网配置、游戏目录、支付渠道接口均返回 200，金币支付渠道已启用。仅做只读渠道核验，未代用户创建交易。iOS 开关、文字校验、前端及 V33 未随本次上线。

- 微信虚拟支付查单的 268490002 可表示多类参数错误。仅当充值查单同时满足该错误码、消息完整匹配「数据不存在」且无订单对象时，识别为暂未查到记录。允许附带微信的 rid 后缀。其他参数错误、单号不符、环境不符、身份或金额不匹配仍拒绝，退款和结算不放宽校验。
- 收银台拉起前，若原充值归属另一笔已取消、未付的订单，且支付尝试没有扣款疑点、充值没有收款或退款凭据，才允许跳过该缺失记录。保留旧流水供迟到通知使用。新单按当前余额重算差额，不能签发旧订单的金额或单号。
- 未查到同单充值时，只允许在目标金币数和当前差额仍一致时重用同一充值单号。确认到账、钱包查单和通知处理都会继续等待有效回执，不会对缺失记录记账或扣币。
- V32 隔离构建完整测试 254 项通过。含本地 V33 的工作树另跑 23 项专项测试通过。覆盖已取消旧单、未取消旧单、同单重试、迟到回执、误码、真单号冲突与退款隔离。不使用真实扣款验证。

## 2026-12-16 · 1.0.1 iOS 下单策略与原订单补差核验（已部署）

- 先执行 V33。`GET /v1/admin/switches` 和 `PATCH /v1/admin/switches` 限官方管理员，写入需后台会话与 CSRF。提交布尔 `miniIosOrderingEnabled`、整数 `expectedRevision`，按版本更新并记录审计，过期版本返回 409。响应包含开关值和 `revision`。小程序 `GET /v1/club` 仅额外返回开关值。
- 新建订单按小程序请求标记或 Bearer 会话，结合 `X-Mini-Platform` 和设备 User-Agent 识别 iOS。关闭时拒绝新单，已落库的幂等请求先返回原订单，继续允许已有订单支付及售后。设备信息由客户端提供，不能用于身份认证或付款授权。
- `ServiceText` 在商品标题与说明、入驻昵称、俱乐部名、资料更新、旧下单备注及任务文本等处检查代练、代打与易误解的称呼。忽略部分分隔符并允许明确的禁令。目录过滤不合规商品，创建订单再次检查。保留历史数据。该检查覆盖文字，未审核语音、图片及实际履约行为。
- 小程序首次支付仍调用 `POST /v1/orders/{id}/payment-attempts`，按服务端差额签发金币充值。历史充值仅在渠道确认未创建、身份相同、同单且差额一致时复用。新差额保留独立流水。旧单结果未确定时不签发另一笔。
- 微信返回后仍调用该接口，传 `channel=wechat_virtual`、新登录 `code` 和 `confirmRechargeId`。仅允许本人原有支付尝试，校验付款单、充值单、目标金币数和微信身份。只核对原充值的渠道状态与余额，不签发新充值。未到账返回 `recharge_pending`。渠道确认且足额返回 `debit`，客户端用原支付单号和新登录凭据发起扣币，最终以服务端订单结果为准。首次签发保留 65 秒余量，补差回查和扣币保留 30 秒余量。
- 已通过本地 H2 与 Redis 自动化测试，覆盖官方权限、CSRF、版本冲突、iOS 拦截及幂等、商品内容、充值归属、旧差额、到账与退款状态。接口见 [OpenAPI](../../server/openapi.json)。未进行真实渠道交易。

## 2026-12-16 · 1.0.1 多俱乐部服务部署

- 生产目录为 `20261216-clubs-6c28927`，使用 Java 21 常规服务包和 `99-zq-clubs.conf`，沿用原启动参数。先执行并校验 V30 至 V32，再启动服务并加载新网关。Nginx 新增后台访客入驻申请、进度查询和官方后台页面路由。
- GitHub Actions 的 MySQL 8.4 集成测试和前端构建通过。生产健康检查为 UP，公网和源站的分域、HTTPS 和缓存检查通过。未登录的俱乐部、订单报表与收益查询均返回 401。
- 第三方收款仍未开通。报表展示不触发真实分账。新域名的独立站代码已随包部署，网关仍保留过渡模式。

## 2026-12-15 · 1.0.1 独立用户站和 ESA 验证

12 月 15 日核对时，独立站代码尚未部署。Nginx 的 `site` 模式保留同源 API，后端只在固定主机名、精确来源和该站备案号配置完成后启用。通过网关转发的 Host 选站，忽略客户端转发头。新域名的 `/v1/club`、本机号方案和微信授权回跳按站点选择。短信和密码沿用原业务。网页授权状态与该站绑定。新站 JSAPI 和 Native 需要分别开启，签发支付和渠道查询共用同一规则。外部浏览器专用 H5 支付仅原站提供。支付通知保持独立。配置项见[独立站部署](../SERVER.md)。

ESA 免费版已开通并用临时主机验证双向 TLS。已删除临时主机、证书与规则，原站、运营后台、小程序和通知均继续直连。未启用付费 IP 白名单。回源认证的启用条件见[安全维护说明](../SECURITY.md)。

## 2026-12-15 · 1.0.1 服务器 SSH 免密运维

生产主机关闭 SSH 密码登录与键盘交互认证，保留公钥和云助手。已核对 IPv4、IPv6 下管理员及受限运维账号的生效配置。平滑重载后原连接可用，独立 Workbench 客户端新建 SSH 会话成功，日志确认公钥认证，云助手复核通过。用户、员工和数据库的认证逻辑均未修改。配置及维护步骤见[安全维护说明](../SECURITY.md)。

## 2026-12-15 · 1.0.1 源站防护与传输校验

生产 Nginx 已启用 ModSecurity 3.0.18、连接模块 1.0.5 及 OWASP CRS 4.25.2 的入站规则。用户、后台和小程序业务接口执行请求检查。两个精确匹配的微信通知路径单独限流，继续由服务端验签解密。小程序更新个人资料时只对约定的 POST 请求放行 PATCH 兼容头，保留 JSON 检查和原有身份校验。

公网接口拒绝 HTTP，HTTPS 使用 TLS 1.2 或 1.3，API 响应一律禁止缓存。增加跨入口写请求限速、并发连接上限和 SSH 新连接限速。生产 Java 仅监听回环地址。RDS 仅有私网连接，生产 JDBC 校验证书及主机名。新增 MyBatis 映射回归测试，覆盖预编译、参数绑定和搜索通配符转义。未改 Java 业务包、数据库或支付配置。

本地后端测试 233 项通过，2 项外部 Redis 测试跳过。网关单元测试 13 项通过。隔离实例验证了 WAF、429、模拟回源身份和合法业务请求。生产验证了公网四入口及新增域名的回环访问。云 CDN 未启用，回源 IP 限制仅在隔离测试中生效。详见[安全维护说明](../SECURITY.md)。

## 2026-12-15 · 1.0.1 新增 H5 入口和证书续期

两个新域名解析均已暂停。生产机已部署 `entry`，仅对首页 GET、HEAD 返回指向原站的固定临时跳转，管理和业务接口保持关闭。证书切换任务逐个等待 DNS 及 HTTP 验证，当前未签发新证书。没有扩大服务端来源白名单，没有修改 Java、数据库、微信支付与通知配置。10 项部署测试、两域名服务器回环检查及原有四入口公网检查通过。后续更新网站目录时保留两个 `entry` 参数，详见[部署说明](../SERVER.md#2026-12-15-两个新增-h5-域名的访问与续期)。

## 2026-12-14 · 1.0.1 新增 H5 域名验证

`www.junmaoclub.com` 和 `www.junmaoclub.cn` 已通过域名实名，当日已启用 DNS。已签发独立证书并把生产 Nginx 从 `pending` 切到 `verify`。当时公网提示 ICP 备案限制。生产机回环验证两组证书及业务路径关闭状态，四项配置测试和原站公网隔离回归均通过。未更改 Java 服务、域名信任列表、数据库或微信配置。

## 2026-12-14 · 1.0.1 公网入口与支付通知隔离

- 生产入口按域名和路径分流。用户站点和小程序接口拒绝员工身份及员工接口。后台只开放员工登录、管理接口和管理页面依赖的共享接口，原权限和 CSRF 校验继续生效。小程序 `api` 入口仅使用用户凭证，不转发 Cookie。浏览器不能跨站调用这几组接口。
- 新增可选 `CLUB_WECHAT_NOTIFY_ORIGIN`。为空时沿用 `CLUB_WECHAT_ORIGIN`，显式配置须为完整 HTTPS 域名，无端口、路径、用户信息、查询或片段。生产值为 `https://notify.veteranclub.icu`。新微信支付预下单的 `notify_url` 使用该来源加 `/api/v1/payments/notify/wechat`。OAuth、浏览器返回地址和运营商认证仍使用 `www`。原退款查询机制未变。
- 微信小程序安全模式推送地址已改为 `https://notify.veteranclub.icu/api/v1/payments/wechat-virtual/push`，保持原有验签、解密和幂等处理。独立入口只接收上述两条路径，原用户域名保留精确回调路径兼容在途通知。旧版小程序需要的用户接口继续提供。无需迁移数据库。
- 验证包括 234 项服务端测试、临时回环服务检查、生产健康检查及 [公网隔离回归](../../deploy/public/check_origins.py)。微信消息推送 URL 验证返回 200，未执行真实付款和退款。各入口仍共用主域、主机、Java 服务及数据库。部署与恢复见[服务端手册](../SERVER.md#公网分域部署)。

## 2026-12-04 备案后移除 VPN 与 Redis+Nginx+RDS 生产架构准备（1.0.1，未正式发布）

- 首次公网部署移除了仓库中的 `deploy/vpn/` WireGuard 网关脚本及 [deploy/nginx.conf](../../deploy/nginx.conf) 中的后台/员工会话 404 拦截规则。当时的管理入口为同源 HTTPS 路径 `/admin/home`，员工密码、会话闲置超时、CSRF、登录限流与 IP 封禁由后端执行。
- 架构升级：
  - **Redis**：除共享公共接单候选索引（`RedisPublicOrderIndex`）外，新增 [RedisRateLimiter.java](../../server/src/main/java/cn/normanclub/security/RedisRateLimiter.java)，在启用 `CLUB_REDIS_ENABLED=true` 时由 Redis Lua 原子固定窗口处理全站 API 与登录限流（键只保存 HMAC 摘要），分担 RDS 高频限流写事务；Redis 不可达时自动熔断 5 秒并降级回 MySQL `security_bucket`。
  - **Nginx**：补齐上游 `keepalive` 与 `HTTP/1.1`，为 `/api/v1/players/events` SSE 单独配置关闭缓冲与 75 秒读取超时，启用 `gzip` 与静态资源缓存策略，并提供宿主机公网生产部署脚本 [setup-public.py](../../deploy/public/setup-public.py)（含服务器旧 VPN 服务与防火墙清理）。
  - **RDS**：`application.yml` 默认 Hikari 连接池上限调整为 `DB_POOL_MAX=16`、Tomcat 线程上限 `TOMCAT_MAX_THREADS=80`；[deploy/compose.yml](../../deploy/compose.yml) 改为直连阿里云 RDS（`sslMode=VERIFY_IDENTITY`）与阿里云 Redis。
- 接口与契约对齐：`GET /v1/products` 加入匿名可读白名单以支持公网首页免登录浏览官方商品；`GET /v1/club` 在配置 `CLUB_ICP_BEIAN` 时返回 `icpBeian` 备案号；[openapi.json](../../server/openapi.json) 移除已废弃的 `/v1/auth/staff/verify`，补充 `/v1/players/events` SSE 定义与公共只读接口匿名声明。

## 2026-11-03 后台内网隔离（历史记录，已于 2026-12-04 下线）

新增`deploy/vpn/admin_vpn.py`：在已核对的现有Ubuntu服务器安装独立WireGuard与后台HTTPS网关，按设备公钥分配唯一`/32`地址，支持立即撤销和状态检查。客户端只路由后台VPN地址；服务端只接受VPN接口到本机9443的流量并丢弃VPN转发，不授权SSH、RDS或其他内网资源。不修改业务API、数据库及既有账号角色。

公网模板拒绝后台静态资源、管理API、员工登录及携带staff会话头的请求，包含重复头合并情形。云端切换脚本在已授权设备真实握手后才允许关闭旧入口，校验Nginx和用户端健康，失败恢复原入口；原SSH转发的用户端不受影响。独立后台网关使用可信HTTPS、精确Host/Origin、Secure Cookie、去除查询参数的日志，并保留原后端会话/CSRF/角色验证。当前仍是验收后端，生产迁移另需正式配置，不把VPN实现当作真实支付或正式发布。

验证：10项隔离测试通过，含实际Nginx的编码路径/重复头拒绝、TLS和来源校验、Cookie及代理链验证、逐设备生命周期、网关证书复核、重载生效等待和失败回退；隔离测试未连接业务库。所有者授权后，云端已安装WireGuard、开放唯一UDP51820握手入口并登记当前Mac设备公钥；后台域名仅解析至VPN私网IP。独立HTTPS网关证书有效至2027-02-01，需人工DNS续签。所有者本人连接后已核对实际握手、Mac可信HTTPS及浏览器登录页，并完成cutover。旧8080/8088/preview:8443后台404，旧员工登录、管理API和staff会话请求404；VPN后台200、匿名管理API401，用户端云端页面/用户API200，公网TCP9443不可达。首次切换发现Nginx异步重载导致旧页面200误报，脚本已自动恢复旧入口；修复为最多10秒检查窗口后重新通过切换，未降低404/用户端健康要求。Windows尚待具体设备登记。原员工VPN手册已随 2026-12-04 公网备案上线移除。产品保持1.0.1未正式发布，数据库仍V9。

## 2026-11-02 钱包与微信收款技术准备（已同步云端内部验收，未开通真实渠道）

产品仍为 **1.0.1，未正式发布**。采用俱乐部统一销售、商户收款、向成员支付报酬的模型；不实现用户充值、钱包消费、用户互转、自动分账或自动转账。默认20%抽佣，按每位成员订单锁定比例计算，支付手续费暂由平台承担，不额外扣成员钱包。财税处理及支付机构对实际业务的准入尚需经营方完成。

### 余额和状态

确认完成的订单在同一事务生成旧income_entry及新wallet_income；仅**本次新生成的收入**进入新钱包，禁止历史回填。只有微信渠道的已确认收款标记real，其余（含验收模拟）为simulation。旧`GET /v1/player/wallet`保留订单/收入列表兼容，available返回0，真实余额改读新接口；后台pendingPayout只聚合新钱包real尚未付款金额，避免把模拟收益当实际应付款。

`total = pending + available + frozen + settled`（仅real，退款冲减后口径）；simulation另列。V51 起，真实收入按订单确认时本店的冻结期解冻，满足渠道和售后条件后可在开放日申请提现。待审核/退款处理中blocked，退款驳回解冻，实际退款成功按原成员抽佣快照重算并写冲账流水；已冻结提现/已付款收入不能直接发起自动退款，须先人工核对。全额退款收入归零。旧订单无新钱包记录不能绕过原结算后退款限制。

提现pending→approved→processing→paid；pending可撤销，pending/approved可拒绝；processing银行结果不明时必须保留冻结，人工确认银行未付款且显式confirm才可failed解冻。paid要求独立银行流水号、显式到账确认、重新验证密码；相同申请和相同流水重试幂等，流水全局唯一。付款只是平台核对登记，**接口本身不向银行转账**。后台拒绝/解冻不代表撤销已发生的银行付款。

资金事务显式READ_COMMITTED（包括订单售后、渠道退款入账及注销检查），避免MySQL默认REPEATABLE_READ在等待行锁后仍读旧快照；收入分配再作当前读加锁。所有资金写入先锁成员档案，多人订单按成员ID排序锁；提现按FIFO分配到收入，金额/冻结/已付款满足数据库CHECK，避免并发超提；提现请求号按用户唯一。收款账户快照和收入分配不随后续银行卡修改。银行卡AES-GCM加密，列表脱敏；全卡查看仅管理员/财务重新验证密码且已审核后允许，留审计。密码验证10次/5分钟，提现20次/天，沿用会话/CSRF/Origin/no-store。注销有真实欠款或处理中提现时拒绝，注销清除保存卡及微信身份/OAuth状态，交易凭据保留；模拟欠款不阻止注销。

### 新接口

金额整数分、时间Unix毫秒。用户接口仅本人，后台仅admin/finance，所有写请求沿用认证和CSRF规则。

| 接口 | 作用 / 关键输入 |
|---|---|
| GET /v1/wallet | 本人真实余额、各店提现规则和今日开放状态、模拟收入、脱敏银行卡、最近200笔提现及100条收支 |
| POST /v1/wallet/bank | holder、bankName、bankNumber、password、consent；需已有身份登记，无处理中提现 |
| POST /v1/wallet/withdrawals | amount 整数 100～5000000、password、可选 clubId 和 channel，Idempotency-Key 8～80 字符必填，开放日锁定所选店的已解冻余额 |
| POST /v1/wallet/withdrawals/{id}/cancel | 仅本人待审核申请，原子解冻 |
| GET /v1/admin/withdrawals | 最近200笔，前端搜索/筛选；不返回完整银行卡 |
| POST /v1/admin/withdrawals/{id}/bank | password；仅approved/processing，临时返回完整付款账户并审计 |
| POST /v1/admin/withdrawals/{id}/{action} | approve/reject/start/paid/not-paid；password、note必填；paid另需reference、confirm；not-paid需confirm |
| GET /v1/orders/{id}/payment-attempts | 仅下单本人恢复已有支付尝试，防止刷新后重复创建 |
| POST /v1/payments/wechat/authorize | 已登录网页用户传入 orderId。返回已授权状态，或返回微信授权地址并设置 5 分钟专用浏览器 Cookie |
| GET /v1/payments/wechat/oauth/callback | 微信顶层导航回跳。用专用 Cookie 和一次性 state 校验原会话与订单，服务端换取 OpenID，303 返回固定站内支付页 |

### 微信支付适配

官方Java SDK 0.2.17；公众号JSAPI预下单、支付通知验签解密、主动查单、关单及退款查询/申请已编码。32位支付尝试号作为out_trade_no；原支付金额/商户/app/币种/交易号全部服务端核验，客户端无权传金额或openid。回调仅验签成功后处理，校验时间戳±300秒及事件类型；去重、迟到付款、重复付款进入现有补偿任务，绝不凭前端结果把订单标记已付款。退款使用稳定out_refund_no，结果不明保持处理中。渠道正常返回PROCESSING时每分钟轮询、不消耗网络异常重试次数；连续8次异常后任务failed等待人工核对和恢复，钱包仍冻结，不自行认定失败或退款成功。渠道CLOSED/ABNORMAL也进入异常核对，禁止自动解冻。

`CLUB_WECHAT_ENABLED` 默认关闭，服务端通过 `application.yml` 将 `CLUB_WECHAT_*` 映射为 `club.wechat.*`。外置 Spring 配置仍可直接设置这些属性。启用时需要非开发环境、安全 Cookie、在允许来源列表中的正式 HTTPS 域名、已关联的认证服务号 AppID、商户号与证书序列，以及受保护的私钥、微信支付公钥与 ID、APIv3 密钥和服务号 AppSecret 文件。配置不完整时拒绝启动。主机配置参考 [server/.env.example](../../server/.env.example) 和 [钱包上线说明](../WALLET-PAYMENTS.md)。

支付 OAuth 的一次性 state 与 `norman-wechat-pay-browser` 专用 Cookie 共同生成数据库摘要，记录绑定至用户、原会话和订单。该 Cookie 使用 `Secure`、`HttpOnly`、`SameSite=Lax`，限定在回调路径，5 分钟失效。微信跨站顶层返回时即使请求未带普通 `SameSite=Strict` 登录 Cookie，也必须凭专用 Cookie 匹配 state，并核验原数据库会话仍有效。持久化加密 OpenID 前再次核对账号及会话。处理后的 303 回跳会清除专用 Cookie。

网页登录后从微信内置浏览器调起 `WeixinJSBridge` 的 `getBrandWCPayRequest`，客户端反馈用于刷新支付状态，正式收款由服务端查单与验签通知确认。经营方反馈个体工商户商户号已开立。经营类目、JSAPI 权限、认证服务号 AppID 及绑定仍待核验，支付凭证和正式 HTTPS 尚未就绪。验收部署保留模拟渠道，真实启用走普通生产构建。[JSAPI 开发准备](https://pay.wechatpay.cn/doc/v3/merchant/4015423216) · [JSAPI 开发指引](https://pay.wechatpay.cn/doc/v3/merchant/4012791870)


## 版本与文档维护约定

正式发布前所有修改继续记在 **1.1.18**，不能因提交代码、修改接口、增加迁移或部署验收而升版本。每次修改更新对应章节，并追加文末开发记录。项目所有者明确正式发布后，冻结三份手册到 `docs/releases/1.1.18/`，记录发布提交、日期、构建模式、迁移版本和未接入能力；下一产品版本由所有者指定。完整规则见[前端手册](FRONTEND.md#阅读与版本维护规则)。

当前 Maven 构建坐标仍为 `norman-server:1.0.0`，它是工程产物号；不代表已经正式发布，也不替代这里的 1.1.18 功能基线。本次文档整理不调整 JAR 名称或部署脚本。

## 2026-10-31 身份与用户账号接口

| 接口 | 作用 / 关键约束 |
|---|---|
| `GET /v1/account/identity` | 本人 `userId`、脱敏身份填报状态、`adult/onboarded/canOrder` 和当前处理说明版本；`verification=not_verified` |
| `POST /v1/account/identity` | 姓名、18位证件、同意及说明版本；可带 `expectedUserId` 核对登录账号；10次/用户/日；格式/校验码/严格日期检查；<14岁不保存；每个账号提交一次，修改需联系客服 |
| `POST /v1/auth/sms/send` | `purpose=login/register/reset/close`，默认login；验证码Hash绑定用途，沿用手机号/IP/全局限流；旧版未消耗验证码需重新发送 |
| `GET /v1/auth/phone/channels` | 匿名 | 查询手机号登录渠道开关 |
| `POST /v1/auth/phone/wechat-mini` | 小程序；`code` | 微信服务端取号并校验 AppID；返回小程序会话 |
| `POST /v1/auth/phone/h5/token` | 用户 H5；可信来源 | 获取阿里云 H5 SDK 短时授权凭证 |
| `POST /v1/auth/phone/h5/login` | 用户 H5；`spToken` | 阿里云服务端单次取号；设置 H5 会话 Cookie |
| `POST /v1/auth/phone/sms` | 用户 H5 / 小程序；`phone,code` | 消耗登录用途短信验证码并登录；首次验证自动建号 |
| `POST /v1/auth/sms/login` | 仅登录已注册号码；不自动注册 |
| `POST /v1/auth/sms/register` | 短信验证后创建新用户和未入驻档案，须设密码；已有号码409、无重复用户 |
| `POST /v1/auth/password/login` | 手机号+密码，失败统一401；账号10次/5分钟、IP20次/分钟；Bcrypt12；用户会话与员工隔离 |
| `POST /v1/auth/password/reset` | reset用途短信验证码+新密码；重置后撤销所有用户会话、清用户Cookie；旧用户可通过此接口设置密码 |
| `POST /v1/auth/account/close` | 已登录本人+close用途验证码+确认，禁止有未完成交易/售后/待确认或异常支付/未结清收益的账号注销 |

密码至少8位并含字母与数字，UTF-8最多72字节，使用现有Bcrypt12编码器。旧用户密码为NULL，不设置共享初始密码。身份密文和历史证件摘要均保留在数据库内部。

创建招募和发起新付款要求当前账号已经登记身份信息，且按中国时区计算身份证年龄已满 18 周岁。入驻资格不再豁免此要求。缺资料或未满 18 周岁返回 403。浏览、查看旧订单、接单、已发起支付的结果处理和退款仍按各自规则处理。

证件规范化为大写 `X` 后，与真实姓名分别用 AES-GCM 加密存入 `club_user`。同一身份证可以由不同注册账号独立填报。账号行锁和按用户主键、未提交状态执行的条件更新保证每个账号只成功提交一次。服务端按当前会话读取和写入本人数据，请求中的可选 `expectedUserId` 仅用于检测填写期间的登录切换。登录账号和预期账号不符时返回 409。新提交使用 2026-12-05 版处理说明。已提交账号保留原同意记录。

注销将旧用户标记disabled及closed_at，撤销会话，解除登录身份，清本账号密码/身份密文/历史证件摘要/同意记录，停用档案、商品及资格，结束待审申请；保留旧用户ID、历史订单/资金/审计关联。同证的其他账号及其注册手机号独立保留。已释放手机号可以注册新账号。后台不能重新启用已注销账号。

## 2026-10-30 私下 HTTPS 预览入口

新增仅监听服务器 `127.0.0.1:8443` 的 Nginx TLS 网关，映射原本机 `8088` 网站；`preview.veteranclub.icu` 解析为各访问设备的 `127.0.0.1`，必须使用各自已授权 SSH 通道。精确校验 Host/Origin 后，只将该私下域名来源翻译到原本机来源，后端认证、CSRF 和授权规则不变；新入口 Cookie 追加 Secure。已有预览公钥仅增加本机 8443 转发，仍无命令、sudo、SFTP、数据库及公网 Web 权限。没有修改业务 API、应用发布包、短信/支付状态或数据库结构，版本仍1.0.1未正式发布。电脑实际访问、证书校验、错误来源/Host 拒绝与旧入口健康检查通过；2026-10-30所有者确认安卓按本地8443转发配置并重连后成功打开用户端。证书手动续签与回退步骤见[验收说明](../ACCEPTANCE.md#私下域名-https-预览2026-10-30)。

## 实现、运行环境与能力边界

服务端位于 `server/`：Java 21、Spring Boot 4.1.2、Spring Security、MyBatis 4.1.0、MySQL 8.4、Flyway。一个应用同时服务用户和员工，两套会话分离。

```mermaid
flowchart LR
  U[用户 H5 / 小程序] --> N[Nginx /api 代理]
  A[PC 管理后台] --> N
  N --> S[Spring Boot 单应用]
  S --> AUTH[认证 / 权限 / 限流]
  S --> B[商品 / 入驻 / 订单 / 售后]
  B --> D[(独立 RDS MySQL)]
  AUTH --> D
  S --> T[持久化任务执行器]
  T --> D
  B --> C[进程内公共单缓存]
  B --> E[SSE 状态失效通知]
  T --> P[支付 / 退款 / 转账适配边界]
```

| 事项 | 当前状态 |
|---|---|
| 部署 | 阿里云轻量服务器 2 核 4GB，Nginx 公网 HTTPS，Java API 仅监听本机 8092 |
| 数据库 | 独立 RDS `norman_acceptance`；应用使用普通账号 `norman_service`，TLS 校验证书与主机名 |
| 数据库管理 | DMS 是查表和执行 SQL 的管理工具；RDS 才是数据库服务。旧同机 MySQL、Adminer 已移除 |
| Redis / 消息队列 | Redis 支持共享候选索引和限流；本次云端未配置 Redis，使用进程缓存和 MySQL 限流。主服务运行任务执行器，SSE 在进程内发送 |
| 用户登录 | 公网支持游客浏览和密码登录。PNVS 短信及 H5 本机号认证通道已启用，短信送达与真机取号待验。服务号 H5 的微信授权已启用，项目所有者已通过真机登录和绑定自测。小程序微信登录关闭 |
| 管理登录 | 真实账号密码，官方管理员「君茂超管」使用 `junmao_sm`；不需要验证器；旧三个员工演示账号已清理且不会自动重建 |
| 收款、退款 | 公网已启用服务号 JSAPI 和微信 Native。微信外直连 H5、小程序虚拟支付及支付宝未启用。官方零资金回调验签解密已通过，真实收款、入账及退款待验 |
| 自动结算 | 订单确认后自动记账、生成转账待办；尚未完成真实向成员打款 |
| 正式发布 | 尚无冻结的正式发布快照，当前公网部署版本为 1.0.2 |

2026-12-05 在公网完成微信支付官方零资金回显，服务器验证了同步应答签名、异步通知签名、轮换后的 APIv3 密钥解密和随机回显值。移除临时回显地址后，开启主服务的 Native 渠道和单一任务执行器，公网渠道接口仅 `wechat_native` 返回可用。切换前后没有待处理支付或退款。真实订单及退款仍待验收。[账号与微信收银台](../ACCOUNT-CHECKOUT.md)

公网 API 由 Nginx 将 `/api/` 转发至本机 8092。旧验收服务使用 8091，已停用。普通本地开发默认 API 8080。环境部署细节见 [SERVER.md](../SERVER.md)、[RDS.md](../RDS.md)、[ACCEPTANCE.md](../ACCEPTANCE.md)。本文不保存密码、哈希、私钥、验证码或数据库连接凭据。

## 协议与权限基础

### 地址、响应与请求头

下面接口以 Java 路由 `/v1/...` 记载。通过网站访问通常加 `/api`，例如 `http://127.0.0.1:4190/api/v1/orders`；Nginx 转发后移除 `/api`。

一般接口返回：

```json
{"code":0,"message":"ok","data":{},"requestId":"请求追踪标识"}
```

异常使用相应 HTTP 状态和 `code`：400 参数错误，401 未登录/会话失效，403 越权，404 不存在，409 状态或唯一性冲突，413 请求过大，415 媒体类型错误，429 频率限制，503 渠道未接入/暂不可用。SSE、Actuator 健康和支付回调成功响应不使用上述通用包装。

| 项目 | 约定 |
|---|---|
| 金额 | 整数分；不要把前端显示的元直接写进金额字段 |
| 时间 | Unix 毫秒；报表按 Asia/Shanghai 日历日；Flyway `installed_on` 例外是 SQL TIMESTAMP |
| 请求体 | JSON；未知字段拒绝；普通请求体最大 64 KiB，更新本人资料最大 768 KiB |
| 用户/员工区分 | `X-Session-Audience: user / staff`，省略按 user |
| H5 | `credentials: include`，用户/员工各自的 HttpOnly Cookie；修改请求带 `X-CSRF-Token` |
| 小程序用户 | `X-Client-Type: mini-program`，短信、密码和小程序微信登录签发 Bearer；员工使用独立 Cookie 会话 |
| Origin | 必须在明确白名单内；配置的受信代理才可提供 `X-Real-IP` |
| 幂等 | 创建订单、创建支付使用 `Idempotency-Key`，8～80 位字母、数字、下划线或连字符 |
| PATCH 兼容 | `account/profile`、`admin/players/{id}` 允许 POST 加 `X-HTTP-Method-Override: PATCH`，仍检查会话和原权限 |

### 身份与数据可见性

| 身份 | 范围 |
|---|---|
| 匿名 | 游戏、俱乐部规则、支付渠道、健康检查，以及登录/短信发送；支付通知走独立验签 |
| 普通用户 `user` | 购买、查看本人下单/参与/指定给本人待接的订单，提交入驻和售后 |
| 已入驻用户 | 仍是 `user`；额外按“游戏×组队/护航”授权发布、接单、协作，不是仅靠一个 player 角色 |
| 管理员 `admin` | 运营查询、审核、派单、退款、员工、封禁、安全与任务查询 |
| 客服 `customer_service` | 运营查询、派单/改派、取消未支付单、代客提交售后；不能审核入驻或批准退款 |
| 财务 `finance` | 运营查询、退款审核、记账查询；不能派单或审核入驻 |

后两种员工角色的后端能力仍保留，但当前没有演示账号或切换入口。`scope=all` 不是用户越权读全库的开关，最终仍按登录身份限制数据归属。

## 接口目录：登录与公共信息

| 方法与路径 | 身份 / 参数 | 作用与主要返回 |
|---|---|---|
| `POST /v1/auth/sms/send` | 匿名；`phone` | 发送六位短信验证码；返回 `expiresIn/retryAfter/delivery`；材料未配置不假装发送成功 |
| `POST /v1/auth/sms/login` | 匿名；`phone,code` | 只登录已注册手机号；新建用户请使用sms/register |
| `POST /v1/auth/staff/login` | 匿名，`username,password,workspace?` | 官方入口指定 `official`，校验官方权限后签发 staff Cookie。俱乐部入口使用 `club`。待审主理人密码正确时提示审核中，凭据错误统一返回 401 |
| `GET /v1/auth/staff/wechat/status` | 管理站，匿名或 staff | 返回是否启用扫码及当前绑定状态 |
| `POST /v1/auth/staff/wechat/start` | 匿名，`workspace` | 创建官方或俱乐部登录请求，二维码有效 120 秒 |
| `POST /v1/auth/staff/wechat/bind`、`/unbind` | staff，管理密码，绑定另传 `workspace` | 发起绑定、换绑或直接解绑 |
| `POST /v1/auth/staff/wechat/poll`、`/cancel`、`/pair` | 原电脑，`workspace,ticket`，配对另传 `pairingCode` | 轮询并领取确认后的登录会话、取消或完成绑定 |
| `POST /v1/auth/wechat/h5/staff/authorize`、`/identify`、`/decision` | 微信内同源 H5 | 依次提交票据、授权返回值、确认凭据与本人选择。已有用户会话按原规则校验 CSRF |
| `POST /v1/auth/staff/club-applications` | 后台未登录，`name,ownerName,username,password,merchantId?` | 申请俱乐部，返回 pending 及随机回执。每 IP 每 10 分钟限 5 次 |
| `POST /v1/auth/staff/club-applications/status` | 后台未登录，`receipt` | 只返回该申请状态。每 IP 每分钟限 30 次 |
| `GET /v1/auth/session` | 已登录 | 恢复当前身份、名称、角色、服务档案 ID。官方入口带 `workspace=official`，验证并返回 `officialAdmin` |
| `GET /v1/auth/contact` | 普通用户本人 | 按短信身份返回本人注册手机号；无短信身份则为空，供招募表单默认填写；不支持跨用户查询 |
| `POST /v1/auth/logout` | 已登录 | 撤销当前会话，清空对应 Cookie |
| `GET /v1/club` | 匿名可读 | 名称、默认服务费 `commissionBps=2000`、待支付超时 10 分钟、公告；无设置写接口 |
| `GET /v1/catalog/games` | 匿名可读 | 游戏、短标识、色值、介绍和区服；目录来自代码常量，不在独立游戏表 |
| `GET /actuator/health` | 匿名可读 | 服务/数据库健康；通过网站访问 `/api/actuator/health`，不公开敏感详情 |

用户会话 7 天；员工最长 8 小时，连续 30 分钟无活动失效。数据库只保存 token/CSRF 的哈希。账号停用和退出后不能继续使用旧会话。员工密码恢复仍使用服务器本机维护命令；用户密码可通过reset用途短信验证码在公开找回接口重置，成功撤销所有用户会话。

## 接口目录：成员、商品、入驻

| 方法与路径 | 身份 / 参数 | 用途及关联数据 |
|---|---|---|
| `GET /v1/players` | 已登录；可选 `gameId` | 员工看档案列表；用户看已认证成员和本人；返回 `qualificationGames`、`available`、从占单计算的 `busy` 等 |
| `GET /v1/players/events` | 仅用户；SSE | 推送 `presence`/`heartbeat` 失效通知，让前端重读成员状态；不是聊天、订单完整推送或在线心跳系统 |
| `GET /v1/admin/home-ranking/{kind}` | 仅官方管理员 | 返回列表修订号和五个位置。列表可选 `products,clubs,members`，空位返回 null，已失效条目标为不可用 |
| `GET /v1/admin/home-ranking/{kind}/options` | 仅官方管理员，可选 `query` | 查询各营业中俱乐部的可展示候选，按名称或编号搜索，最多返回 80 项 |
| `PATCH /v1/admin/home-ranking/{kind}` | 仅官方管理员，后台会话和 CSRF | 仅 `members` 可手工更新，商品卡、俱乐部返回 409。提交 `expectedRevision` 及长度为 5 的 `slots` 数组，每项为内部 ID 或 null。拒绝重复、跨类型和失效目标，版本冲突返回 409 |
| `GET /v1/catalog/clubs` | 匿名可读 | 营业中俱乐部的内部 ID、六位编号、名称、收藏人数 `favoriteCount`、去重成员人数 `memberCount` 和按游戏、服务类型分组的 `offers`。先应用俱乐部广告位，空位按官方优先和名称补齐。入驻申请选项仍为原有三个字段 |
| `GET /v1/account/club-follows` | 用户本人 | 返回会话用户 ID 和当前收藏的营业中俱乐部 ID 列表 |
| `POST /v1/account/club-follows` | 用户本人，`expectedUserId,clubId,following` | 按指定布尔状态收藏或取消，返回更新后列表。同一设置可重试，账号变化或收藏未营业俱乐部返回 409 |
| `GET /v1/catalog/products` | 可选 `gameId,serviceType,playCategory,sort,query,clubId,following,cursor` | 每页最多 10 件。先取俱乐部与收藏范围的交集，再搜索和排序。默认混排两类服务，`following=true` 仅用户本人可读 |
| `GET /v1/catalog/products/{id}/cover` | 匿名可读，必填 `v` | 营业中俱乐部在售商品的当前封面，返回 JPEG |
| `GET /v1/admin/products/{id}/cover` | 本店管理员或只读人员，必填 `v` | 预览本店商品当前封面，含下架商品，返回 JPEG 数据 URL |
| `GET /v1/catalog/clubs/{club}/banners` | 匿名可读 | 按位置列出有效活动和成员广告。公开图片用 `/{id}/cover` 或 `/{id}/activity` 读取，旧版本和无效目标返回 404 |
| `GET、POST /v1/admin/club-banners` | 当前俱乐部管理员 | 查询配置及可选成员，或用位置 1 至 6 保存一条广告。编辑须带 expectedId，删除用 `DELETE /v1/admin/club-banners/{id}`。官方后台管理自营俱乐部 |
| `GET、POST /v1/account/social` | 用户本人 | 查询关注数、粉丝数、收藏数，或用 expectedUserId、profileId 和 following 设置关注状态。目标须为公开达人或自己的粉丝。不能关注自己 |
| `GET /v1/account/social/{kind}` | 用户本人，kind 取 following 或 fans | 用户卡仅含公开档案 ID、昵称、用户头像、是否可查看达人详情及本人是否已关注。每页 12 人，下页传 cursor |
| `GET /v1/catalog/escorts` | 可选 `gameId,serviceType,query,clubId,following,gender` | 在同一条考核资格内匹配筛选条件，再取至多 200 名成员，仅读取本批成员在该范围内的公开资格。浏览单一俱乐部达人列表时包含本人，按服务类型选人时排除本人 |
| `GET /v1/products` | 匿名可读，`scope` 仅支持 `public`，可省略 | 兼容原数组返回值。确认招募可传 `productId` 精确读取一件在售商品 |
| `GET /v1/applications` | 已登录 | 用户看本人的各店申请、员工仅看本店申请；返回审核进度和反馈 |
| `GET /v1/account/enrollment` | 用户本人 | 返回 `clubs,userId,memberNickname,memberPhone,qrConfigured`，clubs 仅列出营业中的俱乐部，不返回收款图片 |
| `POST /v1/account/enrollment/qr` | 已通过考核并有接单资格的本人，`expectedUserId,qrCode` | 上传或替换微信收款码，传空串移除 |
| `POST /v1/applications` | 用户，`clubId,clubName,serviceType,gameIds,expectedUserId` | 必选一家俱乐部，编号为六位字符串，名称须匹配。每次一个游戏。首次必填 `memberNickname,memberPhone`，可传 `gender` 为 male 或 female，缺省按 male 处理。不再接收 `qrCode`，该字段会返回 400。历史 `introduction` 最多 500 字，省略时写空串。同一俱乐部已有同项资格或在审申请时拒绝 |
| `GET /v1/catalog/escorts/{id}/voice` | 公开 | 已获资格且账号可用的成员，返回 WAV，支持 Range |
| `POST /v1/admin/applications/{id}/review` | 管理员；`status,score?,note?` | 安排考核和考核通过可省略说明；拒绝须提供 2～500 字原因。通过需先进入考核，成绩 60～100，只授予本俱乐部该游戏和类型的资格。新成员由本店管理员在打手管理中开启接单 |
| `POST /v1/player/availability` | 旧兼容写入口，已禁用 | 已登录调用始终403；用户只可查询，不能自行改变接单状态；管理员使用下行接口 |
| `PATCH /v1/admin/players/{id}` | 管理员；`commissionBps?,available?,approved?` | 调整成员抽佣（0～10000基点，默认2000）/平台接单启用标志；`approved` 只能传 false，撤销全部入驻项目；不能通过 true 绕过考核 |
| `GET /v1/player/wallet` | 用户 | 本人报酬总额、待转账/已到账金额、完成订单和收入记录；API 存在，前端无独立钱包底部 tab |

游戏：`delta` 三角洲（国服）；`valorant` 无畏契约（国服·华东/华南/华北）；`lol` 英雄联盟（艾欧尼亚/峡谷之巅/黑色玫瑰）。组队 `hourly`，护航 `escort`。

当前共有六个可独立入驻项目。`service_profile.game_ids` 是档案擅长游戏，不能据此授予接单权；实际授权来自 `service_qualification(player_id,service_type,game_id)`。`approved=false` 会停用已有授权。

## 接口目录：订单

| 方法与路径 | 身份 / 参数 | 作用 |
|---|---|---|
| `GET /v1/orders` | 已登录；`scope,status,serviceType,gameId,query,refund` | 列表；scope 为 mine/all/hall；用户始终按归属授权，hall 再按入驻项目筛选；最多 500 条 |
| `GET /v1/orders/{id}` | 下单人、参与者、指定待接成员、员工 | 单笔订单、商品/金额快照、团队、时间线和记账状态 |
| `POST /v1/orders` | 用户；幂等键 + 下表字段 | 创建一个待支付订单和超时任务；价格与俱乐部归属由服务端商品确定 |
| `POST /v1/orders/grab` | 已入驻用户；`serviceType,gameId?` | 从公共池找到最早可接订单并接单；行锁、意愿、入驻和容量检查 |

### 创建订单字段

| 字段 | 含义与校验 |
|---|---|
| `productId` | 当前客户端必带选中商品；旧请求缺省时按类型与游戏补齐对应的官方俱乐部商品 |
| `serviceType` | `hourly/escort`，必须与商品一致；旧请求缺省 hourly |
| `gameId,region` | 必填，必须在游戏/区服目录中且匹配商品 |
| `quantity` | 组队总时长1～8小时；护航固定1；整数 |
| `copies` | 护航1～99；组队固定1；省略默认1，显式null/小数/字符串不接受 |
| `contactPhone` / `contactWechat` | 电话必填（7～15位数字，可带+、空格/短横线）；微信选填，最长64字符；两项加密保存 |
| `playerId` | 选填，指定本俱乐部符合当前游戏及服务资格的成员，付款后进入定向招募 |
| `task,taskPrice` | 仅兼容旧请求，不影响履约和计价，客户端不再提交 |
| `gameAccount` | 选填，游戏ID，最多 80 字。按联系方式权限加密和展示 |
| `note` | 兼容历史备注，最多 200 字 |

返回包含 `copies,quantity,unitPrice,amount,commissionBps,earnings`。金额=`unitPrice × quantity × copies`；新订单memberCommission=true，待接时按接单成员本人费率预估；入队后按成员快照分别计算，详见成员抽佣规则。对已有已退款订单则使用扣除已确认退款后的净额。相同用户、相同幂等键和相同内容返回同一订单；相同键不同内容返回 409。

例如购买官方三角洲组队服务，总服务3小时的请求体（幂等键放请求头，不放JSON）：

```json
{
  "productId":"club-hourly-delta",
  "serviceType":"hourly",
  "gameId":"delta",
  "region":"国服",
  "quantity":3,
  "copies":1,
  "contactPhone":"13800000000",
  "note":"服务开始时间待确认"
}
```

按当前预置单价，响应data中的 `amount=20400`、`earnings=16320`、`quantity=3`、`copies=1`、`status=unpaid`。这是结构/计算示例，不是已经创建的新订单；若商品价格被维护过，应以服务端返回快照为准。

### 订单动作

控制器为 `POST /v1/orders/{id}/{action}`，只接受下面已实现动作。未知 action 返回 404；不存在通用管理员任意修改订单状态接口。

| 完整路径后缀 | 身份 / 请求体 | 前置条件与效果 |
|---|---|---|
| `/accept` | 用户；空体 | 已付款 waiting、非冻结、不能自接；已取得对应接单资格并且 available=true。允许同时接不同订单，指定单只允许受邀成员接取；变 accepted |
| `/assign` | 管理员或客服，`playerId?,reason?,version?` | 已付款且未开始服务。选人时校验资格、平台开关和非买家身份，可指定已有其他订单的成员。对已接单或定向待接单，空选退回公开大厅 |
| `/release` | 接单负责人，`version?` | 仅 accepted，未开始、无冻结或结算。释放全队占用和定向邀请，保留支付，回到 waiting |
| `/add-assistant` | 负责人；`playerId` | 护航 accepted、非冻结、开始前；副手须已获对应游戏护航资格、允许接单、非买家且未加入本单；最多 8 人含负责人 |
| `/remove-assistant` | 负责人；`playerId` | 同上，只能移除已加入的副手，不能移除负责人 |
| `/start` | 负责人；空体 | accepted、非冻结；写 startedAt，变 serving，之后名单不能变动 |
| `/finish` | 负责人提交空对象 | serving 且未冻结时进入 confirming。组队无时长门槛，护航无任务完成勾选。旧字段仅供兼容。 |
| `/confirm` | 下单人；空对象 | 待确认且未被售后冻结时确认。与到期自动确认共用事务，释放占单并记入每位成员的钱包。同一订单只记账一次。 |
| `/cancel` | 下单人/管理员/客服；空体 | 仅 unpaid，且没有 creating/pending/unknown 支付尝试；变 cancelled |
| `/refund` | 下单人/管理员/客服；`amount,reason?` | 已付款、未取消、无已记账份额，售后 none/rejected；金额 1～订单金额分；原因选填，空时“用户申请售后”；进入 pending |
| `/review-refund` | 管理员/财务；`approve,note` | 仅 pending；说明 2～500；同意进入 processing 并排退款任务；拒绝变 rejected |
| `/pay` | 不支持真实收款 | 普通包直接返回 503；不能靠客户端调用把订单改成已支付 |

公开订单付款后进入所属俱乐部的待接单列表，经抢单或本店后台派单确定负责人。定向订单付款后进入所选成员的定向列表。历史定向订单保留指定人，已付款订单可继续履约和售后。旧个人商品订单不能创建新的支付尝试，已有支付尝试仍可查询、按快照处理渠道通知及退款。

### 状态及一致性

```mermaid
stateDiagram-v2
  [*] --> unpaid: 创建
  unpaid --> waiting: 服务端核验收款
  unpaid --> cancelled: 取消或超时关闭
  waiting --> accepted: 抢单 / 接受邀请 / 派单
  accepted --> serving: 负责人开始
  serving --> confirming: 提交完成
  confirming --> completed: 买家确认或满一小时自动确认并记账
```

售后单独为 `none → pending → processing → refunded`，或 `pending → rejected`。pending/processing 冻结接单、开始、提交、确认和记账。渠道确认全额退款变 cancelled 并释放本单参与记录；部分退款保留履约状态，按原费率重算预计收入。已有收入记账后禁止新退款，尚无结算冲账流程。

同一订单的抢单和改派通过数据库行锁与 `version` 条件更新串行处理。负责人和副手都可以参加多笔订单。`busy_slot` 按成员和订单记录，用于计算 `busy` 展示标志。只释放指定订单或该订单的一位副手。平台开关 `available` 仍由管理员控制，订单完成不会自动改变该开关。停用、资格不匹配、自接和重复入队的检查保留。

## 支付与退款接口

小程序客户端只在用户点击付款时开始准备 `wechat_virtual`。服务端仍核对微信身份、可用金币和本单应付金额，复用未决支付尝试。补差额后复核同一付款单，只有服务端确认扣币才能支付成功。H5 支付、独立钱包充值、退款和收入解冻规则不受本次修改影响。


| 方法与路径 | 身份 / 参数 | 当前作用 |
|---|---|---|
| `GET /v1/payments/channels` | 匿名可读 | 返回 channel/enabled/message。普通包的微信渠道默认关闭，支付宝保留预留占位 |
| `POST /v1/orders/{id}/payment-attempts` | 下单人；`channel` + 幂等键 | 渠道接入后创建 creating 支付尝试；复核商品和入驻、禁止重复未决支付；未配置时 503 |
| `GET /v1/payments/{id}` | 支付人/员工 | 查询状态、金额和客户端调起参数 `clientParams` |
| `POST /v1/payments/{id}/close` | 尝试所有者 | 查明原付款结果并请求关单，换渠道前须确认结果 |
| `POST /v1/payments/notify/wechat` | 渠道；原始 body + 请求头 | 交给适配器验签；再校验商户、金额、币种、交易号、通知事件唯一性 |
| `POST /v1/payments/notify/alipay` | 同上 | 成功响应 `success`；微信成功响应 SUCCESS JSON；不是前端支付确认接口 |

`PaymentGateway` 定义 create/query/close/verify/refund。微信普通商户渠道由 `WechatGateway` 使用官方 APIv3 SDK 处理，支付宝使用 `PaymentPorts.Unconfigured`。微信实际收款还依赖商户权限、账号绑定、正式站点和凭证配置。

收款成功→waiting；已取消订单迟到收款记 `late_paid`，重复收款记 `duplicate_paid`，进入 `PAYMENT_EXCEPTION` 待人工/后续渠道补偿，不重新放入公共池。退款批准不等于渠道已退，须退款任务确认后才写 refunded。

## 接口目录：管理与安全

| 方法与路径 | 身份 / 参数 | 用途；当前 UI |
|---|---|---|
| `GET /v1/admin/users` | 官方管理员，含可浏览 | 注册用户目录、档案和脱敏手机号，供成员管理使用。已关闭账号不出现在目录中 |
| `DELETE /v1/admin/users/{id}` | 可操作的官方管理员 | `confirm:true`；关闭账号并清理资料，保留历史交易 |
| `PATCH /v1/admin/users/{id}` | 可操作的官方管理员，`disabled` | 停用/启用用户并撤销用户会话；当前无对应按钮 |
| `GET /v1/admin/users/{id}/details` | 可操作的官方管理员 | 注册手机号、核验银行卡尾号、小程序微信绑定状态与微信昵称（`wechatNickname`），以及默认微信号（兼容历史联系微信号）；成员详情弹窗 |
| `GET /v1/admin/dashboard` | 任一员工 | 经营概览和本店待办，官方管理员另有待审俱乐部数 `pendingClubs` |
| `GET /v1/admin/clubs` | 官方管理员，含可浏览 | 俱乐部列表、公开 ID、主理人和约定抽佣比例 |
| `GET /v1/admin/clubs/reports/{section}` | 官方管理员，含可浏览 | 跨店只读，`players`、`orders`、`revenue`。可选 `clubId` 为内部键，可搜索六位公开 ID |
| `GET /v1/admin/wallet/revenue` | 管理员、财务、只读员工 | 仅按登录账号所属俱乐部查询订单收益，不接受客户端指定店铺。第三方响应省略平台收益及平台抽佣比例 |
| `GET /v1/admin/wallet/overview` | 官方管理员、财务、只读员工 | 自营订单收益与打手资金的来源汇总、打手明细和来源标志 |
| `PATCH /v1/admin/clubs/{id}` | 可操作的官方管理员 | 状态操作传 `status`，首次通过同时传 `platformBps`。单独调佣只传 `platformBps,expectedPlatformBps`，均为 0～10000 整数，原值不一致返回 409 |
| `GET /v1/admin/settlements` | 官方管理员/财务 | 收入记账记录，只读；没有独立结算菜单 |
| `GET /v1/admin/audit` | 可操作的官方管理员 | 旧后台兼容入口，返回空列表 |
| `GET /v1/admin/staff` | 官方管理员，含可浏览 | 页面传 `adminsOnly=true` 加载管理员。可操作账号省略该参数可获取官方员工目录 |
| `POST /v1/admin/staff` | 可操作的官方管理员 | 页面发送 `username,name,password,access` 创建管理员，兼容原员工创建参数 `role`，两种权限参数互斥 |
| `PATCH /v1/admin/staff/{id}` | 可操作的官方管理员 | 传 `access` 修改管理员权限，或传 `disabled` 禁用或恢复账号。实际变更立即撤销会话 |
| `GET /v1/admin/wallet/virtual-settlement` | 官方管理员，含可浏览 | 平台虚拟支付对账与提现历史，只读 |
| `GET /v1/admin/security/ip-bans` | 管理员 | 封禁列表；无独立 UI |
| `POST /v1/admin/security/ip-bans` | 管理员；`ip,reason,minutes` | IP 字面值、原因 2～200、时长 1～10080 分钟；不能封当前管理连接 IP |
| `DELETE /v1/admin/security/ip-bans?ip=...` | 管理员 | 解除指定 IP 封禁；无独立 UI |
| `GET /v1/admin/tasks/problems` | 管理员 | 最多 100 个 blocked/failed 任务；没有自动恢复任务的 HTTP 接口或页面 |

管理员初始化/密码恢复命令为 `npm run server:bootstrap -- <账号>`、`npm run server:reset-staff -- <账号>`，在服务器本机维护。私有 BCrypt 文件可首次初始化 `junmao_sm`。已有新名或旧名的官方管理员时，重启不另建账号、不改密码。数据库账号 `norman_app/norman_service` 与网页登录账号是不同体系。

## 内部验收与 Mock 专用能力

| 接口/能力 | 仅何处存在 | 作用 |
|---|---|---|
| `POST /v1/auth/sms/login/acceptance` | `-Pacceptance` JAR | `{role:user/player,accountId?}` 切换限定验收用户；拒绝员工角色 |
| `POST /v1/acceptance/orders/{id}/pay` | 验收 JAR，订单买家 | 通过 acceptance 渠道模拟付款，不是真钱 |
| `/v1/auth/mock-login`、`/v1/demo/reset` | 浏览器 Mock | 内存/本地存储调用；普通服务 JAR 没有对应真实能力 |

验收 Transport 将用户 mock-login 和 pay 重写到验收路径。验收包同时要求本机监听、开发模式、显式 ACCEPTANCE_MODE、独立 norman_acceptance、核准的 TLS RDS 主机、本机来源和代理、真实短信关闭；不用于公网生产。

验收种子仅在用户不存在时创建 5 个测试用户档案，包含普通老板、仅组队、仅护航、两类均入驻和副手。旧演示员工不自动重建；当前服务端只保留真实管理员登录。演示数据与产品能力分开记录，不把测试订单数当作版本内容。

## 缓存、任务、收入与安全实现

### 缓存和 SSE

`PublicOrderPool` 默认使用最长约 5 秒的进程缓存。启用 Redis 后，实例共用短时候选订单 ID，命中时由 MySQL 按 ID 重新过滤已付款、待接、未指派且未冻结的公开订单。缓存最多存 1000 个 ID，超过时直接查询完整候选集。事务内读取使用 MySQL，提交后才使快照失效。订单全部持久化在 RDS。

SSE 在实例内发送刷新信号，事务提交后每 300ms 合并，10 秒心跳，连接 55 秒到期重连；全局最多 512 连接、单用户 4 连接。

### 自动任务

| 类型 | aggregate_id 指向 | 做什么 |
|---|---|---|
| `CLOSE_ORDER` | 订单 ID | 创建后 10 分钟关闭未支付单；存在未决支付则等待查单，不盲目取消 |
| `PAYMENT_CREATE` | 支付尝试 ID | 向已配置渠道准备支付参数 |
| `PAYMENT_QUERY` | 支付尝试 ID | 查单及到期关单，发现已支付走服务端确认 |
| `REFUND` | 退款申请 ID | 发起/查询退款，核验结果后更新订单 |
| `PAYOUT` | 转账记录 ID | 当前 blocked；实际向成员转账待实现 |
| `PAYMENT_EXCEPTION` | 支付尝试 ID | 当前 blocked；迟到/重复收款的补偿待处理 |

每 5 秒扫描，每轮最多认领 20 个任务；`FOR UPDATE SKIP LOCKED`、60 秒租约、退避重试，尝试达到 8 次失败后标 failed；未配置渠道标 blocked。每分钟补充遗漏的超时订单任务；每小时清理过期会话和旧验证码/挑战/限流记录。没有自动清理业务订单的定时任务。

### 收入模型

买家确认完成时同事务写 `income_entry(status=credited)`、`payout(status=awaiting_channel)` 和 PAYOUT 任务，并关联每位成员的 settlementId。新订单服务金额先按人数均分，分的尾差按position顺序补齐，再按每位成员快照扣佣；旧订单整单净收入均分。`credited` 仅表示记账；正金额的`paid`才表示真实转账完成；零净收入直接标记无需转账，当前正式渠道未接入，不能把钱包 pending 当现金余额可提现。

### 安全措施

| 范围 | 当前实现 |
|---|---|
| SQL/输入 | MyBatis `#{}` 参数绑定、固定 SQL、转义 LIKE、字段白名单、整数和范围校验；无用户 SQL 执行接口 |
| 凭据 | BCrypt cost=12；手机号 AES-256-GCM 加密、HMAC 索引；token 仅存哈希；日志不输出密码/验证码 |
| 用户验证码 | 六位、5 分钟有效、单次使用、5 次错误失效；60 秒发送间隔、每手机号 5次/小时和10次/日、单 IP30次/小时；全站默认200条/日 |
| 登录与封禁 | 员工 IP20次/分钟、账号10次/5分钟；IP15分钟内超过20次验证失败封30分钟 |
| 通用请求 | IP1200次/分钟、账号300次/分钟；限流 MySQL 独立事务，失败业务不回滚安全计数 |
| 代理/来源 | 明确 Origin；只接受配置代理的 X-Real-IP，忽略 X-Forwarded-For；正式配置要求 HTTPS 与 Secure Cookie |
| 并发/幂等 | 事务、行锁、version、成员占单主键、订单/支付请求与记账唯一约束、通知去重 |

这是已有应用防护的清单，不代表完成正式上线安全验收。TOTP 辅助类和历史字段保留，但当前没有绑定/验证路由，不应把它列为已启用登录要求。

## 数据范围、已知限制与维护位置

| 范围 | 当前上限 / 限制 |
|---|---|
| 常规订单、商品、入驻申请列表 | 最多 500 条；不是游标分页接口 |
| 用户、服务档案、收入明细 | 最多 1000 条；钱包总额使用库内聚合，不受明细上限影响 |
| 审计 / 问题任务 | 审计最多 300 条；问题任务最多 100 条 |
| 经营趋势 | 按订单创建日归集当日订单净收款，不等于渠道到账对账单；今日实收按支付时间统计并扣已确认退款 |
| 配置 | 默认20%，支持管理员按成员调整；待支付10分钟；没有俱乐部设置写 API；游戏目录为代码常量 |
| 商品维护 | 平台目录通过数据库维护 |
| 订单/账号删除 | 管理员可关闭普通账号并保留历史交易。订单没有永久删除接口 |
| 待接入 | 短信送达及本机号真机验收、微信收款及退款启用与联调、银行付款、对账、实时客服、图片上传、生产监控与正式验收 |

| 修改目标 | 代码入口 |
|---|---|
| 路由 | `auth/AuthController`、`business/ClubController`、`admin/AdminController`、`payment/PaymentController` |
| 商品与入驻 | `business/CatalogService`、`CatalogMapper` |
| 订单规则与读模型 | `business/OrderService`、`OrderMapper`、`OrderViews` |
| 收款退款与收入 | `payment/PaymentService`、`PaymentGateway`、`PaymentPorts`、`business/LedgerService`、`LedgerMapper` |
| 会话与权限 | `auth/AuthService`、`security/ApiSecurityFilter`、`config/SecurityConfig` |
| 限流/封禁/任务 | `security/AbuseService`、`SecurityMapper`、`jobs/TaskRunner`、`TaskService` |
| DB 结构 | `server/src/main/resources/db/migration` 和 `server/src/main/java/db/migration` |

发布前按变更运行 `npm run server:test`，验收包运行 `npm run server:build:acceptance`；普通包运行 `npm run server:build`。不要将自动化测试指向实际业务库。

当前 RDS 应用账号无 ALTER 权限：新增迁移先由数据库管理入口准备 DDL，再发布应用登记/校验迁移；V5/V6/V7/V8 已支持管理员预建结构。V5 增加 copies 默认1，不改历史金额。应用更新脚本 `deploy/rds/update.sh` 创建新发布目录、切换 current、重启并检查健康，失败恢复旧应用；不是双实例零停机发布，也不会自动回滚数据库结构。不可兼容迁移需单独设计升级和回退步骤。

## 本人注册联系方式

`GET /v1/auth/contact`：仅普通用户登录态，返回`{userId,phone}`，不接受目标用户ID，不提供员工代查。通过`login_identity`的本人phone身份解密注册号码，没有身份则返回空字符串。沿用API默认`Cache-Control: no-store`；登录/会话响应继续不携带完整手机号。订单的contactPhone依旧必须显式有效，用户可使用其他联系电话，不会因此修改登录身份。短信验证码登录/注册是当前正式登录方案；已有发送SDK、限流、验证码与注册实现，当时线上短信发送仍待配置，后续 PNVS 配置见 2026-12-05 记录。

## 1.0.2 开发记录（未正式发布）

### 2026-12-19 自营结算与官方俱乐部经营权限

- V42 启用内置俱乐部经营管理与分佣配置，按新旧订单快照核算自营俱乐部内部自动结算，现有人工付款记录与成员钱包资金流程保持适用。全量及最终专项测试、验收包健康检查通过。

### 2026-12-18 入驻性别和本人广告详情

- 首次申请在同一事务内写入入驻昵称与公开性别。后续申请沿用既有值，传入不同值返回 409，变更入口仍为个人公开资料。筛选按 `service_profile.gender` 精确查询，未公开只在全部列表可见。
- 成员详情和单俱乐部达人列表允许浏览本人。用于招募的服务类型查询、全站列表仍排除本人，保留禁止自关注、禁止自选和资格校验。俱乐部广告保留营业状态和目标成员有效性检查，展示与浏览者身份无关。跨站请求校验维持原规则。
- [OpenAPI](../../server/openapi.json) 同步字段和查询语义。270 项服务端测试通过，覆盖性别默认、修改、复用、本人广告与指定成员隔离。
- 已部署应用提交 `48963fe`。15:05 服务恢复健康，网关继续使用原防护配置。官网与小程序入口的广告、成员详情、性别筛选及未登录权限校验通过，管理平台和通知域名隔离复核通过。

### 2026-12-18 俱乐部轮播与用户关注（已部署 V37）

- 产品版本与 OpenAPI 调整至 1.0.2，Maven 坐标保持不变。

- [轮播服务](../../server/src/main/java/cn/normanclub/business/ClubBannerService.java)校验管理员身份、俱乐部归属、位置、成员资格和版本。活动和成员广告目标互斥。俱乐部行锁和唯一键保护并发编辑。客户端先压缩，服务端校验和重新编码 JPEG，封面和长图的入站限制分别为 128 KiB 和 420 KiB。网关仅为新增的后台上传路径增加 768 KiB 额度，保留鉴权、CSRF、限流与 WAF。
- [用户关系](../../server/src/main/java/cn/normanclub/business/SocialService.java)按账号有向关注。俱乐部收藏沿用原关系。个人资料 `escort.gender` 仅由具备资格的本人选填，值为 unknown、male、female。达人公开资料增加 gender 和当前用户的 following，列表可按 male 或 female 筛选。
- 已同步 [OpenAPI](../../server/openapi.json)。本地 H2 与 Redis 全量 268 项服务端测试通过，覆盖重复关注、回关、账号隔离、公开性别和轮播权限、图片、并发版本及失效目标。
- 上海时间 12:51:38 切换至 `404648a`，12:52:14 健康检查通过。服务包 SHA-256 为 `1a66765641fe194e1fbc8992252d8b59034b86dccb2b2e5ce3d992c805959ba8`。已保留 RDS 快照、旧服务包、前端文件、启动与网关配置。支付配置未变。H5、小程序、管理后台和通知入口均通过域名隔离及缓存策略检查。
- 13:33 网关修复关注请求误拦截。CRS 930120 在 JSON 键名 `json.profileId` 中匹配了 `.profile`。仅对 `POST /api/v1/account/social` 排除该规则对这一键名的检查。字段值、其他字段、其他路由和其他规则继续检查。通过隔离网关测试，线上 H5 与小程序匿名请求均从 HTML 403 变为应用 JSON 401。已单独复测关注、回关、取消关注和账号隔离。

## 1.0.1 开发记录（未正式发布）

### 2026-12-17 V36 公网服务切换

- 应用提交 `0f0b86b`。服务端生产包 SHA-256 为 `831bbbcbd014527f9a049f8cff9ba398b0b842d1730e2df3b4bb69651a4572d3`。保留原服务包、静态资源、启动配置与 Nginx 配置，确认 RDS 快照成功后切换应用。原支付参数及虚拟支付自动提现开关保持不变。
- 上海时间 20:53:58 开始切换，20:54:34 恢复健康，20:54:41 完成前端切换。H5 与小程序入口均验证俱乐部、两类商品和成员目录。源站及公网的 HTTPS、缓存策略、用户端、后台、小程序与通知入口隔离检查通过。
- 本地启用独立 Redis 后服务端 266 项测试全部通过，部署配置 16 项测试通过。复查服务健康，未发生自动重启。线上只读检查未触发下单、支付或提现。

### 2026-12-17 推荐与大神的公开卡片（1.0.1）

- [公开目录](../../server/src/main/java/cn/normanclub/business/CatalogService.java)按俱乐部聚合有效收藏账号和已通过资格的不同成员。公开响应不返回收藏人身份、联系方式或抽佣比例。成员目录无游戏、类型筛选时仍按陪玩广告位排列。
- 复用成员详情的公开商品查询，最多读取最近 500 件营业中俱乐部在售商品，再应用历史文案限制。按俱乐部、游戏和服务类型取最低单价，`offers` 只返回 `gameId,serviceType,minPrice`，金额为分。整批查询，避免逐卡查询价格。起价仅供浏览，提交订单仍校验具体商品。
- [接口契约](../../server/openapi.json)已同步。离线 H2 验证重复收藏、非营业俱乐部、下架及文案受限商品、价格分组与广告位顺序。最初跳过的两项 Redis 测试已在部署前补跑并通过。

### 2026-12-17 广告位管理、分页和俱乐部收藏（1.0.1 V35、V36）

- 「收藏」继续使用 `club-follows` 和 `following`，客户端名称调整不影响原有关系。
- [广告位管理](../../server/src/main/java/cn/normanclub/business/HomeRankingService.java)按列表独立保存，带修订号和操作记录。三类列表先按营业、上架、成员资格、用户可见性和筛选条件取有效结果，再按指定位置插入，空位自动补齐。条目不足时连续显示。排序不授予新的下单或接单权限。
- 商品首页查询优先取匹配的指定商品，续页排除全部指定商品。游标包含自然顺序的末项时间、ID 和商品列表修订号。仅商品排位变化使旧游标返回 409，客户端保留筛选后重新请求第一页。

- 商品和成员目录的 `clubId` 可传逗号分隔的多个内部 ID。收藏仅使用当前会话用户查询。收藏写入锁定本人账号并检查当前营业状态，注销和后台删除账号清除该账号的收藏。
- 自动位置按创建时间降序、商品 ID 升序浏览。首屏省略游标，后续沿用原筛选条件和上页 `nextCursor`，末页省略该字段。搜索覆盖标题、简介、俱乐部名和编号以及游戏名。旧商品文案检查在返回前执行，跳过被屏蔽商品后继续补足当前页。
- [接口契约](../../server/openapi.json)已更新。本地 266 项服务端测试通过，含跨端收藏、账号隔离、停业恢复、资格筛选、同时间商品、上架与下架、指定位置、跨页去重、权限和修订冲突。先迁移 V35、V36，再启用服务和配套前端。

### 2026-12-17 小程序虚拟支付提现

- 现网 XPay 客户端新增平台余额、创建和查询提现单三种签名请求，服务端独立调度，详见本手册开头。离线 H2、Redis 共 263 项测试通过，含 13 项提现与渠道专项测试。覆盖上海时区、跨实例竞争、请求超时、重启、零余额、单位、签名、状态约束及回执不符。自动化验证使用模拟渠道，未触发真实提现。

### 2026-12-16 俱乐部订单金额与收益字段

- 本店收益与官方收益报表同时提供原金额 `amount` 和扣除已确认退款后的 `orderNet`。官方财务概览与来源汇总增加原金额，收益计算沿用净额。
- `GET /v1/admin/wallet/revenue` 对第三方账号按字段白名单返回明细与汇总，移除 `platformProfit` 和 `platformBps`。官方账号保留原有财务权限。仍可从净额、打手报酬与俱乐部收益推算差额。
- 本地服务端 248 项测试通过，包含部分退款、来源统计、第三方接口字段和官方收益核算。未改动资金流转。

### 2026-12-16 俱乐部只读报表与收益来源

- `ClubReportController` 分离官方跨店读取和本店收益读取。查询使用绑定参数，`q` 最长 100 字，`page` 从 1 开始，每页 20 条。订单与收益按 `source=all|h5|mini` 筛选。打手按俱乐部与成员聚合，接单状态考虑该店开关、营业状态、账号和资格。列表不返回联系电话、微信、收款码或支付标识。
- `RevenueSql` 按订单绑定的唯一成功付款识别渠道。仅计已完成、已付款、币种为 CNY、用户与金额一致、有商户号和交易号的微信付款。普通微信、H5 跳转和 Native 归 H5，微信虚拟支付归小程序。无有效付款的历史资金标未识别，不根据解冻状态推断渠道。平台收益查询排除模拟支付、重复支付和未付款订单。
- 订单净额为实付扣除已确认退款（最低 0）。自营净额减打手报酬全计平台，俱乐部不重复计收益。第三方按订单快照的约定比例乘净额，向下取整到分计平台收益，净额再扣平台收益和打手报酬为俱乐部收益。金额均为扣渠道手续费前。历史缺少约定比例的第三方订单保留净额和报酬，分成留空并统计 `unpricedCount`。收益总计对全部匹配订单计算。
- 本次不启动第三方收款或实际分账。H2 集成测试覆盖两种来源、调佣前后、部分退款、历史缺失、重复支付、权限与分页。第三方支付凭证仅使用隔离测试数据。

### 2026-12-16 六位编号、单店申请与平台抽佣调整

- V31 为俱乐部新增六位公开 ID。返回的 `clubNo` 保留前导零，见员工会话、俱乐部列表、打手入驻选项及公开商品。俱乐部内部主键仍用于授权、管理路由和外键，君茂电竞为 `official`。注册时对名称执行 NFKC 规范化，合并连续空格，按小写占用唯一名称，重复返回 409。取号先锁官方行再读最新普通号，跳过六位相同数字，超出范围停止发号。
- 打手申请必须提交六位字符串 `clubId` 和匹配的 `clubName`。服务端解析到营业中俱乐部并核对名称，每次只写一条，不默认申请官方。旧请求缺少选择时返回 400。主理人发布商品时从员工会话写入所属俱乐部，确认招募沿用商品关联。指定成员列表、选中校验及创建订单核对本店、游戏、服务、接单状态。
- 概览增加 `pendingClubs`，只有官方管理员返回全站待审核俱乐部数。其他员工返回 0。打手入驻按本店待审核和考核中两种状态计数。调整平台抽佣只变更入驻俱乐部约定比例及更新时间，并记录调整前后的基点。保留历史订单、打手佣金及原收款限制。
- 验证完成 247 项普通服务端测试（含临时 Redis）和 9 项验收测试。覆盖并发分号、名称冲突、豹子号边界、调佣权限与并发冲突、申请和指定成员的俱乐部隔离。未连接正式数据库或收款渠道。

### 2026-12-16 俱乐部管理、数据边界和收款限制

- 俱乐部入驻改用上表后台匿名接口。只允许可信来源、`X-Session-Audience: staff`、`X-Client-Type: h5` 且未登录的申请人。独立域名配置仅向后台放行两个 POST。移除用户端 `/v1/club-applications` 读写接口，申请与用户账号解耦，名称和登录名须唯一。商户号仅登记，禁止提交证书或私钥。提交后主理人账号仍处于禁用状态，未签发会话。
- 本地验收命令只在回环地址启动前端 4237 和服务端 8091，第二套预览可使用 4238 和 8092。验收包启用 H2 运行时，正式包仍仅测试时引入 H2。启动器生成随机测试配置，不读取正式服务器环境文件，不启用真实支付或短信。官方账号由本机初始化，密码哈希文件仅当前用户可读。修正验收样例打手授权的官方俱乐部归属。
- 官方管理员通过 `GET /v1/admin/clubs` 查看俱乐部，通过 `PATCH /v1/admin/clubs/{id}` 审核、切换状态或单独调整在营和暂停俱乐部的平台抽佣。首次通过填写 `platformBps`（0～10000 基点），启用主理人。驳回释放申请、名称和登录名。暂停后停止新招募，已有订单可继续履约。清退前检查未完成订单和售后，清退后关闭申请、禁用员工账号并撤销会话。君茂电竞不可暂停或清退。
- 员工会话提供 `clubId,clubName,official`。服务端从员工身份限定本店商品、订单、打手、入驻申请、派单、售后和概览。官方工作台的经营数据同样只取君茂电竞。全站用户、员工管理、审计、财务及运维接口另外校验官方身份和角色。用户按商品确定订单归属。大厅、指定成员、抢单、改派与副手均核对所属俱乐部、游戏、服务类型和接单资格。旧打手入驻请求缺少 clubId 时归官方。
- 约定平台比例与本店打手抽佣分别存储。当前只有官方商品开放客户端下单和收款，第三方商品返回 `checkoutEnabled=false`，移动端关闭招募入口。订单 API 可按营业中店铺的商品生成待支付订单，服务端拒绝对该类订单发起支付或扣金币，无付款时沿用超时关单。官方 H5 微信支付及小程序金币沿用原通道。未接入第三方真实支付、分账、退款及结算，登记商户号不启用扣款。后续 H5 接入可参考[微信支付服务商分账](https://pay.wechatpay.cn/static/partner_ability/fund_split.shtml)及[查询最大分账比例](https://pay.weixin.qq.com/doc/v3/partner/4012466864)。
- 本地使用独立 Redis 跑完 244 项服务端测试，另通过 9 项验收包测试和 16 项部署配置测试，覆盖多店同一打手、跨店读写隔离、暂停恢复、驳回重申、存量订单迁移及清退后会话失效。第三方已付款订单为测试夹具，未发生真实资金操作。接口定义同步到 `server/openapi.json`。


2026-12-15 增加两个 H5 域名的精确来源、备案号、授权状态和渠道隔离，保留原站授权兼容性。验证了跨站授权拒绝、错误主机拒绝、双向 TLS、客户端地址传递、独立站路由和公网四入口。未触发真实登录、发短信或支付，未改生产 Java 和业务网关配置。

| 日期 | 内容 | 验证与部署 |
|---|---|---|
| 2026-10-26 | 建立接口与能力基线；含按游戏/类型入驻、公共/私有单、占单、协作、售后、自动记账、密码登录、SSE 和多份邀约 | `33695dc`；39项普通后端测试、8项验收 HTTP 测试通过；云端已迁移V5并部署 `uat-20261026-order-copies-02`，健康UP；真实资金与微信真机未验收 |
| 2026-10-26 | 用户接单状态写接口改为403；只允许平台管理员通过既有成员管理接口设置available，订单busy_slot机制保持 | 无数据库迁移；40项后端+9项验收HTTP测试通过；部署uat-20261026-platform-status-01健康UP，线上旧用户写入口403且原值不变；仍为1.0.1 |
| 2026-10-27 | 组队总时长/护航份数分离；联系方式加密持久化及归属可见性；独立个人页沿用现有列表接口 | 1.0.1未正式发布；迁移及校验见测试与交付记录 |
| 2026-10-27 | 新增本人注册手机号读取接口，复用加密短信身份；会话响应和缓存不保存完整号码 | 无新迁移；43项后端、9项验收HTTP测试通过；已部署uat-20261027-recruitment-simple-01，健康UP、未登录读取401 |

以后记录格式：`日期｜接口/规则变化｜权限和数据影响｜所需迁移｜测试及回退边界`。当前无已正式发布历史版本。


## 2026-10-27：下单时长与联系方式（1.0.1 开发中）

- `POST /v1/orders` 新增必填 `contactPhone`（最长24字符，支持手机/座机、开头+及空格/短横线，7～15位数字）、选填 `contactWechat`（最长64字符）。空电话或格式不正确返回400。联系方式参与原有创建幂等内容校验。
- 新组队订单 `quantity=1～8` 为服务总时长，`copies` 只能1；总价=商品单价×quantity。护航 `quantity=1`，`copies=1～99`，总价=商品单价×copies。服务端仍锁定商品价格，不采用客户端报价。
- 旧多份组队订单不改数量、金额、收入和时间；履约计时继续使用quantity×copies，前端汇总展示总小时数。
- 联系方式用现有Crypto/AES-GCM加密为`club_order.contact_phone_enc/contact_wechat_enc`。`OrderViews`默认移除密文及联系方式，只有带Actor的授权订单视图可解密给买家、已经接单的order_member和员工。公共池及待接指定邀请不返回联系方式；日志、时间线、默认CSV不记录联系方式。通用运营概览/钱包视图不携带联系方式。
- Flyway V6只加两个可空字段；历史订单为空，不回填。普通应用账号无ALTER权限时，管理员先建字段，再部署服务端登记V6，最后切换前端；旧服务端可继续读取新增可空列。


2026-10-27 验证记录：96项TypeScript业务测试、类型检查、42项普通后端测试、9项验收HTTP测试通过，H5与小程序构建通过；云端已核验V6，用户端/后台HTTP 200、API健康UP。招募文案和独立路由为后续前端修订，已重新构建并通过云端界面检查。小程序仍仅编译校验，未做微信真机验收。产品版本保持1.0.1（未正式发布）。

2026-10-27 接单状态说明：service_profile.available是平台控制的接单开关，busy由busy_slot占用推导，二者与按游戏/类型的入驻权限分别判断。平台关闭且无占单属于暂停接单，不能当作服务中；新前端修正展示与原因提示，服务端规则及接口不变。此次没有自动开启任何成员、不修改订单或数据库，也不重启API。

## 2026-10-27 成员抽佣规则（V7，产品仍1.0.1）

- PATCH /v1/admin/players/{id}仅管理员可写available、approved=false、commissionBps；旧price写入返回400。费率为0～10000整数基点，默认2000，商品价格仍来自product.price。
- 新订单memberCommission=true，接单/改派负责人或添加副手时，将该成员service_profile.commission_bps复制到order_member.commission_bps。已有快照不随档案配置变化；移除再加入视为新加入，重新锁定；开始服务后不能增减成员。
- gross=max(0,amount-已确认退款)，先按成员数均分，分的尾差按position顺序补齐；个人净收入=floor(个人gross×(10000-个人快照)/10000)。团队earnings是各人净收入之和；不能先算整单净收入再均分。例：¥100，两人分别抽10%/30%，收入¥45/¥35。净收入向下取整到分，各人舍入可能与整单统一扣佣相差数分。
- 公共池保留订单原始实体，视图按当前接单者费率单独计算待接earnings和estimatedCommissionBps，不污染共享缓存，也不泄露联系方式。待接预估不锁费率；真正加入时锁定。定向招募同样处理。
- 退款确认后按剩余服务金额及已锁定费率重算；记账、钱包和前端participantEarnings共用相同语义。零净收入直接记为无需转账的paid收入，不创建零金额payout/任务；正金额仍只credited，不声称真实转账成功。
- V7前全部订单memberCommission=false，order_member费率可空，继续使用原commissionBps/earnings及原净报酬均分，不回填或重算历史金额、收入和结算。
- 部署先管理员执行V7增量DDL，再更新服务端登记V7，最后使用新版前端。若已有memberCommission=true订单，不能回退到不认识成员费率的旧服务端/旧前端；应保留新算法修复或发布兼容版本。新增字段和Flyway记录不回删。

2026-10-27交付验证：104项前端、48项后端、9项验收HTTP测试通过；云端已部署uat-20261027-member-commission-01并登记V7，API健康UP，前后端页面200。已覆盖不同成员费率、加入快照、移除再加入、退款、记账去重、零金额不转账及旧订单沿用原规则。未在云端新建测试订单或修改现有成员费率；产品1.0.1未正式发布。


## 2026-10-28 接口安全基线（1.0.1，未正式发布）

本轮沿用现有服务端鉴权，不把页面隐藏或客户端参数作为授权依据。没有增加真实收款能力，没有修改数据库结构或用户权限。

| 边界 | 已实现与本次加固 |
|---|---|
| 登录与会话 | 用户采用短信验证码、员工采用密码；验证码限次/限时/单次使用，密码 BCrypt、统一失败提示与持久化限流；用户与员工会话隔离，H5 使用 HttpOnly/SameSite=Strict Cookie 与写请求 CSRF，员工会话8小时且闲置30分钟失效。退出/禁用撤销会话；不返回密码、哈希或完整注册号码到会话响应 |
| 浏览器请求 | Origin 如存在必须精确匹配白名单；声明 `X-Client-Type: h5` 的写请求必须有可信 Origin，涵盖尚未登录的短信/密码登录；`Sec-Fetch-Site: cross-site` 在缺少可信 Origin 时拒绝。无这些浏览器头的渠道通知/原生请求仍依靠自身验签或 Bearer，不凭 client-type 授权 |
| 正式配置 | 启动时校验 HTTPS、Secure Cookie、精确来源和两把不同的32字节加密/哈希密钥；来源不允许路径、用户信息、查询、片段、通配符和无效端口；生产禁止短信 outbox。不得直接轮换现有密钥，否则会破坏现有密文和身份查找，应另做迁移 |
| 资源权限 | 服务端复核订单归属、成员资格、后台角色；订单金额来自商品及数量，客户端不能指定抽佣、付款成功或结算金额。敏感读请求 no-store，联系方式按买家/已接单成员/员工授权返回 |
| 支付回调 | 只允许已配置渠道适配器返回验签结果；结果渠道必须与回调URL一致，再核对商户、支付单、订单金额和CNY。交易号、事件号、商户号必须非空且无控制字符；返回成功前在同一事务写通知与订单 |
| 查单/关单 | 渠道主动查询或关单返回 paid 时，必须与本次请求的 paymentId 和渠道一致，再走同一确认流程，不能用另一笔支付的成功响应更新订单 |
| 重放与异常 | 通知主键 `channel:eventId` 只能绑定原 payment_id；跨支付复用事件或更改已确认交易号返回409。同笔相同事件幂等成功；迟到/重复收款进入异常补偿，不重开已取消订单。退款确认需匹配退款单、金额及有效渠道退款号 |

真实支付接入的适配器契约：使用渠道官方 SDK/协议核验原始请求签名、证书/公钥、商户及应用身份、通知时间/重放规则、付款成功状态；主动查单同样验证响应来源与归属。`VerifiedPayment` 只能由该可信服务端适配器产生，不能由浏览器提交。浏览器返回页只触发查询，最终以服务端已核验状态为准；前端重试沿用幂等键。

该次验收列出的后续工作包括渠道签约及真实支付/退款 SDK；支付、退款、重复/迟到回调和对账的沙箱及生产小额验收；异常退款补偿及退款冲账；管理员多因素/关键资金操作再次认证、商户密钥托管轮换和告警。目前没有管理员 MFA 绑定/登录验证路由，也没有真实转账或完整对账，不能将现有模拟支付和预留接口视为这些能力已完成。

维护验证覆盖：篡改金额/商户/币种、回调渠道错配、查单/关单返回另一支付单、跨单复用事件、同事件更改交易号、重复通知、浏览器来源、Cookie/CSRF、原生 Bearer、员工权限与限流。测试使用隔离 H2，不连接业务 RDS。

参考：[OWASP支付网关集成](https://cheatsheetseries.owasp.org/cheatsheets/Third_Party_Payment_Gateway_Integration_Cheat_Sheet.html)、[认证](https://cheatsheetseries.owasp.org/cheatsheets/Authentication_Cheat_Sheet.html)、[CSRF](https://cheatsheetseries.owasp.org/cheatsheets/Cross-Site_Request_Forgery_Prevention_Cheat_Sheet.html)。

2026-10-28 验证记录：107项TypeScript测试、54项普通后端测试、9项验收HTTP测试及类型检查通过；普通HTTP/验收H5、小程序、普通/验收服务端构建通过。新增安全回归覆盖支付归属、事件重放、浏览器来源和请求地址。数据库仍V7、产品仍1.0.1未正式发布。本次仅完成本地代码及构建，Work设置禁用本地浏览器控制，无法进入现有阿里云Workbench上传，尚未同步云端；线上仍为上次已部署版本。


## 2026-10-28 电脑部署权限（已授权并验证）

按所有者要求开通电脑专用 `norman-deploy` SSH通道：独立电脑密钥，root持有的ForceCommand固定worker仅支持项目归档上传、部署及健康查询；无任意shell/SFTP/端口转发，不改变两台手机与 `norman-preview` 的只读预览权限。上传限制、哈希、归档安全检查、发布互斥、固定服务重启及失败恢复已经实现，并通过7项隔离测试和语法检查；所有者已通过Workbench执行首次授权，已完成SSH状态查询、上传与部署验证。运维文件与授权、撤销步骤见 [验收说明](../ACCEPTANCE.md)。应用代码部署本身具有应用数据访问能力，应保护本机私钥；新通道不提供数据库管理/迁移或OS配置权限。没有业务API或表结构变化，产品仍1.0.1未正式发布，数据库仍V7。


2026-10-28 云端交付：已通过电脑专用SSH通道部署 `uat-20261028-request-security-01`，取代 `uat-20261027-member-commission-01`。发布包SHA-256为 `22bee3dfe7821449b97c97dcfc20b1d45fe06c9f34ad6ba52085ef994fa51b70`；root worker确认上传哈希、current切换及健康UP。15项云端检查通过：用户端/后台200且入口JS及内容哈希匹配本地验收构建；API健康UP、no-store、匿名用户/员工会话401；H5登录缺少/伪造Origin均403，跨站元数据缺少可信Origin为403，可信Origin正常进入参数校验。真实微信/支付宝渠道仍disabled。没有创建测试订单、付款或注册用户。没有新增数据库迁移；产品仍1.0.1未正式发布。检查记录在 `artifacts/request-security-cloud-proof-20261028.json`；此前“尚未同步”的开发记录已由本次交付完成。

### 2026-10-31 开发记录

身份登记与加密存储、Bitmap预筛和唯一索引、成年或入驻下单规则、短信/密码登录注册分离、找回密码、注销账号；产品保持1.0.1未正式发布。验证通过：68项普通服务端测试（含独立迁移和密码重置并发回归）、9项验收HTTP测试、109项TypeScript测试及类型检查；普通HTTP/验收H5和小程序构建通过。DMS核验Flyway V8、7个用户新增字段、短信用途字段及证件唯一索引；云端实际验证未登记未入驻拦截、跳转实名页面和已入驻豁免，未提交真实证件或创建订单。

用户密码登录在Bcrypt验证后锁定用户，并用FOR UPDATE重新读取最新密码Hash；即使MySQL采用REPEATABLE READ，也不能在并发短信重置后凭旧密码签发新会话。对应并发回归已通过。

最终云端内部验收发布：`uat-20261031-user-identity-03`，2026-10-31 API健康UP；用户端/后台HTTPS均200，TLS校验通过，匿名身份资料接口401、恶意Origin403。产品仍1.0.1未正式发布。当前电脑4190/8443 SSH转发已恢复，安卓仍需保持原ConnectBot连接。

## 2026-11-02 本轮验证与交付记录

- 产品1.0.1，未正式发布；首次本地构建目标V9、当时云端V8；随后云端部署记录见下节，始终未执行真实收款、退款或银行转账。
- 前端113项测试、两端vue-tsc通过；HTTP H5、验收H5、小程序构建通过。小程序仅编译校验，不代表真机支付能力。
- 普通后端79项、验收后端9项测试通过；另6项钱包测试在H2连接池默认REPEATABLE_READ环境通过，业务资金事务显式READ_COMMITTED。不是已在RDS完成并发实测。
- 官方SDK临时RSA签名/AES-GCM通知测试通过，包括篡改、过期、错误AppID拒绝；真实商户联调尚未进行。
- 部署包 `artifacts/uat-20261102-wallet-01.tar.gz`（约44MiB）及SHA256已生成，含验收JAR及配套前端；机器可读验证记录 `artifacts/wallet-validation.json`。先执行V9管理员SQL再部署，未替换现有云端健康版本。
- 浏览器工具明确返回 `Local browser use is disabled in Work settings`，因此本轮未进行浏览器视觉验收，也未通过阿里云DMS执行DDL。

## 2026-11-02 云端钱包部署完成

- 内部验收部署 `uat-20261102-wallet-01`；产品版本仍为 **1.0.1，未正式发布**。本节更新此前“待部署/浏览器受阻”的状态。
- 原RDS实例的norman_acceptance库（MySQL 8.4.7）已新增7张InnoDB表，核验52个字段、10个唯一键、5个查询索引、3个资金CHECK；应用以原DML权限启动后Flyway登记到 **V9**。未回填历史收入，新钱包收入及提现表初始均为0行。
- 固定命令SSH部署上传SHA256与本地部署包一致，服务健康UP；已通过浏览器验证成员“我的钱包”、后台管理员登录及“钱包提现”工作台，页面无接口错误。
- 实际渠道查询确认wechat=false、alipay=false，仅内部acceptance模拟支付可用。没有产生真实收款、提现或银行转账；真实商户/服务号资料、短信及真实渠道联调仍待完成。
- 回归沿用同一已验证构建：前端113项、普通后端79项、验收后端9项通过，另6项H2可重复读连接池钱包用例通过。云端验收未伪造真实可提现资金；真实提现状态流转以隔离集成测试验证，未做银行实付联调。
- 验收截图：`artifacts/wallet-cloud-mobile.jpg`、`artifacts/wallet-cloud-admin.jpg`、`artifacts/wallet-cloud-schema.jpg`；部署与验证元数据见 `artifacts/wallet-validation.json`。
- 用户端 `http://127.0.0.1:4190/mobile/`、后台 `http://127.0.0.1:4190/admin/`；私下HTTPS预览仍使用已配置设备的SSH转发，不代表公网正式发布。两端维护文档与表字段字典已同步。

### 2026-11-27 Redis 接入

- 公共接单池可用 Redis 共享五秒候选订单 ID 缓存。支付、接单和售后事务提交后更新失效标记，较早的并发读取无法回填过期快照。服务端继续用 MySQL 校验接单资格和订单状态，缓存异常时回退到进程缓存和 MySQL。
- 默认关闭。验收与生产可通过环境变量分别配置私有地址和键前缀，数据库结构无需迁移。小程序在备案完成前仍用现有项目的 Mock 模式。
- 关闭 Redis 时，本地后端回归 86 项通过，另有 1 项 Redis 专用测试按条件跳过。开启 Redis 7.4.12 时，3 项集成测试通过，并确认了应用实际读取、写入和更新缓存。模拟 Redis 连接被拒绝时，2 项接单测试通过并记录了回退日志。验收版 9 项测试通过，JAR 构建完成。

### 2026-11-27 移除个人商品

商品目录仅提供平台在售商品。删除个人商品发布、上下架与本人目录接口；新订单只允许选择平台商品。历史订单、后台派单、原有支付尝试的回调和退款继续按原有快照处理。

服务端 89 项回归测试通过，按条件跳过 1 项 Redis 专用测试。验收版 9 项测试通过。旧接口拒绝写入、历史定向单保留以及已发起支付继续处理均已在本地验证。云端尚未部署。

### 2026-11-27 微信登录与虚拟支付沙箱

新增小程序 code 交换与微信内 H5 服务号 OAuth，独立配置 AppID。用户通过注册手机号短信授权绑定，按渠道和 AppID 查找身份。小程序签发用户 Bearer 会话，H5 签发既有用户 Cookie。H5 使用绑定浏览器且五分钟有效的一次性授权状态，回调固定跳回受信任站点，敏感凭据由服务端读取。

虚拟支付沙箱固定 `env=1`，用平台订单快照生成签名，查单核对单号、沙箱环境、渠道类型和金额。沙箱只签名和查询，正式交易与钱包的入账需要独立的现网接入。新增端点列在 [OpenAPI](../../server/openapi.json)。V11、真实微信登录和沙箱服务均未部署到云环境。

普通后端 100 项通过，按条件跳过 1 项 Redis 专用测试。验收后端 9 项通过。微信登录与虚拟支付专项使用模拟微信响应。

### 2026-11-27 手机号统一登录

小程序、H5 运营商认证及短信备用流程均在服务端验证号码归属，并按既有手机号 HMAC 唯一身份建立普通用户会话。首次成功创建普通用户，沿用已有手机号身份与加密规则，无数据库迁移。并发首次验证只保留一个用户。短信按用途、时效、尝试次数和消耗状态校验；微信与阿里云一次性凭证由对应渠道验证。H5 同源校验、速率限制、安全 Cookie 和已登录请求 CSRF 规则继续生效。

已有密码和微信绑定接口继续供账户安全与旧客户端使用。微信手机号和阿里云号码认证默认关闭，启用方式见[服务端配置](../SERVER.md#手机号登录配置)。产品版本保持 1.0.1。

后端构建共运行 109 项测试，108 项通过，1 项跳过。以本机 MySQL 和本地短信收件箱核验同账号登录、自动建号、验证码单次使用与跨来源拒绝。

### 2026-11-28 品牌更名

`GET /v1/club` 返回「君茂电竞」。目录在读取时统一此前使用的官方品牌名称，新订单按当前官方商品标题生成快照。历史订单快照保留。本记录覆盖 1.0.1 本地源码。

实际本机 API 返回新品牌和六款官方商品的新名称。后端测试 109 项通过，1 项 Redis 集成测试跳过。

### 2026-11-28 品牌名称更正

`GET /v1/club`、平台商品展示、新用户默认欢迎语和新支付描述使用「君茂竞技」。读取官方目录时兼容此前使用的品牌名称。

### 2026-11-30 微信内网页支付配置

增加普通商户 JSAPI 的环境变量映射，默认关闭。支付 OAuth 通过五分钟专用浏览器 Cookie 完成跨站返回，并保留数据库原会话的有效性校验。已有状态表继续保存摘要，无数据库迁移。本次准备未启用生产收款。

后端 114 项测试通过，1 项可选 Redis 集成测试跳过。测试覆盖无法携带原登录 Cookie 的授权回调、错浏览器、会话撤销、状态重放，以及已签名和篡改的通知。本机验证关闭渠道拒绝预支付，商户接口尚未联调。

### 2026-12-04 备案后移除 VPN 与 Redis+Nginx+RDS 架构准备

移除 `deploy/vpn/` 与公网 Nginx 中的员工后台 404 隔离段，管理后台统一迁移至同源路径 `/admin/home`；新增 `RedisRateLimiter` 原子固定窗口限流（Redis 不可达时自动熔断 5 秒回退至 MySQL `security_bucket`），调优 RDS HikariCP 连接池与 Tomcat 线程上限；放开 `GET /v1/products` 匿名只读以支持公网首页商品浏览，增加 `CLUB_ICP_BEIAN` 备案号配置并同步 `openapi.json`（移除历史 `/v1/auth/staff/verify`、补充 `/v1/players/events` SSE 定义）。产品版本保持 1.0.1，未正式发布。

### 2026-12-04 公网部署

- 部署号 `20261204-7838805`，使用 `7838805` 的普通 JAR 与 HTTP 模式 H5/后台，宿主机服务为 `norman-club.service`。Nginx 配置替换前保存维护站点副本，切换失败自动恢复该副本。首次部署时的公网主域为 `veteranclub.icu`，`www` 使用同一证书并跳转至该主域。旧 WireGuard 和员工网关已停用并备份配置。
- 沿用原私有 RDS，Flyway V10/V11 已成功登记。首次部署时 Redis、正式短信、微信登录与支付开关和后台任务执行器处于关闭状态。原验收服务已停用。
- 115 项后端测试通过，2 项按条件跳过。公网健康为 UP，匿名商品接口 200，匿名管理接口 401，外站 Origin 403，旧验收登录路径 404。后台真实账号未在本次验证中登录。

### 2026-12-04 公网来源切换至 www

公网 HTTPS 的 H5 路径为 `/`，管理后台路径为 `/home/admin`。这两个页面调用同域名下的 `/api/`，线上 `ALLOWED_ORIGINS` 已切换为 `https://www.veteranclub.icu`。用户和员工的会话 Cookie 仅发送给签发时的主机，原根域名登录的浏览器需在 `www` 重新登录。

网关和 API 已切换。原 Nginx 配置及后端环境文件备份于服务器的 `/etc/norman-club/before-www-VrqyqC/`。临时 API 在切换期间接流，现由 `norman-club.service` 在 `127.0.0.1:8092` 接流。公网健康检查返回 UP，新来源可读取 6 款商品，匿名管理接口返回 401，外站来源返回 403，验收登录接口返回 404。

### 2026-12-04 已验证手机号注册与支付渠道状态

用户网页恢复调用现有手机号注册接口。服务端通过手机号验证码或受信任的本机号码认证建号。未绑定微信的登录尝试引导回到手机号验证。绑定操作同时校验当前会话、本人注册手机验证码和微信授权身份；历史账号沿用原用户主键。

微信支付渠道列表中的 `enabled` 表示此时可以受理新付款。当商户凭据已配置而任务执行器暂停时，新的付款授权和支付尝试返回停用原因；已受理请求的幂等重试和已签名支付通知仍可按原流程处理。原有 JSAPI 实现、手机外部浏览器 H5 与电脑 Native 的接口、验收场景及各自开通状态见[账号与微信收银台设计](../ACCOUNT-CHECKOUT.md)。

同日部署 `20261204-account-entry`，主服务已切回 8092，Nginx 和应用服务运行正常。公网健康状态为 UP，匿名管理接口返回 401，外站来源返回 403，验收登录路径返回 404。该次部署时手机号和微信渠道接口均返回关闭状态，本次沿用 Flyway V11。后端测试 116 项通过、2 项按条件跳过。本次验证未产生真实短信、微信绑定或交易。

### 2026-12-05 号码认证短信赠送签名通道

`SMS_PROVIDER=aliyun-pnvs` 通过阿里云号码认证的 `SendSmsVerifyCode` 发送六位验证码。`ALIYUN_SMS_SIGN` 取当前账号的赠送签名，服务端按请求用途选取登录/注册、改密或验证绑定手机号模板。沿用原有验证码表、用途绑定、有效期、限额与行锁消费机制。专项后端测试 12 项通过，其中包括并发下同一码仅受理一次注册及跨用途拒绝。

生产服务已启用 `SMS_PROVIDER=aliyun-pnvs` 和 `ALIYUN_PHONE_H5_ENABLED=true`，短信采用赠送签名「恒创联众」。生产服务使用的 RAM 身份仅有 `dypns:SendSmsVerifyCode`、`dypns:GetAuthToken`、`dypns:GetPhoneWithToken` 三项权限。公网 `GET /api/v1/auth/phone/channels` 返回 `sms=true`、`h5=true`；通过公网 `POST /api/v1/auth/phone/h5/token` 已验证服务器向阿里云成功申请认证令牌。短信实际送达、运营商真机授权和取号仍待核验。H5 方案在中国移动网络最早于创建后的第二个工作日生效。

其他环境仍可使用短信服务自有签名通道或开发用本地收件箱。[服务端配置](../SERVER.md#短信配置)

公网 `GET /api/v1/auth/wechat/channels` 返回 H5 和小程序两项关闭。

### 2026-12-05 H5 与 Native 微信支付

微信支付 APIv3 普通商户收银台增加 `wechat_h5` 与 `wechat_native`，分别通过 `CLUB_WECHAT_H5_ENABLED`、`CLUB_WECHAT_NATIVE_ENABLED` 控制。两者均使用原订单金额、幂等键和签名通知路径，H5 下单从可信反向代理取得付款人 IP。仅 JSAPI 需要付款 OAuth。线上实单仍需逐渠道核准商户权限、配置公私钥并运行支付任务。

公网部署号为 `20261205-checkout`。共运行 127 项后端测试，125 项通过，2 项按条件跳过。三端微信支付代码已部署，商户配置仍关闭，未做真实收款。公网接口逐项返回三个微信支付渠道的关闭状态，健康为 UP，匿名管理接口返回 401。已在阿里云创建正式域名的 H5 号码认证方案并核对赠送短信签名。

### 2026-12-05 单独启用电脑 Native 扫码的条件

普通商户可用已认证的小程序 AppID 开通 Native。商户平台须显示 Native 已开通，并由商户和应用两侧完成该 AppID 的授权绑定。下单使用商户号与已绑定的 AppID，用户扫码时无需网页 OAuth、付款人 OpenID 或服务号 AppSecret。[微信支付接入准备](https://pay.weixin.qq.com/doc/v3/merchant/4015614538) · [Native 下单](https://pay.weixin.qq.com/doc/v3/merchant/4012791877)

使用公钥模式时，`CLUB_WECHAT_SERIAL` 与 `CLUB_WECHAT_PRIVATE_KEY_PATH` 对应商户 API 证书序列号及配套私钥，用于请求签名。`CLUB_WECHAT_PUBLIC_KEY_ID` 与 `CLUB_WECHAT_PUBLIC_KEY_PATH` 对应商户平台「账户中心 → API 安全 → 微信支付公钥」提供的 ID 及公钥，用于验签。启动校验要求 ID 以 `PUB_KEY_ID_` 开头、后接数字。`CLUB_WECHAT_API_KEY_FILE` 指向存放 32 字节 APIv3 密钥的文件，供通知解密。三个文件使用服务账号可读的绝对路径。[微信支付公钥验签](https://pay.weixin.qq.com/doc/v3/merchant/4013053249)

仅受理 Native 时，配置 `CLUB_WECHAT_NATIVE_ENABLED=true`、`CLUB_WECHAT_ENABLED=false`、`CLUB_WECHAT_H5_ENABLED=false`，填入 `CLUB_WECHAT_MERCHANT_ID` 与 `CLUB_WECHAT_APP_ID`，并将 `CLUB_WECHAT_ORIGIN` 和 `ALLOWED_ORIGINS` 对齐至公网 HTTPS 来源。网页微信登录开关独立配置。应用重启后从渠道列表查看 `wechat_native.enabled`；收款还要求任务执行器就绪。

启用 `JOBS_ENABLED=true` 会执行该库全部到期任务和租约到期的运行中任务。每分钟扫描全部已过期的未付款订单，每小时清理过期登录数据等记录。其他微信渠道的存量交易也可能被查单、关单或由已审核的退款任务发起退款。切换前可在业务库运行以下只读汇总，核对历史队列及订单范围。

```sql
SELECT type, state, COUNT(*) FROM background_task WHERE state IN ('pending', 'running', 'blocked', 'failed') GROUP BY type, state;
SELECT COUNT(*) AS expired_unpaid FROM club_order WHERE status = 'unpaid' AND expires_at <= UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3)) * 1000;
SELECT channel, status, COUNT(*) FROM payment_attempt WHERE status IN ('creating', 'pending', 'unknown') GROUP BY channel, status;
SELECT p.channel, COUNT(*) FROM refund_request r JOIN payment_attempt p ON p.id = r.payment_id WHERE r.status = 'processing' GROUP BY p.channel;
```

使用随机、符合格式且从未下单的商户订单号，向官方接口发起带商户签名的 `GET /v3/pay/transactions/out-trade-no/{out_trade_no}?mchid=...`，可检查连通性及请求鉴权返回，不会产生收款。该接口的入参没有 AppID，也不使用 APIv3 密钥。当前 Java SDK 0.2.17 对非 2xx 应答先抛业务异常；收到 `ORDER_NOT_EXIST` 后仍需独立验证微信响应签名，才能确认所配置公钥能验证该份报文。Native 权限和绑定关系分别核对商户平台，真实收款、通知解密及入账需单独验收。[商户订单号查单](https://pay.weixin.qq.com/doc/v3/merchant/4012791880)

本机支付网关、网页预支付和 OAuth 专项共 15 项通过，包含无服务号密钥的 Native 初始化、本地签名通知解密、公钥 ID 错配拒绝以及非法 ID 的启动拒绝。本次回归只使用临时生成的测试密钥。

### 2026-12-05 身份信息按账号独立填报

移除证件摘要和 Bitmap 查重。不同手机号账号可以各自填报同一身份证。姓名与证件仍加密，判龄、下单资格和本人脱敏读取沿用现有规则。接口加上 `userId` 及可选 `expectedUserId`，用于防止打开表单后切换登录账号时误写。新版同意说明仅适用于新提交。数据库沿用 Flyway V11，新记录的证件摘要留空。历史数据及部署顺序见[数据库手册](DATABASE.md#证件按账号独立填报)。产品继续使用 1.0.1。

Java 21 回归覆盖已有历史证件摘要时同证两新账号并发成功、同账号并发仅成功一次、跨账号读隔离、切换登录账号时无写入、旧版同意拒绝以及注销仅影响本人。

同日滚动部署至公网 `20261205-identity`，备用实例与主实例均完成健康检查，匿名访问身份接口返回 401。Flyway 沿用 V11。隔离的 Java 21 正式构建中 128 项测试通过、2 项按条件跳过，另有 9 项 HTTP 验收测试通过。线上验证未使用真实证件资料。

### 2026-12-05 服务号 JSAPI 与小程序 AppID 的电脑扫码支付

普通商户可为电脑 Native 单独设置 `CLUB_WECHAT_NATIVE_APP_ID`（Spring 配置 `club.wechat.native-app-id`）。留空时沿用原有 `CLUB_WECHAT_APP_ID`。JSAPI 网页 OAuth、付款 OpenID 和下单，以及手机外部浏览器 H5 下单，继续使用共享 AppID。Native 下单使用该渠道配置的 AppID。两个 AppID 均需完成与同一商户号的绑定。

收到签名通知后，服务端根据解密后的交易类型校验该渠道唯一的 AppID，再按商户订单号核对本地支付尝试、渠道、商户号和金额。主动查单按本地支付尝试的渠道判定 AppID。微信返回交易类型时也须与本地渠道一致。未付款查单可以缺少交易类型；成功入账要求交易类型明确。[Native 查单](https://pay.weixin.qq.com/doc/v3/merchant/4012791880) · [Native 支付成功通知](https://pay.weixin.qq.com/doc/v3/merchant/4012791882)

切换服务号时，先部署支持分渠道配置的后端，在共享 AppID 仍为原值时，将 **原 Native 下单 AppID** 填入 `CLUB_WECHAT_NATIVE_APP_ID` 并确认配置生效。再将 `CLUB_WECHAT_APP_ID` 和 JSAPI 对应的服务号密钥一起切到新服务号。若旧共享 AppID 曾受理 JSAPI 或 H5，应先核对这些渠道的未决交易。历史 Native 支付仍根据原渠道和已固定的 AppID 处理。此次只更新代码与配置示例，数据库沿用 Flyway V11。

隔离的 Java 21 构建中，普通后端 131 项测试通过、2 项按条件跳过，HTTP 验收测试 9 项通过。支付网关、网页预支付和 OAuth 的 18 项用例覆盖共享值回退、双 AppID 下单、跨渠道 AppID 拒绝、未付款查单省略交易类型及成功通知解密。

### 2026-12-05 商品管理、个人资料与指定招募

- 管理员通过 `GET /v1/admin/products` 查询平台商品（含下架），通过 `PATCH /v1/admin/products/{id}` 修改名称、说明、价格、护航任务或状态，实际变动写入审计。编辑与创建订单共用商品行锁。下架会停止该商品的新订单和待付订单的新付款尝试。已发起的付款、已付款订单和售后继续按原商品名、价格、任务和数量快照处理。
- `GET/PATCH /v1/account/profile` 按登录账号读取和写入。提交校验 `expectedUserId`，同步账号和成员的昵称。只有已批准且有专项资格的成员可编辑护航者介绍和独立头像。两类头像分别储存，输入限制为方形 JPEG、最长边 256px、原文件 20 KiB，服务端解码后重编码。账号关闭时清除头像与护航简介。
- `GET /v1/catalog/escorts` 按专项资格的游戏与服务类型筛选，详情和公开头像走独立只读路由。响应包含护航者活动所需公开字段。未批准、资格撤销或停用账号不再出现在公开目录。
- `POST /v1/orders` 可携带 `playerId` 与在售平台 `productId` 发起指定招募。创建和新发起付款均复核成员资格、接单开关以及非本人。忙碌成员可收到预约，仍须在有空时接单。已付指定招募进入该成员的定向列表。旧个人商品订单及已发起支付继续按快照查询与售后。
- 头像已纳入 Flyway V12。生产使用普通应用账号，先由 DBA 预建头像表，再部署后端并确认迁移登记，随后发布两端 UI。[数据库手册](DATABASE.md#v12-个人与护航头像)

### 2026-12-05 成年招募及成员搜索

身份接口的 `canOrder` 由已登记证件的成年状态决定，和入驻字段独立。创建订单、初次发起普通微信付款、微信网页支付授权及小程序测试付款均检查该资格。已受理的支付通知、查单和退款仍使用现有订单归属和快照。无需新增数据库迁移。

公开护航目录增加可选的 `query` 参数，最多 100 个字符，按昵称不区分大小写匹配，与游戏和招募类型过滤一并执行。成员资格和接单状态在创建指定订单与发起新付款时由服务端复核。

### 2026-12-05 公网部署 `d7e16fa`

- 备份原 RDS 业务库后预建头像表。生产主服务在 `8092` 接流并登记 Flyway V12，已核验头像表的主键和外键。`8093` 临时只读实例已退出，保留前一发布目录和网关配置副本。[数据库手册](DATABASE.md#v12-个人与护航头像)
- 使用 `20261205-d7e16fa` 的普通 JAR 和 HTTP 构建。公网健康为 UP，匿名商品和成员搜索返回 200，匿名管理及账号资料接口返回 401，外站来源返回 403，验收登录接口返回 404。
- 核验 Native 扫码、短信和本机号码认证仍为启用状态。微信网页登录、JSAPI、外部浏览器 H5 支付和支付宝仍为关闭状态。此次核对限于渠道状态与只读接口，未发起真实交易或短信。

### 2026-12-05 微信小程序原生请求

微信开发者工具可能给原生 `wx.request` 加上跨站 Fetch Metadata。配置 `WECHAT_LOGIN_MINI_APP_ID` 后，服务端识别来自该 AppID 的微信 Referer、原生客户端标记、用户会话范围及无浏览器 Origin 的组合。此通道只识别 Bearer 会话，后台接口、网页 Origin、CORS 和 Cookie CSRF 按原规则校验。AppID 是公开标识，配置此值无需开启微信授权登录或手机号授权。数据库沿用 Flyway V12。

- 发布包 `20261205-mini-domain` 已切换到公网。首次备用实例因发布目录权限不足未能启动，原主实例继续接流量。修正目录和 JAR 权限后完成切换。
- 验收时公网健康为 UP，小程序模拟器重新加载游戏、商品和可选成员。公网同时核验短信渠道可用，匿名会话、资料和实名接口返回 401，外站 Origin 返回 403，Native 扫码渠道已恢复启用。H5 与后台静态页面的校验摘要和切换前一致。此次未发送真实短信、创建订单或付款。

### 2026-12-05 服务号网页授权域名校验文件

- 将微信公众平台下载的原件部署到 `/var/www/junmao-wechat-verification`，生产 Nginx 为该文件单独提供 `www.veteranclub.icu` 根路径。HTTP 和 HTTPS 公网请求均直接返回 200 和 `text/plain`，响应与原件逐字节一致，API 健康为 UP。
- 文件已可供微信校验，公众号后台的网页授权域名保存结果和微信登录联调仍待确认。

### 2026-12-05 服务号网页微信登录与绑定配置上线

- 公网后端滚动启用服务号 H5 微信授权。AppSecret 由生产主机通过 systemd 加密保存并按服务挂载，网页登录与绑定共用服务号配置。部署使用现有 `20261205-mini-domain` JAR 和 Flyway V12。
- 公网验证微信授权入口返回 200，授权地址使用 `snsapi_base`、固定 HTTPS 回调和五分钟一次性状态。浏览器预授权 Cookie 设置 `Secure`、`HttpOnly` 和 `SameSite=Lax`。主实例已恢复接流量，API 健康为 UP，Native 渠道正常。需用微信真机验证平台授权回跳、首次手机号验证绑定和已绑定微信登录。JSAPI 和小程序支付保持待验状态。

### 2026-12-05 小程序金币支付（后端已部署，收款关闭）

- `wechat_virtual` 使用小程序微信身份、现网 OfferID 和 AppKey。服务端按订单人民币分金额及「1 金币＝1 元」核算整金币。发起及确认扣币需要本人小程序 Bearer 会话和新的 `wx.login` 凭据，OpenID 须与账号绑定一致。微信会话密钥只在请求期间用于签名。
- 微信金币余额由 `query_user_balance` 查询。余额不足时为差额生成独立充值单，用 `short_series_coin` 拉起微信充值。订单扣币由用户确认后调用 `currency_pay`。固定业务扣币单号用于重试，服务端确认扣币成功后更新招募订单。
- `GET/POST /v1/payments/wechat-virtual/push` 接收微信安全模式 JSON。校验签名、解密及核对 AppID 后，充值通知可触发现金充值查单。现金充值及现金退款和招募订单的扣币退款分别处理。金币订单支持整单退款，审核通过后由下单用户在小程序完成微信授权，后端通过 `cancel_currency_pay` 将金币退回余额。虚拟收入记为待渠道对账。
- 快到订单期限时暂停扣币重试。扣币仍待确认的订单保留原单号并进入财务核对，防止渠道已扣币的订单被自动关闭。
- 小程序现网渠道默认关闭。生产上线依次完成 V13、安全模式推送、使用现有 AppID 验证真机充值及扣币，以及核对订单和金币退款。[微信虚拟支付运营指南](https://developers.weixin.qq.com/community/minihome/doc/00002cf077cd4810fee42f4b865c01) · [微信虚拟支付技术文档](https://developers.weixin.qq.com/miniprogram/dev/platform-capabilities/business-capabilities/virtual-payment.html)
- Java 21 构建成功，160 项测试通过、2 项按条件跳过。本地覆盖金币签名、充值查单、扣币重试、整单退币限制、加密推送和待对账钱包。公网核对服务健康，JSAPI 和 Native 可用。首次从本地发起的小程序凭据预检返回微信错误码 `40164`。未执行真实资金交易。

### 2026-12-05 公网启用服务号 JSAPI 支付

经营方确认新服务号 AppID 已与商户号关联。公网后端沿用 `20261205-mini-domain` JAR，明确固定原 Native AppID，JSAPI 使用认证服务号 AppID 和已部署的加密凭据。滚动切换后 `wechat` 和 `wechat_native` 返回启用，API 健康为 UP。匿名支付授权返回 401，微信登录和号码认证读接口正常。真机付款、入账及退款待验收。

### 2026-12-05 公网部署 `8070915`

主服务已滚动切换至 `807091524ce79a0d5280f598154cb3b9fce9d021`。15:53:30（上海时间）的部署日志确认 Flyway V13 已登记，小程序金币收款关闭。公网 `/api/actuator/health` 返回 `UP`。备份与建表顺序见[数据库维护手册](DATABASE.md#v13-小程序金币支付)。

公网 `/api/v1/payments/channels` 显示，微信内 JSAPI（`wechat`）和电脑扫码（`wechat_native`）已启用，微信外直连 H5（`wechat_h5`）和小程序金币（`wechat_virtual`）均关闭。本次未执行真实付款、充值、扣币或退款。产品版本保持 **1.0.1，未正式发布**。

同日从生产服务器通过 TLS 调用微信 `stable_token` 接口成功，验证了该出口可使用现有小程序凭据取得令牌。生产应用尚未加载小程序 AppSecret，小程序支付回调与金币收款仍待配置和联调。

### 2026-12-05 小程序安全模式推送应答

充值通知 `xpay_coin_pay_notify` 和现金退款通知 `xpay_refund_notify` 在验签、解密和业务处理成功后返回 HTTP 200、`text/plain` 和正文 `success`。微信安全模式允许使用这个免加密的确认回包。签名错误、消息无效或业务处理失败时返回错误状态。[微信消息推送](https://developers.weixin.qq.com/miniprogram/dev/framework/server-ability/message-push.html) · [微信虚拟支付通知](https://developers.weixin.qq.com/miniprogram/dev/platform-capabilities/business-capabilities/virtual-payment.html)

### 2026-12-05 生产启用小程序登录和虚拟支付回调

16:32（上海时间），公网后端滚动切换至 `2a82dc3`，数据库沿用 Flyway V13。小程序 AppSecret、现网 AppKey 和两项消息推送凭据通过 systemd 加密保存并挂载到应用。小程序微信登录和绑定接口已启用，小程序手机号授权保持关闭。服务号网页授权、JSAPI 和 Native 扫码状态已复核。

微信公众平台供自建服务使用的入口为「开发 → 开发管理 → 消息推送」。当时的推送地址位于 `www`，2026-12-14 已迁至 `https://notify.veteranclub.icu/api/v1/payments/wechat-virtual/push`，使用安全模式和 JSON。公网验证了正确签名的 GET 原样回显、错误签名返回 HTTP 403，以及加密 JSON 非交易通知返回 HTTP 200 和 `success`。微信后台提交结果及真实充值、扣币、退币待验收，生产金币收银仍关闭。配置值保存在项目所有者的私有配置文件中。[腾讯云开发自建回调说明](https://raw.githubusercontent.com/TencentCloudBase/CloudBase-AI-Toolkit/main/config/source/skills/cloudbase-wechat-integration/references/virtual-payment.md)

### 2026-12-05 公网开放小程序金币收银

项目所有者确认微信后台消息推送通过验证。16:41（上海时间），在同一后端构建 `2a82dc3` 上启用金币收银开关。公网按原小程序请求头验证 `wechat_virtual` 已启用，JSAPI、Native 和健康检查正常。匿名开单、扣币和退币请求均返回 HTTP 401，签名 GET 和加密非交易 POST 回调复测通过。

真机充值、扣币及退款仍待验收。需要暂停新收银时关闭 `WECHAT_VIRTUAL_CHECKOUT_ENABLED`，保留虚拟支付服务、回调和后台任务以处理已经发起的交易。此次沿用 Flyway V13，产品版本为 **1.0.1**。

### 2026-12-05 小程序钱包独立金币充值及银行卡核验

- `/v1/wallet/wechat-coins` 下提供 `GET /capability`、`POST /balance`、`GET/POST /recharges` 和 `GET /recharges/{id}`。要求本人小程序 Bearer 会话。查询真实余额及创建充值另需新的微信登录凭据，验证小程序 OpenID 与当前账号绑定一致。充值单使用显式请求号保证同一账号重试得到同一单号及金额。渠道开关沿用生产金币收银能力。
- `W` 单号标识钱包充值，由既有安全模式推送分流。现金充值和退款均向微信查证，确认状态记录于 V14，充值进入微信金币余额。独立充值没有招募订单、订单付款尝试或成员的可提现入账。发生需核对的退款时生成人工核对任务。
- H5 Cookie 会话和小程序 Bearer 会话共用 `GET /v1/wallet/bank/verification` 与 `POST /v1/wallet/bank/verified`。H5 写操作沿用现有来源及 CSRF 校验。确认账号密码、本人资料和用户明确同意后，将姓名、身份证号及银行卡号提交到阿里云 `BankMetaVerify`（`BANK_CARD_3_META`）。开户银行名称由用户选择。匹配后再次核对会话和原资料、加密保存并返回脱敏信息与 `verified`。渠道关闭、错误或不匹配时拒绝保存。
- 旧人工登记入口 `POST /v1/wallet/bank` 已停用。两端新提现统一要求已核验银行卡。历史提现按申请时的卡快照和原审核流程处理，旧请求可按原请求号重放。H5 订单继续走人民币微信支付，金币充值和扣币属于小程序链路。
- 阿里云银行卡核验默认关闭。部署时需开通三要素核验，使用获授 `yundun-cloudauth:BankMetaVerify` 的独立程序身份，配置 `ALIYUN_BANK_VERIFICATION_ENABLED` 和 `ALIYUN_BANK_VERIFICATION_CREDENTIALS_FILE`。后者指向由应用专用的 systemd 凭据文件，按 Java Properties 读取 `access_key_id` 和 `access_key_secret`。真实信息不进入日志或前端。[阿里云银行卡核验](https://help.aliyun.com/zh/id-verification/information-verification/developer-reference/bank-card-verification)

### 2026-12-05 公网启用钱包和银行卡三要素

17:50（上海时间），`20261205-wallet-bank-layout` 切流成功。备份后由临时数据库账号预建 V14/V15，主服务启动时登记两条 Flyway 迁移。阿里云专用 RAM 身份只获授 `yundun-cloudauth:BankMetaVerify`，应用通过 systemd 加密凭据加载，H5 与小程序共用核验能力。

生产发起格式校验探测，阿里云返回业务码 `401`（参数非法），与预期一致。公网健康正常，核验和小程序充值接口未经登录均返回 HTTP 401，原微信 JSAPI、Native、金币渠道及签名回调回显通过回归。真实持卡人核验、提现付款和钱包充值仍待业务验收。产品保持 **1.0.1，未正式发布**。

### 2026-12-05 成员目录、禁止接单和删除用户

- `GET /v1/admin/users` 提供有效普通用户目录，已关闭的账号从目录移除。管理员可通过 `PATCH /v1/admin/players/{id}` 设置 `available:false` 禁止成员再次接单，恢复时设为 `true`。抢单、加入协作以及直接分派沿用服务端的接单资格检查。
- `DELETE /v1/admin/users/{id}` 仅平台管理员可调用，要求工作人员会话、CSRF 和 `confirm:true`。关闭账号，撤销会话并解除登录及绑定身份，清理个人资料，保留历史订单、支付和账务。对还有未完成订单、售后、待确认交易、未结清收入或在途提现的账号拒绝删除。重复提交已删除的账号幂等成功。
- 新下单和用户发起退款与账号关闭按用户行锁协调。先完成的退款会阻止删除，先完成的删除会拦截尚在途的新退款申请。
- 23:58（上海时间），生产后端切换至 `20261205-members-admin-5cc7297`，数据库保持 V15。首次切换碰到只读阶段的删除探针预期错误，自动恢复旧版本。调整探针后重新切换并核验健康、微信 JSAPI/Native、微信推送回显以及删除和绑卡接口的匿名保护。Java 21 测试 178 项通过、2 项跳过，生产未删除用户或发起真实资金交易。

### 2026-12-06 小程序联系微信号及管理员成员详情

- `GET/POST /v1/account/wechat-contact` 要求本人小程序 Bearer 会话和当前 AppID 的真实微信绑定。微信公开账号由用户填写，联系微信号加密存入绑定身份，解绑或删除身份时随记录移除。小程序创建订单从该绑定记录读取联系微信号，未填或请求值与已存值不符时拒绝。H5 的选填联系方式和人民币支付逻辑保持原有流程。
- `GET /v1/admin/users/{id}/details` 仅管理员可调用，返回注册手机号、已保存的联系微信号及银行卡名称、尾号和核验状态。手机号和微信号仅展示于按需读取的弹窗，响应拒绝缓存，资料读取记内部审计。
- 旧 `/v1/admin/audit` 路径留给缓存中的旧后台，仅返回空列表。新后台也不展示概览动态。内部审计继续记录管理操作。
- 成员钱包的管理资格使用当前服务资格，已有真实收入或提现义务的账号沿用服务端资金处理检查。小程序金币接口独立于成员资格。
- 09:06（上海时间），生产服务切换至 `20261206-wechat-contact-df5f7d7`，确认 Flyway V16 成功，无失败迁移。Java 21 测试 181 项通过、2 项跳过。公网核对健康、微信 JSAPI 和 Native 渠道、签名回显及新资料接口的匿名访问限制。本次未发起支付或退款。

### 2026-12-06 小程序绑定时保存联系微信号

- `POST /v1/auth/wechat/mini-program/bind` 支持填写联系微信号并与登录绑定在同一事务保存。旧客户端可以省略微信号。已绑定用户可通过 `GET/POST /v1/account/wechat-contact` 查看和更新联系微信号。
- 首次绑定接受微信手机号授权凭证或注册手机短信验证码，两种凭证只提交一种。微信授权凭证由服务端兑换，并在绑定事务内核对授权手机号与当前账号注册手机号一致。不匹配或授权渠道不可用时可走短信。微信登录使用 OpenID，联系微信号由用户自行填写。
- 管理员成员详情接口新增 `wechatBound`，用于区分当前小程序未绑定和已绑定但未填写联系微信号的账号。

### 2026-12-06 订单列表数据库查询与状态事件流

- 订单列表对本次返回的最多 500 笔订单批量读取成员和时间线。只有含结算记录的列表才再查一批已付款分账。接单大厅复用已读取的成员档案和游戏资格。500 条未结算列表的关联查询从至少 1000 次降到 2 次。按原顺序生成订单、成员和时间线，联系方式仍仅向有权限的对象返回。
- `GET /v1/players/events` 的初次连接需要通过现有用户鉴权。服务端把鉴权结果保存在此次 Servlet 请求内，供 SSE 异步完成时读取。服务保持无状态，后续请求各自鉴权。

### 2026-12-06 运行诊断与容量基线

- 当前应用机为 2 vCPU、4 GiB，JVM 最大堆 768 MiB，systemd 进程内存上限 1400 MiB。应用默认数据库连接池上限 16，Tomcat 线程上限 80。独立 RDS MySQL 8.4 基础版为 2 vCPU、4 GiB，Redis 未启用。
- 过去 24 小时的核对中，未观察到 OOM、数据库连接池等待超时或锁等待超时。应用机五分钟平均 CPU 的 P95 为 5.48%，RDS CPU 峰值 0.85%。Nginx 在 08:49 记录两次状态事件流提前关闭，两次都与 Tomcat 的异步鉴权异常对应。旧代码用相同测试可复现，修复后真实 Tomcat 测试正常结束事件流。
- 2026-10-25 私有验收报告记录 100 个模拟前台访客，每 30 秒访问 3 个接口，65.05 秒内完成 651 次请求，10.01 QPS，P95 为 111.14 ms，零错误。现有小程序还包含每 5 秒的状态回退查询及页面轮询，100 个前台设备的轮询量估计约 26–46 API QPS，另加用户操作。RDS SQL QPS、单 IP 的网关限流和整站业务 API QPS 分开计算。生产最大持续 QPS 尚未经过混合场景压测。
- 本地隔离 H2 搭配新版 JAR，首页四个公开读接口在 240 QPS 档位运行 10 秒，2400 次请求全部成功，P95 为 1.72 ms。该测试未经过公网、RDS、已登录订单及真实支付。
- 09:36（上海时间），新版服务 `20261206-wechat-contact-performance-5b2e176` 已切换公网，Flyway 为 V16。微信手机号授权渠道已启用，短信仍可用。确认服务健康、匿名访问保护及原微信支付渠道和签名回显。Java 21 全量测试 185 项通过、2 项跳过，微信真机授权待实测。

### 2026-12-06 自动处理已审核退款与新增商品

- 审核同意后，金币和普通微信退款均进入服务端退款任务。金币退回原付款微信账户，需满足原单身份、金额与微信会话签名。原付款会话凭据最多保留 24 小时，只加密缓存于当前服务进程，由微信判断实际有效期。凭据缺失、过期或进程重启后，小程序正常恢复时静默补充。通过 `GET/POST /v1/payments/wechat-virtual/refund-session` 检查和恢复，仅接受本人小程序 Bearer 会话。
- 服务端核对金额与原单一致，并在微信确认成功且返回匹配退款单号后入账。渠道结果不明时保留处理中，并写入已有 `VIRTUAL_REFUND_REVIEW` 任务供财务核对。微信明确允许重试时保持原退款单号和参数。该流程与小程序金币充值现金退款独立。[微信代币支付退款](https://developers.weixin.qq.com/miniprogram/dev/server/API/VirtualPayment/api_cancel_currency_pay)
- 管理员可通过 `POST /v1/admin/products` 创建平台商品。游戏和服务类型来自目录，单价按整数分传输，新商品须为整元。护航商品必填任务，组队商品不填写任务。服务端默认下架。同一管理员重试同一保存请求返回同一商品，写入一次新增审计。
- 10:06（上海时间），生产切换至 `20261206-refund-products-630dcb5`，沿用 Flyway V16。Java 21 测试 190 项通过、2 项跳过。公网核对服务与渠道状态、新接口的匿名访问保护及微信签名回显。本次退款验收使用模拟渠道。

### 2026-12-06 一小时自动确认与钱包入账

- 提交服务完成时写入订单事件，并在同一事务创建 `AUTO_CONFIRM_ORDER` 任务，到期时间为提交时间加 1 小时。订单响应在待确认时提供 `autoConfirmAt`。旧待确认订单从已有完成事件恢复，缺少事件的历史订单不自动确认。待审核售后、退款处理中暂停，解冻后按原截止时间恢复。
- 手动和自动确认均锁定订单行，在同一事务更新完成状态、释放占单并记账。统一使用原订单的成员与费率快照。售后冻结及已确认退款仍按原规则调整收益。
- 钱包返回的 `balance` 是 `pending + available`，表示已入账的人民币余额。钱包查询的锁定提现金额和已付款金额有独立字段。小程序金币付款的成员报酬首次记为 `virtualPending`，待渠道对账时不可提现。
- 10:18（上海时间），生产切换至 `20261206-auto-confirm-wallet-7107c45`，沿用 Flyway V16。Java 21 测试 193 项通过、2 项跳过。核对公网健康、支付渠道及 H5 与后台构建资源。

### 2026-12-06 微信虚拟支付到账核验与成员收入解锁

- 订单完成后后台执行 `VIRTUAL_SETTLEMENT`，自动向微信现网查询原付款人可匹配的现金充值单。仅采用微信明确返回结算成功、身份、金额和原充值流水均匹配的记录。可分配额为微信剩余实收扣除渠道费用后的人民币金额。待渠道结算、资金不足或凭证缺失时保留待对账状态并重新核对。[微信虚拟支付现金查单](https://developers.weixin.qq.com/miniprogram/dev/server/API/VirtualPayment/api_query_order)
- 独立任务队列使用数据库租约，未取得足额结算凭证时大约每 30 分钟重查。历史订单缺少同付款身份的本地充值来源时，按付款日前 30 天至当日查询微信普通虚拟支付导出，只提取付款身份完全匹配的充值单号。每笔仍需单独向微信确认结算及净额。原单已在本地登记退款或待复核时不能通过历史导出释放。导出仅在内存处理。[微信下载支付订单](https://developers.weixin.qq.com/miniprogram/dev/server/API/VirtualPayment/api_start_download_order)
- 管理员和财务通过 `GET /v1/admin/wallet/virtual-settlement` 查看只读结算凭证与待对账订单。放款资格由原订单、会员钱包和渠道资金状态决定，凭证必须与原小程序、OfferID 和付款微信身份相符，且充值早于金币扣减。
- 足额且无在途售后时，在同一事务登记整笔订单的资金分配、将已存在的成员收入从 `virtual_pending` 转为 `real`，并记录对账明细。允许同一订单由多笔凭证覆盖，各凭证累计分配不超过实收净额。沿用订单原先默认 24 小时的提现等待期及绑卡、提现审核流程。后续退款冲减已归类收入并保留分配历史。自动对账调用微信现金查单接口，H5 人民币收款和小程序金币余额维持各自的支付链路。
- 10:49（上海时间），公网切换至 `20261206-virtual-settlement-c24286e`，Flyway V17 校验成功。核对公网健康、前端构建资源、微信支付渠道及对账页面鉴权。Java 21 回归 209 项通过、2 项跳过。生产历史现金充值的微信查单验证了待结算分支，待处理订单已进入自动重查队列。足额释放和并发分配在隔离环境验证。

### 2026-12-06 管理后台钱包收益总览

- `GET /v1/admin/wallet/overview?page=1` 仅供管理员和财务读取。每页最多 20 条打手资金明细，汇总金额涵盖所有匹配记录。接口返回金额单位为整数分。
- 平台收益从已完成订单的实际微信收款扣除确认退款和已确认的打手报酬，只统计订单关联的正式支付单。平台收益金额采用扣除支付手续费前的计算口径。模拟记录独立。
- 打手余额汇总人民币未提现及待渠道对账的已记账报酬。提现中和已提现取钱包实际冻结和已付款金额。查询保留有收入记录的历史成员，返回会员标识和展示名。原提现审批、付款及渠道对账接口沿用，数据库结构保持 Flyway V17。
- Java 21 回归 210 项通过、2 项跳过。资金总览集成测试覆盖权限、重复付款、部分退款、待对账收入、提现状态和分页汇总。
- 14:47（上海时间），生产切换至 `20261206-wallet-finance-444a723`，以保护写入的方式切换，Flyway V17 校验通过。核对公网服务健康、支付渠道和收益总览鉴权。

### 2026-12-06 金币订单 T+3 与模拟提现自动验收

- 买家确认或系统到期确认完成时，金币订单以服务端记录的 `finishedAt` 起算 3 天（72 小时）。服务端从订单完成即开始自动对账。实际微信结算核验足额、期限届满且没有售后暂停时，对应报酬才可提现。普通 H5 微信支付订单沿用 `club.wallet-hold-hours` 配置，默认 24 小时。[微信虚拟支付结算说明](https://developers.weixin.qq.com/miniprogram/dev/platform-capabilities/business-capabilities/virtual-payment.html)
- `GET /v1/wallet` 通过 `virtualHoldDays` 返回金币订单的等待规则，`holdHours` 继续表示普通微信支付时长。`virtualHolding` 是 `pending` 中已核验渠道资金但仍待解冻的金币报酬。对账管理接口的 `withdrawableAt` 是最早可提现时间，并受后续结算结果约束。Flyway V18 针对原始收款可追溯的历史金币收入调整最早可提现时间。
- 模拟提现由隔离集成测试通过现有接口自动完成审核、进入付款处理和登记模拟到账，复核重复登记的幂等性。生产提现登记需要实际银行流水和到账确认。
- Java 21 回归 212 项通过、2 项跳过。测试覆盖微信凭证先到、时限先到、恰好满 72 小时、提现冻结和重复登记。21:13（上海时间）公网切换至 `20261206-wallet-t3-cc24452`，服务健康、支付渠道和后台接口鉴权验证通过。

### 2026-12-06 普通微信订单确认后可提现

- 已核验实付的普通微信订单（JSAPI、H5、Native），由买家确认或系统到期确认完成后，报酬立即进入可提现余额。成员提交服务完成后，仍须等待买家确认或一小时自动确认。售后处理中继续暂停提现，发起提现仍须核验绑定银行卡并通过原有金额和身份校验。
- `GET /v1/wallet` 的 `holdHours` 保留兼容字段并返回 0，代替此前的普通支付等待期配置 `club.wallet-hold-hours`。金币订单继续独立执行满 3 天及微信结算核验条件。V19 调整既有正式普通微信收入的最早提现时间。提现审核与实际银行到账登记沿用原流程。
- Java 21 回归 215 项通过、2 项跳过，覆盖买家确认、到期自动确认、售后暂停、银行卡核验和金币订单解冻条件。21:53（上海时间）公网切换至 `20261206-wallet-direct-2659189`，健康、支付渠道及后台鉴权均通过。以只读方式复核既有普通微信收入按确认时间可提现。

### 2026-12-06 微信零钱提现与额度内拆单（已于 2026-12-07 移除）

- `GET /v1/wallet/wechat-withdrawal` 提供出款开关、本人小程序微信绑定、收款授权和分单位限额。`POST /v1/wallet/wechat-withdrawal/authorize` 仅小程序 Bearer 成员可发起原生收款授权，授权通知经服务端验签解密并匹配 AppID、收款人和原单。`POST /v1/wallet/wechat-withdrawal/requests` 接受 H5 或小程序的已授权成员，使用原有可提现金额、密码、幂等请求号和入账分配约束。
- 独立的 `CLUB_WECHAT_TRANSFER_*` 出款配置默认关闭。出款商户、商户已绑定的小程序 AppID、凭据和运营账户额度独立指定。普通微信收款和小程序虚拟支付按自己的入款配置结算。零钱出款须获批「佣金报酬」场景（1005），配好可信 HTTPS 授权通知，并验证实际授权、查单和到账。[微信商家转账接入](https://pay.wechatpay.cn/doc/v3/merchant/4013740645) · [佣金报酬场景](https://pay.wechatpay.cn/doc/v3/merchant/4013774590)
- 财务审核后，任务按北京时间核算单笔限额、收款人累计日限额及本系统的商户累计日限额。默认分别为 200 元、200 元和 5,000 元，调整值须符合微信实际批准的额度。余额超过当日可付额度时余款顺延。每次转账使用持久化的商户单号，状态未知先查原单，累计确认到账后才把整笔申请标为已付款。明确失败时只退回未付款项，已到账部分继续记账。[微信转账额度](https://pay.wechatpay.cn/doc/v3/merchant/4013747667)
- 变更出款商户或 AppID 前应核对尚在处理的原出款单。出款申请保存原商户及收款授权，任务按该身份执行。开发和回归在隔离环境完成，生产开通和真实付款验收单独进行。
- Java 21 回归 225 项通过、2 项按条件跳过。专项覆盖商户凭据隔离、授权通知、实名加密、不同申请共用日限额、部分失败和未知状态按原单查验。账号关闭清除零钱收款授权申请资料，保留已完成的出款关联记录。
- 23:09（上海时间），服务端切换至 `20261206-wallet-cashout-4dbedab`，Flyway V20 登记成功。根据所有者确认的商家转账权限配置专用出款商户，核对了生效的 AppID 和限额、授权通知验签入口、普通微信 JSAPI 与 Native 状态、虚拟支付状态。部署期间无已创建的零钱出款申请，真实授权及到账仍待首笔业务核验。

### 2026-12-07 移除微信零钱提现与商家转账出款

- 所有者决定不通过微信商家转账向成员付报酬、实现平台抽佣，移除 2026-12-06 加入的微信零钱提现。删除了 `GET /v1/wallet/wechat-withdrawal`、`POST /v1/wallet/wechat-withdrawal/authorize`、`POST /v1/wallet/wechat-withdrawal/requests` 和收款授权通知入口，以及商家转账客户端、凭据、网关、出款任务、零钱提现服务和 Mapper。`CLUB_WECHAT_TRANSFER_*` 配置项不再读取，生产环境文件里的对应变量和出款商户凭据可以在部署后移除。`server/openapi.json` 已同步。
- 提现恢复为只走银行卡：申请时保存银行卡快照，按 pending→approved→processing→paid 由财务人工办理。银行卡核验开关不再受零钱出款开关影响。成员抽佣比例、收入记账和金币订单、普通微信订单的解冻规则不变。账号关闭不再处理零钱授权记录。
- 数据库对应 Flyway V21（见数据库手册）。发布时必须先确认生产没有零钱出款单，再执行 V21 DDL，最后部署新版后端。2026-12-07 14:48（上海时间），生产切换至 `20261207-bank-wechat-profile-4c92d17`（drop-in `99-zg-bank-wechat-profile.conf`，已去掉全部 `--club.wechat-transfer.*` 参数，保持 `--club.bank-verification.enabled=true`），Flyway V21 与 V22 登记成功。公网核验健康 UP、微信支付渠道（JSAPI/Native/虚拟支付）、手机号/微信登录渠道、银行卡核验与微信资料接口鉴权均正常。
- 验证：Java 21 回归 221 项通过、2 项按条件跳过，包含 V21 迁移专项测试。前端类型检查和 151 项测试通过。

### 2026-12-07 小程序绑定当前微信改为头像昵称

- `POST /v1/auth/wechat/mini-program/bind` 不再接受 `contactWechat`，改为可选的 `nickname`（1～32 字）和 `avatar`（与个人头像同规则的方形 JPEG data URL，不超过 20 KiB）。昵称加密、头像原样存入当前小程序绑定身份，和绑定在同一事务提交。手机号验证仍二选一：微信手机号授权，或注册手机号的 `bind-wechat` 短信。微信不提供微信号的接口，服务端只通过一次性 code 取得 OpenID。
- `GET/POST /v1/account/wechat-contact` 换成 `GET/POST /v1/account/wechat-profile`，要求本人小程序 Bearer 会话和当前 AppID 的真实绑定。GET 返回 `nickname` 和 `avatar`；POST 接受 `nickname` 和可选的 `avatar`，省略头像时保留原头像。
- 下单（`POST /v1/orders`）不再要求小程序账号先保存联系微信号，也不再改用绑定时保存的号码。小程序和 H5 一样，`contactWechat` 选填，最长 64 字符，加密存入订单联系快照。已有订单的联系快照不变。
- 管理员成员详情新增 `wechatNickname`；`contactWechat` 只用于显示 2026-12-07 前填写的历史微信号。`OrderService` 不再依赖 `WechatLoginService`。
- 数据库对应 Flyway V22（见数据库手册），需要先于新版后端执行。
- 验证：Java 21 回归 221 项通过、2 项按条件跳过。专项覆盖绑定时保存和加密昵称、头像格式校验、未绑定返回 409、H5 会话返回 403、只改昵称时保留头像、小程序不带微信号也能下单。

### 2026-12-07 微信绑定同步平台头像昵称与账号默认微信号（V23）

- 小程序绑定（`POST /v1/auth/wechat/mini-program/bind`）和更新微信资料（`POST /v1/account/wechat-profile`）提交的 `nickname`（1～32 字）和 `avatar`（方形 JPEG）除了写入微信绑定记录，同时在同一事务写入平台账号资料（`club_user.name`、`account_avatar.user_jpeg`，若为入驻护航者则同步 `service_profile.name` 并刷新在线目录缓存）；`wechat-profile` 允许只更新其中一项。
- 微信内 H5 绑定（`POST /v1/auth/wechat/h5/bind`）改为请求 `snsapi_userinfo` 作用域；授权回调（`GET /v1/auth/wechat/h5/callback`）通过微信 `/sns/userinfo` 拉取昵称和头像（仅允许 `thirdwx.qlogo.cn`/`wx.qlogo.cn`，并裁剪缩放为 192px 方形 JPEG），同步写入绑定记录与平台账号资料。拉取失败不阻断绑定。
- 个人资料接口（`GET/PATCH /v1/account/profile`）新增 `defaultWechat`（0～64 字，AES-GCM 加密存于 `club_user.default_wechat_cipher`，空字符串清空；注销账号时清空）。下单接口（`POST /v1/orders`）在未传入 `contactWechat` 字段时自动回落使用用户的 `defaultWechat`。
- 数据库对应 Flyway V23（见数据库手册）。`server/openapi.json` 已同步。
- 验证：Java 21 回归 221 项通过、2 项按条件跳过（含小程序/H5 绑定同步平台头像昵称、默认微信号加密存储与下单默认值/覆盖用例）。2026-12-07 15:42（上海时间），生产切换至 `20261207-wechat-bind-profile-e47ba68`（drop-in `99-zh-wechat-bind-profile.conf`），Flyway V23 登记成功。公网核验健康 UP，支付、登录渠道以及 `/v1/account/profile`、`/v1/account/wechat-profile`、`/v1/wallet/bank/verification` 鉴权均正常。

### 2026-12-07 小程序客服引导接口与打手微信收款码提现（V24）

- **小程序官方客服引导接口**：匿名只读接口 `GET /v1/auth/wechat/customer-service` 与 `GET /v1/auth/wechat/customer-service/qrcode`（按 IP 各限流 30 次/分钟）改为引导至「君茂竞技」微信小程序客服承接页（`pages/flow/index?kind=help`，小程序内通过原生 `open-type="contact"` 打开官方客服会话）。启用 `club.wechat-login.mini-enabled` 且小程序已有线上正式版时，每次请求生成单用户 `miniUrlLink`（`/wxa/generate_urllink`）并缓存小程序码（`/wxa/getwxacodeunlimit`，`scene=help`，缓存 6 小时、负缓存 5 分钟）；小程序未发布正式版前优雅降级返回 `qrCodeAvailable=false`。
- **后台配置打手微信收款二维码与提现到微信**：
  - `GET /v1/admin/users/{id}/details`（仅 `admin`）新增 `isPlayer`、`wechatPayeeQr`、`wechatPayeeQrUpdatedAt`；新增 `POST /v1/admin/users/{id}/wechat-payee-qr`（仅 `admin`），仅允许为已入驻打手上传或移除收款二维码。`PayeeQrImage` 校验 JPG/PNG（原始不超过 44 KiB、宽高 32～960 像素），保持原图长宽比重新编码为无元数据的 RGB JPEG（不超过 48 KiB）存入 `member_wechat_payee_qr`。账号注销或删除时自动清理 `member_wechat_payee_qr`。
  - `GET /v1/wallet` 新增布尔字段 `wechatQrConfigured`（不向用户端下发二维码图片字节，也不提供任何用户端上传/开通接口）。
  - `POST /v1/wallet/withdrawals` 新增可选 `channel`（默认 `bank`，可选 `wechat_qr`）。当 `channel='wechat_qr'` 时无需绑定银行卡，校验该打手已在后台配置收款二维码（未配置返回 409），原子冻结可提现余额并将当前收款码字节快照写入 `withdrawal_wechat_qr`，后续后台更换或移除打手收款码不影响已提交提现单。
  - `POST /v1/admin/withdrawals/{id}/bank`（`admin`/`finance` 验证登录密码并记录审计）在 `channel='wechat_qr'` 时返回该笔提现的 `qrCode` 快照供财务扫码人工转账，转账完成后沿用 `paid` 动作登记唯一微信转账单号。
- 数据库对应 Flyway V24（见数据库手册），`server/openapi.json` 已同步。
- 验证：Java 21 回归 223 项通过、2 项按条件跳过（含 V24 迁移兼容、后台打手收款码长宽比保持重编码、打手无银行卡提现到微信、收款码快照锁定与财务核对结清用例）。2026-12-07 22:28（上海时间），生产在 RDS 手工快照 `3267532123` 完成后切换至 `20261207-wechat-payee-qr-c8e92f1`（drop-in `99-zj-wechat-payee-qr.conf`），Flyway V24 迁移登记成功。公网核验健康 UP、登录与支付渠道、客服接口与管理后台收款码接口鉴权均正常。


### 2026-12-07 管理后台免二次账密/说明、仪表盘待办聚合与提现三态精简（V25）

- **三态提现状态机与免密码/免说明**：
  - `WalletService` 将提现状态机精简为 `pending`（待付款）→ `paid`（已付款）或 `rejected`（已拒绝）；移除 `approve`、`start`、`not-paid` 与用户端 `cancel`（`POST /v1/wallet/withdrawals/{id}/cancel` 返回 409）。
  - 管理员/财务调用 `POST /v1/admin/withdrawals/{id}/bank` 查看银行卡或微信收款码快照、调用 `POST /v1/admin/withdrawals/{id}/paid` 或 `reject` 时，已由后台员工会话 Cookie + CSRF 鉴权并保留审计日志，不再要求请求体提供管理员密码、`note`、`reference` 或 `confirm`。
- **后台其余操作取消必填说明**：
  - `OrderService` 改派（`assign`）与退款审核（`review-refund`）、`CatalogService` 入驻审核不通过（`rejected`）不再强制要求 `reason`/`note`（保留可选透传）。
- **仪表盘待办聚合**：
  - `GET /v1/admin/dashboard` 新增返回 `pendingApplications`（待审入驻申请数）与 `pendingWithdrawals`（待付款提现数），供管理后台轮询刷新全站待办红点气泡。
- 数据库对应 Flyway **V25**（见数据库手册），`server/openapi.json` 已同步。
- 验证：Java 21 回归 226 项通过、2 项按条件跳过（含 V25 状态归并幂等迁移与免密免说明三态提现用例）。2026-12-08 09:57（上海时间），生产在 RDS 手工快照 `3268163499` 完成后切换至 `20261208-admin-withdrawals-323e4a6`（drop-in `99-zk-admin-withdrawals.conf`），Flyway V25 迁移登记成功（耗时 0.056s），公网健康检查与接口鉴权均正常。


### 2026-12-08 管理后台只读访客角色 `viewer`（V26）

- `StaffService` 与数据库 `ck_staff_role` 约束新增 `viewer` 角色。
- `viewer` 仅允许调用管理后台只读查询接口（`GET /v1/admin/dashboard`、`GET /v1/orders?scope=all`、`GET /v1/admin/products`、`GET /v1/admin/users`、`GET /v1/applications`、`GET /v1/admin/wallet/overview`、`GET /v1/admin/wallet/virtual-settlement`、`GET /v1/admin/withdrawals`）；所有写操作及敏感详情接口（`GET /v1/admin/users/{id}/details`、`POST /v1/admin/withdrawals/{id}/bank`、提现付款/拒绝、派单/退款/入驻审核/商品与成员修改/员工管理等）均返回 `403`。
- 数据库对应 Flyway **V26**。2026-12-08 14:40（上海时间），生产在 RDS 手工快照 `3268405029` 完成后切换至 `20261208-viewer-role-1ee3acf`（drop-in `99-zl-viewer-role.conf`），Flyway V26 迁移登记成功（耗时 0.090s），Java 21 回归 227 项通过、2 项按条件跳过，线上只读账号浏览接口（200）与写操作拒绝（403）核验通过。


### 2026-12-09 微信虚拟支付结算核验通过即解冻可提现（V27）

- 移除虚拟支付订单确认完成后的额外 `72 小时（T+3）` 平台冻结期：
  - `WalletService.credit` 将虚拟支付收入的 `release_at` 直接设为 `order.finishedAt`（此前为 `finishedAt + 3 天`），收入在微信结算核验通过前仍停留在 `fund_mode='virtual_pending'`（不可提现）。
  - `WalletMapper.releaseVirtualIncome` 在微信虚拟支付接口确认结算（`status=4, sett_state=2`）并将 `fund_mode` 切换为 `'real'` 时，同步将 `release_at` 收敛至 `LEAST(release_at, now)`，使报酬**对账通过后立即变为可提现（`available`）**。
- 数据库对应 Flyway **V27**（[`V27__Release_verified_virtual_income.sql`](../../server/src/main/resources/db/migration/V27__Release_verified_virtual_income.sql)），同步清理既有虚拟支付记录的额外 3 天延后时间。
- 验证与部署：Java 21 回归 227 项通过、2 项按条件跳过，前端 155 项单测与两端类型检查通过。2026-12-09 15:50（上海时间），生产在 RDS 手工快照 `3269757250` 完成后切换至 `20261209-virtual-instant-225e656`（drop-in `99-zm-virtual-instant.conf`），Flyway V27 迁移登记成功（耗时 0.068s），Nginx 静态资源同步切换并通过公网 SHA-256 与 `/api/v1/admin/wallet/virtual-settlement` 核验（返回 `holdHours=0`、`virtualHoldDays=0`）。产品版本仍为 **1.0.1，未正式发布**。


### 2026-12-14 入驻资料、语音和订单状态（1.0.1 开发版，V28）

- `MemberEnrollmentService` 在首次申请事务内锁定服务档案，校验 1～32 字的入驻昵称和 11 位手机号。数据库唯一键处理并发同名，冲突返回 409“入驻昵称已被占用”。已有资料禁止通过后续申请改写。个人资料、微信资料同步只更新用户名称，已入驻的服务名称保持不变。
- 收款码沿用 `PayeeQrImage` 校验和 `WalletMapper.replacePayeeQr`。申请时省略 `qrCode` 沿用旧值。本人查询只返回配置状态。管理员详情保留查看图片的权限，同时返回入驻昵称、手机号及两种头像。公开成员接口不返回入驻手机号和收款码。
- `PATCH /v1/account/profile` 的 `escort.voicePcm` 接受 Base64 编码的 16 kHz、16 位小端单声道 PCM，最多 480000 字节。缺省保留，空串删除。服务器生成 WAV。列表、详情与本人资料只返回 `voiceUrl,voiceDurationMs`。Nginx 仅为该资料路径放宽请求体限制。小程序沿用 POST 覆盖 PATCH。
- 游戏ID 使用独立密文，接单大厅不返回。退回大厅写入事件、清理负责人、协作成员和指定关系、释放忙碌占位并刷新订单池。版本不符拒绝操作。组队取消服务中倒计时和验收快进接口，确认与到期结单继续使用原事务和一小时自动确认任务。结算、提现及抽佣算法保持原有规则。
- 普通服务端测试 228 项通过，未配置测试 Redis 端口的 2 项集成测试跳过，内部验收测试 9 项通过。覆盖 V28 存量迁移、语音长度和 Range 读取、入驻身份锁定、收款码访问边界、退回大厅后的隐私和占用释放。测试使用隔离环境。
- 16:03（上海时间），生产切换至 `20261214-enrollment-94302c6`，使用 `99-zn-enrollment.conf` 和 Java 21 常规构建。Flyway V28 和档案回填检查通过后，Nginx 仅将资料接口 `/api/v1/account/profile` 的请求体上限放宽至 768 KiB，通用上限仍为 64 KiB。旧程序及切换前的配置已保留。
- 服务健康状态为 UP。公网目录正常，未登录访问入驻资料和后台商品接口均返回 401。登录与支付渠道响应和切换前一致。本次未发起真实交易。

### 2026-12-14 同时接取多单与收款码权限（1.0.1 开发基线，V29）

- `accept`、`grab`、后台派单、改派和添加副手均允许同一成员同时参与不同订单。平台可接单人数按资格与接单开关统计。成员参与多单时，列表仍返回一个 `busy` 标记。退回大厅、移除副手、退款或完成时只清理对应参与关系。
- 申请接口拒绝夹带收款码。钱包沿用 `POST /v1/account/enrollment/qr`，校验本人、有效账号、已通过考核和接单资格。管理员代维护也需目标具备资格。钱包只返回 `wechatQrConfigured`，历史提现的收款快照不变。
- `GET /v1/admin/users/{id}/details` 的 `isPlayer` 以资格为准，符合条件时提供公开的 `voiceUrl` 和 `voiceDurationMs`。仅管理员能查成员详情。接口说明同步至 [OpenAPI](../../server/openapi.json)。
- 本地使用 H2 MySQL 兼容模式和临时 Redis 运行 Maven clean verify，232 项全部通过。覆盖同成员并发接单、同单竞争、自动抢单、已接单成员改派和协作、单独释放、收款码越权与语音信息。内部验收 9 项通过，GitHub Actions 的 MySQL 8.4 集成测试通过。
- 17:56（上海时间），生产服务切换至 `20261214-multi-order-de5545c`。使用 Java 21 常规包和 `99-zo-multi-order.conf`，沿用原有启动参数。V29 执行成功，旧版程序与配置已保留。服务重启期间短暂出现 HTTP 502，启动后内网与公网健康检查均为 UP。
- 公网 10 项检查通过。俱乐部、商品和成员目录可用，手机登录、微信登录及支付渠道与切换前一致。未登录访问入驻资料、成员钱包和后台商品均返回 401。未在生产创建订单或扣款。

## 首页广告微信 Native 支付核对记录

2027-01-01 · 产品 1.1.18 · V53 已部署。范围为普通直连商户的 Native 预支付、查询、关单、支付与退款通知、全额原路退款。沿用项目既有 APIv3 微信支付公钥模式。下表仅记录本地代码和测试结果，未验收商户生产环境。

### APIv3 安全实测

本轮不调用真实商户接口，不开放临时公网通知地址，不使用真实资金。以下均为未测项，后续须经授权，在独立测试程序中复用项目 SDK 配置执行。没有真实 HTTP 状态、渠道错误码或响应时间记录。

| 项目 | 结果与复核入口 |
|---|---|
| 请求签名与安全回显 | 未测。通过 `WechatGateway.java:32` 的 SDK 配置发起授权的安全回显，核对状态、错误码和回显 |
| 正常应答验签 | 未测。对同一真实应答使用 SDK 验签，核对原文 |
| 篡改应答验签 | 未测。只在隔离程序中修改应答副本，确认 SDK 拒绝 |
| 敏感字段加密及回显解密 | 未测。`WechatGateway.java:32` 的广告调用不涉及上送个人敏感字段。独立核对真实回显解密结果 |
| 真实回调接收、验签解密、正常应答 | 未测。复用 `WechatGateway.java:69`，核验原文与解密结果，测量回调状态和延迟。业务通知入口见 `PaymentController.java:75`，不向其投递安全回显事件 |
| 篡改回调拒绝与失败应答 | 未测。在隔离程序中只使用真实通知的副本，确认错误签名时拒绝且不执行入账 |

### 本地核对

按微信支付普通商户 Native 支付开发指引、相关下单和退款接口、接入质量检查清单及开发集成接入用例逐项核对。序号为 Native 用例在本地资料中的顺序。源码行号以本次开发树为准，服务端目录为 `server/src/main/java/cn/normanclub` 下的 `payment`、`business` 和 `jobs`。未完成真实环境验证，不能据此宣布生产接入验收通过。

| 用例 | 结论 | 证据与后续核对 |
|---|---|---|
| 1–6、11、18–20、31、40–41 | 本地代码核对通过 | 复用官方 Java SDK 和服务端配置。签名、公钥验签、通知解密、商户及应用校验见 `WechatGateway.java:32–38,69–138`。Native 请求不传付款人标识，商户号用字符串。`WechatConfig.java:27–38` 在启动时校验配置。没有跳过签名探测的特例 |
| 7、24–25 | 不适用 | 广告单不提交敏感个人字段，Native 展示 `code_url`，不调起 JSAPI 或使用 `prepay_id`。Native AppID 仍在下单和回执校验中绑定 |
| 8–10、12–14、16、23、26–28、30、32 | 本地测试通过 | `HomeAdService.java:102–149` 计算整数分金额、校验版本和请求键、锁定排期。`WechatWebPrepay.java:91–109` 设置期限。`HomeAdPayments.java:70–139` 在收到已验证结果后才送审，保留原交易号，缺通知主动查询，过期先查后关。`ClubAdCheckout.vue` 提交防重，前端只轮询后端 |
| 33–34、36 | 本地测试通过 | `WechatGateway.java:140–168` 按固定退款单号先查再申请。`HomeAdPayments.java:140–175` 持久化退款进度、核验身份金额和重复通知。仅退款成功结果触发已退款 |
| 15 | 存在问题 | `WechatGateway.java:33–37` 使用 SDK 默认网络超时，`HomeAdPayments.java:116–124` 延长重试间隔至最多 30 分钟，持续渠道故障没有最终次数上限。应增加连续失败告警、人工接管和待核验恢复机制，保留原单并防止重复退款 |
| 17 | 未验证 | `WechatGateway.java:33–37` 未见微信 API 主备切换和回切演练。应核查出站客户端或网关的故障转移配置并演练。三个业务域名的入站通知地址不能证明出站切换 |
| 21 | 存在问题 | `HomeAdPayments.java:116–121` 仅记录广告单号、状态和异常类型。应在 SDK 出站层补记成功及失败应答的 Request-ID，关联广告单号，排除支付链接、密钥和原始通知 |
| 22、29、37 | 未验证 | `WechatWebPrepay.java:97` 与 `WechatGateway.java:156` 已设置通知地址，`PaymentController.java:75` 在业务处理完成后应答。需逐域测试微信通知可达性与 5 秒应答，验证丢失通知时查单收敛 |
| 35 | 存在问题 | `WechatGateway.java:164` 对关闭和异常退款标记需核对，`HomeAdPayments.java:164` 停止自动重提。异常退款需运营在微信商户平台核查原单，未接自动异常退款。未经进一步授权不得改走其他收款路径 |
| 38–39 | 存在问题 | `HomeAdRunner.java:27` 仅逐笔核对支付和退款状态，未接日账单下载和差异核对。若启用账单对账，需申请账单、校验文件摘要并逐单核对广告支付和退款，异常留单追踪 |

本地样例见 `WechatWebPrepayTest.java:101`、`WechatGatewayTest.java:73,164` 和 `ServerIntegrationTest.java:1575–1799`。已覆盖 SDK 本地签名通知、错误商户与过期时间、并发预订、金额篡改、迟到支付、重复通知、审核超时、退款重试和跨日期计费。实际微信扫码、扣款、银行到账、真实公网回调和故障演练均未执行。
