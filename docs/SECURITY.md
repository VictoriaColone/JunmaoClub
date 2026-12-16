# 服务端安全实现与运行约定

以下约定针对普通正式发布包。另有独立的[内部验收包](ACCEPTANCE.md)，其测试身份、模拟付款及时间快进入口只在 `-Pacceptance` 构建时编译；普通 JAR 不包含这些类。验收包要求开发模式、独立数据库、本机监听与受限 SSH 访问，禁止直接开放公网。

## 注入与越权

- MyBatis SQL 使用 `#{...}` 参数绑定。SQL 语句、排序和表名都来自固定代码，不接受请求中传来的 SQL 片段；搜索的 `%`、`_` 与转义符按字面量处理。
- 请求体只允许白名单字段，校验字符串、整数、金额、数组长度、游戏、状态和布尔类型；不能提交 `role`、`earnings`、`commissionBps` 绕过服务端计算。
- 页面使用 Vue 文本转义，不把服务介绍或备注作为 HTML 执行。CSV 导出对公式起始字符与前导空白做保护。
- 接单状态由平台管理，用户端只有只读展示；旧 `POST /v1/player/availability` 始终拒绝用户修改。平台管理员通过成员管理设置启用标志，订单占单/释放自动决定实时状态。
- 所有订单读写检查所有者、受邀成员、参与者或员工角色。审核、派单、退款、管理员动作各自检查权限；隐藏按钮不作为权限依据。
- 真实服务器不存在演示登录、模拟支付成功、重置数据和模拟走满时长接口。

2026-12-15 对 1.0.1 开发基线补充了 MyBatis 自动检查。集成测试遍历注册的 Mapper 及映射语句，检查预编译模式，拦截注解 SQL 的原文插值和新增动态 SQL 提供器。订单和成员搜索沿用绑定值及 LIKE 转义。迁移脚本与业务请求分开审查。后续如引入 XML Mapper 或新的数据访问方式，需补充相应的检查。参考 [OWASP 参数化查询建议](https://cheatsheetseries.owasp.org/cheatsheets/SQL_Injection_Prevention_Cheat_Sheet.html)。

## 认证与会话

- 用户验证码六位随机数、五分钟有效、最多五次错误、单次使用。库中保存 HMAC，不保存明文验证码。
- 员工密码 BCrypt cost=12，长度至少 8 位并包含字母和数字，最多 72 UTF-8 字节。当前管理账号使用密码登录，未配置公开注册或免密员工入口。
- 会话为随机 256 位不透明 token，数据库只保存哈希。H5 的用户／员工各自使用 HttpOnly、Secure、SameSite=Strict Cookie；修改请求必须提供和会话匹配的 CSRF token。登录等匿名接口另有 Origin 白名单和 JSON Content-Type 保护。
- 小程序使用独立的用户 Bearer，会话保存在小程序本地；员工不提供 Bearer 登录。H5 HTTP 模式不将认证 token 写入 LocalStorage。
- 管理员初始化哈希从私有部署文件读取，不在公开代码、前端或审计日志中保存。旧验收管理员、客服、财务账号被停用并撤销会话，验收登录接口拒绝所有员工角色。
- 用户会话七天；员工最长八小时、30 分钟无活动失效。退出或账号停用立即撤销；没有不可撤销的长效 JWT。
- 手机号 AES-256-GCM 加密，HMAC 索引，员工用户目录仅返回脱敏手机号。加密与 HMAC 使用不同密钥。

密码存储选择遵循 [Spring Security 密码存储说明](https://docs.spring.io/spring-security/reference/features/authentication/password-storage.html)；CSRF 机制依据 [Spring Security CSRF 说明](https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html)，此项目在自定义数据库会话过滤器中实现 cookie / bearer 两类请求的区别。

## 防刷与 IP 封禁

| 项目 | 当前默认 |
|---|---|
| 单手机号发送间隔 | 60 秒 |
| 单手机号发送上限 | 每小时 5 次、每天 10 次 |
| 单 IP 短信发送 | 每小时 30 次 |
| 全站短信预算上限 | 每天 200 条，可通过环境调整 |
| 单 IP 验证码 校验 | 每分钟 30 次 |
| 员工密码登录 | 单 IP 每分钟 20 次；单账号每五分钟 10 次 |
| 失败自动封禁 | 单 IP 15 分钟内超过 20 次失败，封禁 30 分钟 |
| API 请求 | 单 IP 每分钟 1200 次，单账号每分钟 300 次 |
| 请求体 | 通常最大 64 KiB，个人资料写入最大 768 KiB，包含无 Content-Length 的流式请求 |

现网未启用 Redis。应用限流计数与封禁保存在 MySQL，事务内更新，不因进程重启清空。封禁和失败次数不会随失败的业务事务回滚。普通流量达到频率上限返回 429，不直接永久封 IP，降低共享网络误伤。

`X-Forwarded-For` 始终忽略。只有 TCP 对端匹配配置中明确的代理 IP，才使用代理覆盖的 `X-Real-IP`。IP 仅接受字面地址，不允许主机名解析。源站限流不能替代云端大流量清洗。

### 2026-12-15 公网网关

Nginx 在应用限流前按来源 IP 控制请求。各业务入口分别允许持续 20 次/秒，突发 40 次。认证路径另按主机和 IP 限制为 2 次/秒，突发 10 次。业务写请求跨入口共用 5 次/秒、突发 15 次的额度。签名通知单独允许 30 次/秒、突发 100 次。单 IP 同时处理上限 64，其中状态事件流上限 24。超限返回 429。以上为规则配置，不代表实测服务器容量。

SSH 独立使用 `junmao-ssh-rate.service`，按 IPv4 或 IPv6 来源限制新连接，每分钟 12 次，突发额度 12 次。保留已有连接、回环和云命令通道。规则只维护 `inet junmao_ssh` 表。用 `nft list table inet junmao_ssh` 查看计数，用 `systemctl disable --now junmao-ssh-rate.service` 单独撤回限速。

2026-12-15 已将 `deploy/public/00-junmao-ssh-auth.conf` 安装到生产机 `/etc/ssh/sshd_config.d/`。关闭所有账号的 SSH 密码和键盘交互认证，保留密钥登录、原有受限命令及 PAM 会话。全局与首个 `Match all` 同时约束认证方式，覆盖后续旧账号的条件配置。Workbench 使用一键连接，备用运维通道为阿里云轻量服务器云助手。系统本地口令及业务登录保持原样。

后续调整 SSH 策略时先确认云助手和现有免密会话均可用。备份配置，在副本上执行 `sshd -t` 和 `sshd -T -C`，按账号核对实际生效值。设置限时回滚后平滑重载，保留原连接，再用独立客户端建立新会话。核对公钥登录日志、管理权限和云助手后撤销回滚。本次原配置备份位于生产机 `/opt/junmao-production/ops-20261215-ssh-pdfsyuwa/original/`，仅管理员可读。

公网仅在 HTTPS 提供业务接口。HTTP 页面只重定向 GET 和 HEAD，移除查询参数，API 在 HTTP 入口直接拒绝。客户端仍须在发送数据前使用 HTTPS。HSTS 仅覆盖已访问主机。响应采用严格来源策略，限制页面嵌套和对象加载。接口返回 `private, no-store`，关闭代理缓存、响应压缩和代理响应临时文件。访问日志不含查询串、请求体或认证头，错误日志级别为 crit。生产 Nginx 与 Java 在同一台主机上经回环 HTTP 通信。Java 到 RDS 使用内网 TLS 和 `VERIFY_IDENTITY`。不要将回环明文配置直接移到跨主机环境。

2026-12-15 复核了 RDS MySQL 8.4 的内网地址和访问白名单。实例已强制加密。当前证书到期日为 2027-10-25，[实例 SSL 配置接口](https://www.alibabacloud.com/help/zh/rds/developer-reference/api-rds-2014-08-15-describedbinstancessl) 同时返回 `RequireUpdate=Yes`。按[阿里云证书更新说明](https://help.aliyun.com/zh/rds/apsaradb-rds-for-mysql/configure-a-cloud-certificate-to-enable-ssl-encryption/)，此版本更新证书会重启实例。本轮保留现有证书。维护窗口内先核对信任链和备份，更新后重新建立连接，确认主机名校验、应用健康和订单读取正常。

### 源站 WAF 维护

生产采用 Nginx 动态模块、ModSecurity 3.0.18、连接模块 1.0.5 和 [OWASP CRS 4.25.2 LTS](https://coreruleset.org/20260321/announcing-crs-v4-25-lts/) 的入站规则。规则包按 [CRS 官方签名指引](https://coreruleset.org/docs/1-getting-started/1-1-crs-installation/) 核验。动态模块和独立运行库位于 `/etc/nginx/junmao-waf/`。Nginx 版本或 ABI 变化前应按目标版本重新编译验证。不要同时加载系统发行版的旧连接模块。

- 版本化的构建材料、校验摘要、配置备份和切换记录在生产机 `/opt/junmao-production/ops-20261215-defence/`。规则文件为 `deploy/public/junmao-waf.conf`。升级规则时同步核对配置版本、例外字段及 JSON 解析兼容性。
- 仅业务 API 启用入站检查。口令和已在应用内校验的图片、语音数据字段不参与通用攻击特征匹配。小程序资料更新在指定方法、路径、客户端标记及 PATCH 值都匹配时放行对应请求头。响应体检查、原始审计和调试日志关闭。微信支付与虚拟支付的精确通知路径保持原有方法检查、频控和应用验签。
- `python3 deploy/public/verify_waf.py` 仅使用本机临时端口、临时证书和模拟上游。它用独立测试规则确认 JSON 拦截、正常资料上传、登录、订单、通知、回源身份和限流。测试规则不写入线上配置。切换时保留原站点、主配置和模块，执行 `nginx -t` 后平滑重载，按 [部署说明](SERVER.md) 同时回归生产机回环和公网。回滚时还原上一套匹配的配置、模块和静态资源。

### 2026-12-15 ESA 免费版与回源验证

已为 `veteranclub.icu` 开通阿里云 [ESA 免费版](https://help.aliyun.com/zh/edge-security-acceleration/esa/product-overview/free-plan)，使用 CNAME 接入方式并通过 `_esaauth` TXT 校验。购买金额为 0 元，未开启自动续费。本期到 2027-01-16 00:00（上海时间）。免费版没有性能或可用性承诺。该记录不改变网站流量去向。

本次使用未加入公共解析的专用测试主机名和临时证书。两处真实 ESA 节点经 HTTPS 访问只返回测试值的虚拟主机，独立校验源站证书和客户端证书。验证了响应不缓存、客户端地址标头覆盖、无客户端证书拒绝、业务路径 404 和边缘 HTTP 跳转。临时主机、规则及证书已删除，站点保留托管的 `Ali-Real-Client-IP` 覆盖设置。业务主机均未切流，生产源站仍允许直连。

#### 按 H5 主机启用双向 TLS 的条件

1. 先确认该根域名的套餐、证书、备案和实际流量要求。免费套餐不含[源站防护 IP 白名单](https://help.aliyun.com/zh/edge-security-acceleration/esa/user-guide/origin-protection)。以下使用[回源双向校验](https://help.aliyun.com/zh/edge-security-acceleration/esa/user-guide/back-to-source-protocols-and-ports)，仅限制指定主机的 HTTPS 请求。共享地址仍可被其他直连业务暴露，不能隔离主机故障或抵挡直接打到 IP 的流量。
2. 为每个域名单独签发回源客户端证书，专属 CA 只签这个主机的回源身份。将客户端证书与对应主机绑定，源站仅放 CA 公钥证书 `/etc/nginx/junmao-esa/<完整主机名>.client-ca.pem`。不要使用站点共享根证书。轮换时先加入新 CA，再更换客户端证书，确认旧 CA 已不再使用后移除。
3. 边缘对外部署受信任的证书。仅 HTTPS 回源，开启源站证书校验和双向校验，显式设置同名 Host 和 SNI。强制在边缘处置 HTTP，禁止明文 API，首页跳转丢弃参数。托管转换必须覆盖 `Ali-Real-Client-IP`。不缓存动态内容，不跟随授权跳转，校验证书续期、微信文件、事件流和上传。
4. 获准切流后先测试对应节点，再单独更换该域名解析。直连缓存消退后在完整渲染命令加 `--esa-mtls-host <完整主机名>`。只允许原用户站和已切为 `site` 的独立站。保持其他域名配置。先执行 `nginx -t`，再平滑重载。此时无证书的回环请求也应被拒绝，正常访问须从边缘检查。确认没有跨站读取、真实地址可用和各渠道通知正常。回退时先移除该主机的证书限制，再恢复原解析。

#### 有回源 IP 列表时的备选方案

以下参数与同一主机的双向 TLS 模式互斥。当前免费站点不使用此方案。

1. 边缘到源站使用 HTTPS，校验证书，保留原域名的 Host 和 SNI。仅缓存公开静态资源。对 API、通知、事件流、授权跳转、带会话或返回 Cookie 的响应禁用边缘缓存。保留证书及公众号文件校验路径。验证事件流、上传上限和签名通知原始请求。
2. 按[阿里云源站防护](https://help.aliyun.com/zh/edge-security-acceleration/esa/user-guide/origin-protection)获取本站当前回源 IP。开启[客户端地址标头](https://help.aliyun.com/zh/edge-security-acceleration/esa/user-guide/managed-conversion)，让边缘覆盖 `Ali-Real-Client-IP` 和自定义 `X-Junmao-Origin`。服务端将高熵随机值保存为仅 root 可读的 `/etc/nginx/junmao-esa/token.map`，一行包含随机值及映射结果 `1`，末尾加分号。密钥不写进仓库、日志或命令历史。
3. 先验证边缘可用，再按主机切换解析。待原 TTL 和缓存流量消退后，在原渲染命令上追加 `--esa-host` 指定已切流的主机，可重复使用。通过 `--esa-networks` 指定每行一个公网 CIDR 的文件。网关同时验证套接字对端 IP 和回源凭证，仅信任来自白名单节点的客户端地址。保留回环检查通道。未迁移的同机入口继续直连，不能提前将整台主机的 443 端口收窄至边缘节点。
4. 变更节点列表时先放行新旧列表的并集，边缘切换完成后再删除旧网段。回退时先撤回对应主机的回源限制，再还原直连 DNS。

## 交易一致性

- 新建订单使用请求幂等键与用户行锁；相同键不同内容拒绝。
- 同单接取锁订单行；成员占单由 `busy_slot.player_id` 主键保障。
- 报酬 `(order_id,player_id)`、支付请求 `(user_id,request_key)`、通知事件、后台任务类型／业务 ID 均有数据库唯一约束。
- 支付、退款、内部记账、实际转账分别保存状态。未配置渠道返回 503，未知结果先查单，不能假定成功。
- 所有金额为整数分，服务端计算价格和 20% 服务费，协作尾差逐人补一分。订单保留价格与费率快照。

## 部署与密钥

默认 API 绑定回环地址；容器部署通过私有网络访问，不公开 MySQL 和 Java 端口。生产强制 HTTPS 来源、Secure Cookie，禁止本地短信收件箱。应用和数据库设置内存、连接数、SQL 超时、HTTP 超时及日志轮转。

`.local/`、数据库文件、日志、真实 `.env`、私钥和证书都被 Git 忽略。`*.env.example` 只有占位符。不要将本机联调账号或短信收件箱复制到生产环境。生产密钥应从 RAM 角色或部署系统注入；不要在 URL、异常、审计中记录密码或验证码。更换加密／HMAC 密钥需要显式迁移，不能直接覆盖已有密钥。

这是一组已实现并测试的基础防护，不能替代线上渗透测试、依赖维护、备份恢复与运行监控；不承诺不存在所有攻击面。
