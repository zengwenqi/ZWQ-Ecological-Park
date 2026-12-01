# AgentHub 统一身份服务（agenthub-sso）

独立部署的轻量 OIDC 提供方：别的站点不再各自收密码，只按标准协议换身份。
**不依赖 agent、blog 或任何业务服务的代码与数据库。**

## 定位

- 独立进程、独立库 `agenthub_sso`、独立 Redis 键空间 `agenthub:sso:*`
- 只做一件事：授权码 + PKCE、SSO 会话、id_token
- 不做多租户、组织树、SAML/LDAP（按《身份契约》的范围）

## 快速开始

```bash
# 后端
cd projects/sso/backend
mvn -o package -DskipTests
java -jar target/agenthub-sso-0.1.0.jar      # 默认 8070

# 前端（身份中心控制台，构建产物直接进入后端 static/，生产单进程即可）
cd projects/sso/web
npm install
npm run dev      # 开发模式，8071，/api 代理到 8070
npm run build    # 构建进 ../backend/src/main/resources/static
```

首次启动会自动建库建表、写入管理员（`admin / Admin@12345`，可用环境变量覆盖）。

| 环境变量 | 默认值 | 说明 |
| --- | --- | --- |
| `SSO_PORT` | `8070` | 服务端口 |
| `SSO_ISSUER` | `http://localhost:8070` | 对外地址，必须与实际访问地址一致 |
| `SSO_ADMIN_USERNAME` / `SSO_ADMIN_PASSWORD` | `admin` / `Admin@12345` | 首个管理员 |
| `SSO_SIGNING_KEY` | 空 | PKCS#8 Base64；留空则生成并写入 Redis |
| `SSO_BLOG_SECRET` / `SSO_AGENT_SECRET` / `SSO_PORTAL_SECRET` | 见 yml | 三个接入方的 client secret |
| `SSO_REGISTER_ENABLED` | `true` | 是否开放自助注册 |
| `SSO_REGISTER_EXPOSE_CODE` | `true` | 未配 SMTP 时验证码直接回显（本地用） |

## 身份中心前端（projects/sso/web）

Vue 3 + Vite + TS，深色极光视觉。页面与 `/api`、`/oidc` 同源，Cookie 无需跨域配置。

| 路由 | 用途 |
| --- | --- |
| `/` | 身份中心首页：会话卡片、已接入站点、接入原理 |
| `/authorize?request_id=` | 授权确认页：未登录先登录，已登录确认范围，确认后跳回三方 |
| `/login` | 直接登录（支持 `redirect` 回跳） |
| `/register` | 自助注册：邮箱验证码 + 密码强度（`request_id` 透传，注册完继续授权） |
| `/account` | 账号中心：资料、改密（踢其他设备）、授权应用撤销、登录设备下线 |
| `/oops` | 授权参数错误等场景的统一错误页 |

配套接口：`/api/auth/*`（登录/注册/验证码/会话）、`/api/oidc/pending|approve|deny`（授权页）、
`/api/account/*`（资料/密码/授权/设备）、`/api/clients`（已接入站点清单）。

## 端点

| 端点 | 用途 |
| --- | --- |
| `GET /.well-known/openid-configuration` | 发现文档 |
| `GET /oidc/jwks` | RS256 公钥 |
| `GET /oidc/authorize` | 授权（校验后 302 到前端 `/authorize`，已授权则静默发码） |
| `POST /oidc/token` | 授权码 / 刷新令牌 |
| `GET /oidc/userinfo` | 用户信息 |
| `GET /oidc/logout` | 结束 SSO 会话 |
| `GET /oidc/session` | 当前浏览器是否已登录（前端导航用） |
| `GET /api/health` | 健康检查 |

## 已接入的客户端

| client_id | 站点 | 首页 | 回调 |
| --- | --- | --- | --- |
| `agenthub-blog` | 小站博客 | `http://localhost:4324/` | `http://localhost:8090/blog/v1/auth/oidc/callback` |
| `agenthub-agent` | 控制台（预留） | `http://localhost:5173/` | `http://localhost:8080/api/v1/auth/oidc/callback` |
| `agenthub-portal` | 门户（已接入） | `http://localhost:4334/` | `http://localhost:8100/portal/v1/auth/oidc/callback` |

客户端声明在 `application.yml` 的 `sso.oidc.clients`，启动时同步到 `oidc_client` 表，改配置重启即可。
门户声明了 `require-grant: false`：用户自述授权即可登录，避免公开门面被管理员逐个授权卡住；后台权限仍由 `role=admin` 控制。
首次部署的新客户端仍是 `pending`，需要在管理台「接入方」审批一次。

## 新增一个站点

1. 在 `sso.oidc.clients` 下加一项：`client-id`、`client-secret`、`name`、`homepage`、`redirect-uris`、`post-logout-redirect-uris`
2. 可选 `require-grant`：`true` 需管理员授权，`false` 用户自述授权；不写则沿用管理台设置
3. 站点侧实现标准 RP：发现文档 → PKCE → 换 token → 验 id_token（RS256，校验 `iss` / `aud` / `exp` / `nonce`）
4. 回调后用 `sub` 建立本地用户镜像，不要拿 `sub` 当本地主键

参考实现：`projects/blog/backend/src/main/java/com/agenthub/blog/oidc/`。

## 安全约定

- id_token / access_token / refresh_token 均为 RS256，站点只凭 JWKS 验签
- 授权码 60 秒一次性，与 PKCE `code_verifier` 绑定
- SSO 会话存 Redis，HttpOnly + SameSite=Lax Cookie，不落 localStorage
- 登录失败按账号计数，5 次锁 5 分钟
- 注册验证码 10 分钟有效、60 秒冷却、错 5 次作废
- `/api/**` 的写请求做同源校验（Origin 与 Host 不符即 403）
- 单点登出会删除会话，所有站点的 refresh 立即失效

## 与业务库的关系

身份服务只保存账号；业务站点保存自己的用户镜像与 `sub` 映射。
两边通过 OIDC 解耦，替换身份服务不会影响业务数据。
