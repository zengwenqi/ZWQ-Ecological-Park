# uni-app 聚合客户端与安卓 APK 打包

本文档对应仓库新增工程 `projects/mobile`：一个 uni-app（Vue3 + TypeScript + Vite）聚合 App，1 个 APK。App 内包含**介绍页 + 博客 + Agent + 我的（SSO）** 四个模块，**不接入门户内容**，管理员后台不进 App。模块之间按低耦合方式组织，可独立开发、独立下线。

## 1. 一期范围

| 模块 | 一期内容 |
| --- | --- |
| 首页（介绍） | 站点/作者介绍、模块入口（博客 / Agent / 我的）、版本与关于信息 |
| 博客 | 首页、文章详情、标签、标签详情、归档、动态 |
| Agent | 登录态复用、会话列表、聊天（流式）、设置、通知 |
| 我的 | SSO 登录、账号信息、退出、关于 |
| 不做 | 门户内容页、所有 `/admin`、工作流画布、评测/看板、iOS |

接口来源：blog `/blog/v1`（公开读取）、agent `/api`（JWT + SSE）、sso `/api/auth/*`（登录与账号）。门户不接入。

## 2. 环境准备

| 依赖 | 版本/说明 |
| --- | --- |
| Node.js | ≥ 18（建议 20 LTS） |
| HBuilderX | 最新正式版（云打包与真机运行） |
| DCloud 账号 | 云打包必需，用于获取 AppID 与打包配额 |
| JDK | 17（离线打包用） |
| Android Studio + SDK | 离线打包用；SDK Platform 35、Build-Tools 35.0.0 |
| keystore | 正式签名证书，生成后必须备份 |

## 3. 创建工程

```powershell
cd D:\order\springboot\AgengtProject\projects
npx degit dcloudio/uni-preset-vue#vite-ts mobile
cd mobile
npm install
```

生成后的关键文件：`src/pages.json`（页面与 tabBar）、`src/manifest.json`（应用标识、权限、打包配置）、`vite.config.ts`。

### 3.1 低耦合目录结构

核心原则：`core` 只提供能力，不感知业务；`modules` 各自闭环，**模块之间禁止互相 import**，只允许依赖 `@/core/*`。

```
projects/mobile
├─ src
│  ├─ core/                    与业务无关的底座
│  │  ├─ http/                 createClient(baseURL) 工厂、拦截器、错误映射
│  │  ├─ storage/              uni storage 封装（按 key 命名空间隔离）
│  │  ├─ session/              会话注册表：每个模块一个 key，互不共享对象
│  │  ├─ ui/                   按钮/卡片/空态/加载/错误重试等基础组件
│  │  ├─ theme/                设计 token
│  │  └─ routes.ts             跨模块跳转只走这里声明的路由常量
│  ├─ modules/
│  │  ├─ intro/                首页介绍（不依赖任何业务模块）
│  │  ├─ blog/                 api.ts / store.ts / pages/* / module.ts
│  │  ├─ agent/                api.ts / store.ts / pages/* / module.ts
│  │  └─ sso/                  api.ts / store.ts / pages/* / module.ts
│  ├─ shell/                   自定义 tabBar（按已启用模块渲染）、启动逻辑
│  ├─ pages.json
│  ├─ manifest.json
│  └─ App.vue / main.ts
├─ .env.development / .env.production
└─ package.json
```

模块契约（每个 `modules/*/module.ts`）：

```ts
export default {
  id: 'blog',
  title: '博客',
  tab: { icon: '...', route: '/modules/blog/pages/index' },
  routes: ['/modules/blog/pages/index', '...'], // 与 pages.json 对应
  enabled: true,                                // 下线某个模块只改这一处
}
```

低耦合约束：

1. `core/http` 用工厂产生各自独立的 client：blog 匿名、agent 带 JWT、sso 带 Cookie；拦截器与 401 处理写在各自模块内，不放进全局。
2. 会话不合并：SSO 的 Cookie 会话与 Agent 的 JWT 各存各的 key，`core/session` 只做注册与读取，不提供"统一当前用户"的强耦合对象。
3. 页面文件按模块目录放置；`pages.json` 只做静态登记，tabBar 用 `shell/` 里的自定义组件按启用模块渲染（uni-app 原生 tabBar 是静态的，自定义才能做到可裁剪）。
4. 跨模块跳转只允许 `core/routes.ts` 的常量，禁止直接写死别的模块路径，禁止 import 别的模块的 store/api。
5. 依赖方向单向：`modules/* → core`；`shell` 可以聚合模块清单，但模块不反向依赖 shell。

### 3.2 自定义 tabBar 与页面

4 个 tab：首页（介绍）/ 博客 / Agent / 我的（SSO），由 `shell/tabbar` 按 `module.enabled` 渲染。其余为模块内普通页面：`modules/blog/pages/post`、`tags`、`archive`，`modules/agent/pages/chat`、`conversations`、`settings`，`modules/sso/pages/login`、`profile`，以及 `common/webview`（仅用于打开受信任的外部链接）。

### 3.3 环境变量

`.env.development`（真机调试用局域网 IP 或 `adb reverse` 后的 127.0.0.1）：

```
VITE_SSO_BASE=http://192.168.1.10:8070
VITE_BLOG_BASE=http://192.168.1.10:8090
VITE_AGENT_BASE=http://192.168.1.10:8080
```

`.env.production` 换成正式 HTTPS 域名（建议 3 个子域：`sso.` / `blog.` / `agent.`，路径保持 `/api`、`/blog/v1`、`/api`）。

## 4. 网络与鉴权约定

1. `core/http/createClient(baseURL)` 为每个模块创建独立实例：超时 20s、响应体 `{ code, message, data }` 解包、统一错误提示；401 处理由各模块自己注入，不做全局统一跳转。
2. blog 模块匿名请求（公开读取）；agent 模块用 `Authorization: Bearer <accessToken>`，401 时用 refreshToken 单飞刷新；sso 模块走 Cookie 会话。三者互不共享实例。
3. 原生请求没有 Origin，不需要给后端加 CORS；只有 `dev:h5` 预览时需要。
4. Cookie：App 端 `uni.request` 不保证自动保存 `Set-Cookie`，需在 sso 模块的拦截层读取 `res.header['set-cookie']` / `res.cookies` 持久化到 storage，并在后续请求手动带 `Cookie`；H5 预览用 `withCredentials: true`。
5. SSO 登录两步：
   - `GET {SSO}/api/auth/public-key` 取 RSA 公钥；
   - `POST {SSO}/api/auth/login`，`password` 传 RSA 加密后的 `AH1` 密文（用 `jsencrypt`，与 Web 端一致），成功后持久化会话 Cookie。
6. Agent 登录走自身 `POST /api/auth/login`（JWT），与 SSO 会话分开存放；聊天流式的实现见第 5 节。
7. 二期（OIDC 深链，暂不做）：系统浏览器打开授权页 → 回调一次性 ticket → `agenthub://auth/callback` → App 取参兑换；需要后端小改 + `assetlinks.json` + 正式域名。

## 5. 开发调试

```powershell
npm run dev:h5        # 浏览器预览，最快看页面
npm run dev:app       # 生成 App 资源，配合 HBuilderX「运行到手机或模拟器」
```

真机连不上本机后端时：

```powershell
adb reverse tcp:8070 tcp:8070
adb reverse tcp:8090 tcp:8090
adb reverse tcp:8080 tcp:8080
```

然后把 `.env.development` 的地址改为 `http://127.0.0.1:端口`。

### 5.1 Agent 聊天流式（SSE）

App 端 `uni.request` 不支持 `enableChunked`（仅小程序支持），在 `modules/agent/` 内用 renderjs 的 `fetch` + `ReadableStream`，或 XHR 的 `onprogress` 增量读取 `responseText`；两者都不可用时降级为 1s 轮询消息接口 + 「停止生成」按钮。实现全部收在 agent 模块内，不影响其他模块。

## 6. 打包 APK：两条路径

### 6.1 路径 A：HBuilderX 云打包（推荐，最快）

前置：DCloud 账号、应用 AppID、正式 keystore。

1. 用 HBuilderX 打开 `projects/mobile`（CLI 工程可直接导入）。
2. `manifest.json` → 基础配置：点击「uni-app 应用标识（AppID）」旁的「重新获取」，绑定 DCloud 账号后生成 AppID。
3. `manifest.json` → App 图标配置：上传 1024×1024 图标，一键生成多尺寸。
4. `manifest.json` → 启动界面配置：上传启动图（建议 1242×2688，注意刘海/状态栏安全区）。
5. `manifest.json` → App 模块与权限：只勾选需要的（网络信息、存储读取用于缓存），不要勾无关权限。
6. 应用版本：`versionName`（如 `1.0.0`）、`versionCode`（整数，每次发版递增）。
7. 菜单「发行 → 原生 App-云打包」：
   - 平台选 Android；
   - 包名（applicationId）填写，如 `com.agenthub.mobile`（**发布后不可更改**）；
   - 证书：选「使用自有证书」，填 keystore 路径、别名、密码；
   - 选择正式版（不是「安心打包」的体验版）；
   - 提交后等待云端排队，完成后下载 APK。
8. 安装到真机验证登录、浏览、返回键、深色模式与状态栏。

生成签名证书（只做一次，务必双备份）：

```powershell
keytool -genkeypair -alias agenthub -keyalg RSA -keysize 2048 -validity 36500 `
  -keystore agenthub-release.keystore -storetype PKCS12
```

校验 APK 签名：

```powershell
apksigner verify --print-certs app-release.apk
```

### 6.2 路径 B：离线打包（可 CI，可控）

前置：DCloud 离线 SDK（版本必须与 HBuilderX 版本一致，否则白屏）、JDK 17、Android Studio、AppID、keystore。

1. `npm run build:app`，产物在 `dist/build/app`。
2. 下载 Android 离线打包 SDK 并解压，用 Android Studio 打开其中的 `HBuilder-Integrate-AS` 工程。
3. 把 `dist/build/app` 全部内容复制到 `app/src/main/assets/apps/<AppID>/www/`（目录名必须与 AppID 完全一致）。
4. 修改 `dcloud_control.xml` 里的 `<appid>` 为上一步的 AppID。
5. 修改 `app/build.gradle`：
   - `applicationId "com.agenthub.mobile"`、`versionCode`、`versionName`；
   - `compileSdk/targetSdk 35`、`minSdk 23`；
   - `signingConfigs.release` 指向你的 keystore，`buildTypes.release` 引用它。
6. 生成 release 包：

```powershell
cd HBuilder-Integrate-AS
.\gradlew.bat assembleRelease
```

7. 产物在 `app/build/outputs/apk/release/`，用 `apksigner verify` 校验后分发。

### 6.3 两条路径对比

| | 云打包 | 离线打包 |
| --- | --- | --- |
| 需要的环境 | 浏览器 + HBuilderX | JDK + Android Studio + 离线 SDK |
| 出包速度 | 排队，几分钟 | 本地编译，稳定可 CI |
| 原生插件 | 受限（需云端有对应插件） | 可自由集成 |
| 维护成本 | 低 | 版本强绑定，升级需同步 SDK |

一期建议云打包；需要接原生推送/支付/CI 自动化时再转离线打包。

## 7. 常见坑

1. 包名（applicationId）发布后不可改，改包名等于新应用，用户无法升级。
2. keystore 丢失将无法发布升级包；至少两处备份，密码单独保存。
3. 明文 HTTP 只在 debug 允许：`manifest.json` 的 Android 配置里 `usesCleartextTraffic` 仅开发期开启，正式包必须走 HTTPS。
4. Android 12+ 的 `intent-filter` 必须显式 `android:exported`，否则安装后无法唤起。
5. 深链登录需要 `assetlinks.json` 放在域名的 `/.well-known/` 下，且域名必须 HTTPS。
6. 只打 32 位会在部分新机上闪退；确保包含 `arm64-v8a`。
7. 云打包与离线 SDK 版本不一致会启动白屏。
8. 隐私合规：首次启动需隐私弹窗，权限最小化；国内应用商店上架通常还需软著与 App 备案。

## 8. 发版检查清单

- [ ] `versionCode` 已 +1，`versionName` 已更新
- [ ] 生产 `.env` 指向正式 HTTPS 域名，且 `usesCleartextTraffic` 已关闭
- [ ] 图标、启动图、应用名、包名、签名四项确认
- [ ] 真机验证：冷启动、登录、门户/博客浏览、返回键、弱网重试、横竖屏
- [ ] 隐私弹窗与权限说明文案存在
- [ ] APK 已用 `apksigner verify` 校验，留存构建日志与 keystore 备份
