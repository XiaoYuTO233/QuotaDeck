# Android 端多平台 AI 余额与限额监控应用：需求、参考项目与架构方案

## 一、项目需求概述

### 1.1 项目目标
开发一款**纯客户端（无中转服务器）**的 Android 应用，用于在一个界面内统一查询、汇总并展示主流 AI 编程工具、大模型 API 平台及国产云厂商的**账户余额**与**订阅窗口限额**，同时具备良好的扩展性以兼容未来新增平台和第三方中转站。

### 1.2 目标接入平台与接口现状
应用需覆盖以下 7 个核心平台（共 8 种计费/限额形态）：

| 平台 | 计费/限额类型 | 接口/查询方式 | 鉴权凭证 | 现状与核心难点 |
| :--- | :--- | :--- | :--- | :--- |
| **DeepSeek** | 余额（赠金+充值） | `GET https://api.deepseek.com/user/balance` | DeepSeek API Key | 官方公开接口，最稳定 |
| **OpenCode Go** | 订阅窗口（5h/周/月） | `GET https://opencode.ai/zen/go/v1/usage` | OpenCode API Key | 官方支持 API Key 直查 |
| **OpenCode Zen / Console** | 按量预付余额（微美分） | `GET https://opencode.ai/console/api/billing/status` | 登录态 Cookie + `x-org-id` | 需抓控制台 Cookie，纯 API Key 不可用 |
| **Google Antigravity** | 订阅窗口（5h/7d，按模型分组） | `POST https://cloudcode-pa.googleapis.com/v1internal:fetchAvailableModels` | Google OAuth `refresh_token` + `projectId` | 非公开内部接口；安卓端无本地 gRPC 进程，必须走云端且依赖支持地区网络 |
| **OpenAI Codex（订阅版）** | 订阅窗口（5h/7d）+ 重置券 | `GET https://chatgpt.com/backend-api/wham/usage` | ChatGPT OAuth Token（`auth.json` / Web 登录态） | 非公开内部接口；移动端 `OkHttp` 直连极易触发 Cloudflare 403 拦截 |
| **硅基流动 SiliconFlow** | 余额 | 原 `/v1/user/info` 已于 2026-08-14 下线（返回 `410`） | 控制台网页登录态 | 无公开 API，需通过 WebView 抓取控制台或做网页跳转兜底 |
| **阿里云百炼** | 云账户现金/可用余额 | 阿里云 `BssOpenApi` -> `QueryAccountBalance` (`2017-12-14`) | RAM 只读子账号 AK / SK | 模型 API Key 无余额权限，需走 V3 签名；无法通过 API 查新人免费 Token 额度 |
| **火山方舟** | 云账户现金/可用余额 | 火山引擎 `billing` -> `QueryBalanceAcct` (`2022-01-01`) | 费用只读 AK / SK | 模型 API Key 无余额权限，需走 V4 签名（类 AWS SigV4） |

### 1.3 核心非功能性需求
1. **数据安全与隐私**：纯端侧架构，所有 API Key、AK/SK、OAuth Token、Cookie 仅保存在本地加密存储中，绝不上传第三方服务器。
2. **防风控与防顶号**：默认关闭后台自动轮询，采用**手动下拉刷新**机制；对 OAuth 凭证尽量只读或按需刷新，避免频繁请求触发 `429` 限流或把桌面端客户端挤下线。
3. **统一展示与缓存**：支持「余额型（CNY/USD）」与「窗口限额型（百分比 + 重置倒计时）」的统一卡片展示，本地持久化缓存上次拉取结果。
4. **高扩展性**：支持通过自定义脚本接入未内置的 API 平台或中转站，无需重新发版。
5. **移动端体验**：支持 Android 桌面小组件（Widget）快速查看核心剩余额度。

---

## 二、GitHub 可参考开源项目评估

### 2.1 综合加权排行榜
为兼顾项目成熟度与功能贴合度，按**功能完整性 50%** 与 **Star 数 50%** 进行加权排序。由于 Star 数跨度极大（$0$ 至 $164.1\text{k}$），Star 分采用对数归一化计算：
$$\text{Star分} = \frac{\log_{10}(\text{Stars} + 1)}{\log_{10}(164100 + 1)} \times 100$$

| 排名 | 项目 | 平台 | Star 数 | 功能分 (50%) | Star 分 (50%) | 加权总分 | 核心亮点与短板 |
| :---: | :--- | :--- | :---: | :---: | :---: | :---: | :--- |
| **1** | [farion1231/cc-switch](https://github.com/farion1231/cc-switch) | 桌面端 | 164.1k | 92 | 100.0 | **96.0** | 架构和生态领先，原生+JS脚本双轨扩展，支持测试脚本；仅限桌面端 |
| **2** | [jlcodes99/cockpit-tools](https://github.com/jlcodes99/cockpit-tools) | 桌面端 | 22.7k | 82 | 83.5 | **82.8** | Antigravity / Codex 多账号配额拉取成熟；缺移动端与国产云余额 |
| **3** | [lwh0630/TokenBar](https://github.com/lwh0630/TokenBar) | Android / iOS / 桌面 | 222 | 95 | 45.0 | **70.0** | **功能最贴合**，支持 50+ 平台、速率预测、纯端侧只读凭证；Star 尚在爬坡 |
| **4** | [aqua5230/usage](https://github.com/aqua5230/usage) | macOS | 406 | 72 | 50.0 | **61.0** | Antigravity 双池限额、Codex 重置券解析极细；仅限 macOS 菜单栏 |
| **5** | [tsonglew/QuotaPal](https://github.com/tsonglew/QuotaPal) | Android | 2 | 76 | 9.1 | **42.6** | 纯安卓原生，精准命中 Codex / DeepSeek / OpenCode + 桌面小组件 |
| **6** | [rozsazoltan/quota-usage-monitor](https://github.com/rozsazoltan/quota-usage-monitor) | 桌面端 | 1 | 65 | 5.8 | **35.4** | 覆盖 Codex / Antigravity / OpenCode Go，适合当接口调用参考 |
| **7** | [ychsieh95/AI-Usage-Monitor](https://github.com/ychsieh95/AI-Usage-Monitor) | Android | 个位数 | 62 | 5.0 | **33.5** | 已上架 Google Play 的轻量安卓订阅倒计时工具，功能偏精简 |
| **8** | [fwzm/ModelCost_Monitor](https://github.com/fwzm/ModelCost_Monitor) | Windows / Android | 0 | 55 | 0.0 | **27.5** | 偏重本地代理统计 API 费用，无订阅窗口体系，处于极早期 |

### 2.2 借鉴策略总结
* **学架构与扩展性**：重点参考 **cc-switch**（双轨查询、声明式 JS 脚本引擎、默认关闭防风控、配置页内置测试按钮）。
* **学内部接口解析**：重点参考 **cockpit-tools** 与 **aqua5230/usage**（Antigravity 与 Codex 的字段解析与边界处理）。
* **学移动端交互与安全**：重点参考 **TokenBar**（纯端侧安全存储、只读凭证防顶号、消耗速率展示）和 **QuotaPal**（Android 原生桌面小组件）。

---

## 三、推荐参考架构与实现方案

### 3.1 总体架构：双轨查询引擎
融合 **CC Switch** 的扩展能力与 **Android 原生** 的底层控制力，设计统一的 `QuotaProvider` 接口层，底层由两大引擎驱动：

1. **声明式 JS 脚本引擎（兼容 CC Switch 语法）**
   * **执行模型**：采用「宿主代发请求 + JS 纯解析」模式。脚本仅返回 `{ request, extractor }` 对象，宿主负责替换 `{{apiKey}}`、`{{baseUrl}}`、`{{accessToken}}`、`{{userId}}` 等占位符并通过 `OkHttp` 发起请求，再将响应 JSON 传回 JS 沙箱执行 `extractor(response)`。
   * **安卓端选型**：使用 Jetpack **`androidx.javascriptengine`**（复用系统 WebView V8 内核，独立进程运行、零额外体积开销）或 **QuickJS**。
   * **内置「测试脚本」功能**：用户填完凭证或粘贴自定义脚本后可即时调试并预览解析结果。

2. **Kotlin 原生 Provider 引擎**
   * 用于处理纯 JS 声明式请求无法覆盖的复杂场景：云厂商动态 HMAC-SHA256 签名、OAuth Token 自动换取、以及需要隐藏 `WebView` 绕过 Cloudflare 403 或抓取控制台的平台。

### 3.2 统一数据模型与并发调度
* **统一返回模型**：所有 Provider 均返回 `List<QuotaItem>`（支持单平台返回多窗口或多币种），核心字段包括：`planName`（窗口/套餐名）、`type`（`BALANCE` / `WINDOW`）、`remaining`、`used`、`total`、`unit`（`CNY` / `USD` / `%`）、`resetAt`（重置时间戳）及 `updatedAt`。
* **并发与容错**：刷新时通过 Kotlin 协程 `supervisorScope` + 多个 `async` 并发拉取，单个平台超时或报错不影响其余平台展示。
* **本地持久化与安全**：
  * 凭证存储：Android Keystore + `EncryptedSharedPreferences`（或 Google Tink + DataStore）。
  * 数据缓存：Room 数据库持久化最近一次成功拉取的结果，供主界面与桌面小组件离线秒开。

### 3.3 各平台安卓端落地明细

| 平台 | 归属引擎 | 安卓端具体实现方案 |
| :--- | :--- | :--- |
| **DeepSeek** | JS 脚本引擎（内置模板） | `OkHttp` 携带 `Bearer <API Key>` GET 请求，`extractor` 解析 `balance_infos` |
| **OpenCode Go** | JS 脚本引擎（内置模板） | `OkHttp` 携带 `Bearer <API Key>` GET 请求，`extractor` 输出 5h/周/月 三个 `QuotaItem` |
| **OpenCode Zen** | JS 脚本引擎 + WebView 凭证 | 内置 `WebView` 登录 `opencode.ai/console`，通过 `CookieManager` 提取 `__Host-console_session` 及 `x-org-id`，交由 `OkHttp` + `extractor` 将微美分除以 `100,000,000` 换算为美元 |
| **中转站 / 新平台** | JS 脚本引擎（自定义脚本） | 用户导入兼容 CC Switch 格式的 JS 脚本，免发版扩展 |
| **阿里云百炼** | Kotlin 原生 Provider | 不引入庞大官方 SDK，用 `javax.crypto.Mac` 手写轻量 V3 签名（`ACS3-HMAC-SHA256`）调用 `BssOpenApi` 的 `QueryAccountBalance` |
| **火山方舟** | Kotlin 原生 Provider | 手写轻量 V4 签名（HMAC-SHA256，注意 Header 排序与 URI 编码）调用 `billing` 的 `QueryBalanceAcct` |
| **Antigravity** | Kotlin 原生 Provider | 提供导入页粘贴 `refresh_token` 与 `projectId`，手动刷新时换取 `access_token` 并携带 `User-Agent: antigravity` 请求云端接口；若返回 `FAILED_PRECONDITION` 提示检查代理地区 |
| **Codex 订阅版** | Kotlin 原生 Provider | 支持 WebView 登录 `chatgpt.com` 或导入 `auth.json`；为绕过 Cloudflare 403，复用已登录的后台隐藏 `WebView` 执行 `evaluateJavascript("fetch('/backend-api/wham/usage', ...)")` 将 JSON 回调至 Kotlin 解析 |
| **硅基流动** | Kotlin 原生 Provider（网页兜底） | 内置 `WebView` 登录 `cloud.siliconflow.cn`，尝试通过 `evaluateJavascript` 抓取控制台余额；若页面改版导致解析失败，提供「打开控制台」按钮直接展示已登录网页 |

### 3.4 推荐技术栈与分阶段路线
* **推荐技术栈**：Kotlin + Jetpack Compose + Coroutines/Flow + OkHttp + Room + `androidx.javascriptengine` + Jetpack Glance（桌面小组件） + Android Keystore。
* **Phase 1（MVP 核心闭环）**：搭建 Compose 主界面、Room 缓存、加密凭证存储、`QuotaProvider` 抽象，接入 DeepSeek 与 OpenCode Go。
* **Phase 2（复杂原生适配）**：实现阿里云 V3 / 火山引擎 V4 轻量签名，以及内置/隐藏 WebView 模块（接入 OpenCode Zen、Codex 订阅版与硅基流动兜底），接入 Antigravity 云端 OAuth 刷新。
* **Phase 3（扩展性与体验增强）**：集成 `androidx.javascriptengine` 实现兼容 CC Switch 的自定义脚本与测试沙箱，最后补齐 Jetpack Glance 桌面小组件。