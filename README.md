# QuotaDeck

[简体中文](README.md) | [English](README.en.md)

一款**纯端侧（无中转服务器、零后台轮询）**的 Android 原生应用，用于在一个统一界面中安全、防风控地查询并展示主流 AI 编程工具、大模型 API 平台与国产云厂商的**账户余额**与**订阅窗口限额**。

> 详细项目需求与分阶段架构方案见：[docs/requirements-and-architecture.md](docs/requirements-and-architecture.md)

## 核心安全与防风控原则

- **100% 纯端侧加密保险箱**：所有 API Key、云厂商 AK/SK、OAuth 凭证与 Cookie 快照均通过 **Google Tink (`AES256-GCM`) + Android Keystore** 本地加密存储，并与 `accountId` 绑定 Associated Data 防跨账号密文替换。
- **关闭云备份 & 严禁凭证导出**：已禁用 Android 自动备份与设备迁移（`android:allowBackup="false"` 与 `data_extraction_rules.xml`）；后续仅允许导入/导出不含任何凭证的自定义 JS 脚本。
- **彻底零后台轮询**：全应用不引入 WorkManager 或任何后台定时任务，仅在用户手动下拉刷新、点击单卡刷新或点击桌面小组件刷新时发起请求，最大程度规避 `429` 限流与挤掉桌面端登录态（顶号）风险。

## 分阶段路线图

- **Phase 1（已完成 MVP 闭环）**：
  - 同平台多账号管理（独立别名、可选自定义 Base URL、保存前**「测试连接并预览」**）
  - 内置平台：**DeepSeek**（`/user/balance` 多币种余额与赠金/充值明细）、**OpenCode Go**（`/zen/go/v1/usage` 5h/周/月三窗口进度与重置倒计时）
  - Material 3 界面（支持 Android 12+ 动态取色、深浅色切换、简体中文/英文双语）
  - 扁平卡片仪表盘（平台筛选、手动/平台/最近更新排序、手动调序、Room 离线缓存秒开）
- **Phase 2（已完成）**：
  - 轻量级无 SDK 签名引擎：**阿里云百炼**（`ACS3-HMAC-SHA256` V3 签名）、**火山方舟**（类 AWS SigV4 签名），同时支持移动端隔离 WebView 费用中心登录与剪贴板 AK/SK 一键识别
  - **Google Antigravity** 浏览器 + 本地回环 OAuth PKCE 登录、桌面端 OAuth JSON 一键导入与模型分组配额解析
  - 账号级 Cookie 快照隔离 + `Mutex` 串行锁 WebView 模块：**OpenCode Zen**、**OpenAI Codex 订阅版**（隐藏 WebView 两步提取 Session Token 绕过 Cloudflare 403）、**硅基流动 SiliconFlow**（JS 抓取 + 网页控制台兜底）
- **Phase 3（已完成）**：
  - 嵌入式 **QuickJS** 声明式脚本引擎（兼容 CC Switch `({ request, extractor })` 格式与 `{{apiKey}}`/`{{baseUrl}}`/`{{accessToken}}`/`{{userId}}` 占位符）+ 实时测试沙箱 + 内置常用模板 + 纯脚本 JSON 导入/导出（零凭证）
  - **Jetpack Glance** 桌面小组件（响应式 2×2 / 4×2 布局，自选 1–4 个固定账号，右上角一键手动刷新，`updatePeriodMillis="0"` 零后台轮询）

## Antigravity 隔离登录实验

在「新增账号 → Google Antigravity」中填写 OAuth Client ID，然后选择「使用隔离标签页登录（实验性）」。浏览器必须通过官方 API 报告支持，Chrome 从 137.0.7141.0 起可报告此能力。若缺少支持或启动失败，页面会提示，可自行选择普通登录（共享浏览器登录状态），也可以复制授权链接并在外部浏览器的无痕窗口打开。回环没有自动完成时，可以将本次登录的完整回调 URL 粘贴回 QuotaDeck。

隔离选项沿用现有 OAuth 客户端配置和回环回调。Google 对 Android 类型客户端禁用回环重定向，隔离标签页无法改变授权服务器的校验规则。兼容性与验收步骤见[架构文档](docs/requirements-and-architecture.md#35-antigravity-隔离登录实验)。

## 构建与测试

构建需要 Android SDK 36，最低运行版本为 Android 8.0（API 26）。

```bash
# 运行 JVM 单元测试
./gradlew testDebugUnitTest

# 构建 Debug APK
./gradlew assembleDebug

# 运行 Android Lint 静态检查
./gradlew lintDebug
```

## Release 构建签名

签名密钥库与密码已通过 `.gitignore` 严格排除。构建 Release 版时请在项目根目录提供本地 `keystore.properties`，或配置环境变量（`RELEASE_STORE_FILE`、`RELEASE_STORE_PASSWORD`、`RELEASE_KEY_ALIAS`、`RELEASE_KEY_PASSWORD`）：

```properties
storeFile=release.keystore
storePassword=...
keyAlias=quotadeck
keyPassword=...
```
