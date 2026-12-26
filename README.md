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
  - **Google Antigravity** RFC 8252 Chrome Custom Tabs + 本地回环 OAuth PKCE 登录、桌面端 OAuth JSON 一键导入与模型分组配额解析
  - 账号级 Cookie 快照隔离 + `Mutex` 串行锁 WebView 模块：**OpenCode Zen**、**OpenAI Codex 订阅版**（隐藏 WebView 两步提取 Session Token 绕过 Cloudflare 403）、**硅基流动 SiliconFlow**（JS 抓取 + 网页控制台兜底）
- **Phase 3（已完成）**：
  - 嵌入式 **QuickJS** 声明式脚本引擎（兼容 CC Switch `({ request, extractor })` 格式与 `{{apiKey}}`/`{{baseUrl}}`/`{{accessToken}}`/`{{userId}}` 占位符）+ 实时测试沙箱 + 内置常用模板 + 纯脚本 JSON 导入/导出（零凭证）
  - **Jetpack Glance** 桌面小组件（响应式 2×2 / 4×2 布局，自选 1–4 个固定账号，右上角一键手动刷新，`updatePeriodMillis="0"` 零后台轮询）

## 构建与测试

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
