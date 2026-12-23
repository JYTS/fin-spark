# 溯流 · FinSpark

一款轻量、本地优先、完全自用可控的原生 Android AI 记账应用（Kotlin + Jetpack Compose）。

> **核心理念**：极简收支流水、纯本地 Room/SQLite 存储、零后端运维、敏感凭据加密隔离，既能极速手动记账，也能借助 OpenAI 兼容大模型与免 Root 通知监听实现高效记账与复盘。

---

## 核心功能（Phase 1 · v0.1.0）

- **极速手动记账与流水管理**
  - 内置自定义数字键盘，支持加减算式实时求值（金额全程采用 `Long` 分计算，零浮点误差）。
  - 支出/收入一级分类与自由标签管理，支持分类归档恢复与冲突提示。
  - 月度收支总览、按日分组流水列表与快速编辑/删除。
- **统计分析**
  - 按周（直显日期）、按月（自然周段）、按年（12 月）三档切换。
  - 支出 / 收入 / 双柱对比模式，支持分类多选堆叠彩柱、动态纵坐标与横屏全屏查看。
  - 底部智能内联明细（无需抽屉弹窗，点击柱子或分类即展开对应流水）。
- **Spark AI（对话 / 记账 / 洞察）**
  - **多模型加密配置**：支持 GPT、DeepSeek、Gemini（OpenAI 兼容）及 HTTPS 中转；默认模型与识图专用模型分离，支持思考强度配置与自动拉取 `/models`。
  - **AI 文字 & 截图记账**：系统相册选图（`PickVisualMedia`，无需存储权限）+ 图片压缩与 EXIF 方向校正 + 可编辑预览确认卡。
  - **AI 对话查账与受控批量改账**：4 个本地只读 Tool + `propose_ledger_changes` 审批卡（逐项勾选、Diff 预览、高危二次确认、会话内严序 LIFO 撤销）；支持自定义滚动会话记忆上限。
  - **周期消费洞察**：纯本地摘要、环比、拿铁因子、疑似周期订阅（近 3–4 月回看窗）及大额 Top 5；支持自定义关注点生成并缓存 AI 深度报告（内置 Markdown 渲染）。
- **系统级自动记账与后台保活**
  - **免 Root 通知监听**：内置微信支付、支付宝、云闪付、20+ 家主流银行/信用卡 App、系统短信及电商/生活服务（美团、京东、拼多多、抖音、淘宝、12306、携程、饿了么、滴滴等），并支持自定义添加已安装 App。
  - **双层去重与智能补全**：5 分钟同源自动丢弃；跨源短窗口（默认 10 秒，可选 `关闭/10/15/30 秒`）自动合并，先到银行短信后到微信/支付宝/美团时自动补全商户与分类；超出短窗口至 3 分钟内仍标黄人工核对。
  - **可选高置信自动入账**：默认关闭；显式开启且具备通知权限时，仅「本地规则命中 + 非疑似重复」直接入账，并立即发送带「撤销 / 修改」入口的隐私通知。AI 兜底、DeepLink 与疑似重复严禁自动入库。
  - **DeepLink 接入**：支持 `finspark://record?...` 兼容 AutoAccounting / Tasker / MacroDroid。
  - **后台保活（两档）**：实时监听连接状态与断连自动重连、电池优化豁免与国产 ROM（含 HyperOS）自启动引导；另提供默认关闭的静默常驻前台服务开关。
- **备份与导出**
  - 本地 JSON 全量备份与原子事务恢复（仅含账本业务数据，绝不含 API Key 或 WebDAV 密码）。
  - UTF-8 BOM CSV 导出（兼容 Excel）。
  - 可选 HTTPS WebDAV 时间戳快照备份。

---

## 下载与安装

前往本仓库 **[Releases](https://github.com/JYTS/fin-spark/releases)** 下载最新签名的 Release APK（`FinSpark-v0.1.0-release.apk`）。

> **安全提示**：如从自行编译的 `debug` 包切换到正式签名 `release` 包，因签名不同无法直接覆盖安装。请先在 **设置 → 本地导出与 WebDAV 快照备份** 中导出 JSON 备份，卸载旧包并安装新包后再导入恢复即可。

---

## 隐私与安全设计

- **严格本地优先**：所有账单数据均存储于设备本地 Room/SQLite，无任何自建后端与遥测上报。
- **敏感配置加密**：API Key 与 WebDAV 密码采用 **Jetpack DataStore + Google Tink (`AES256_GCM` + Android Keystore)** 加密落盘，且已在 `backup_rules.xml` 与 `data_extraction_rules.xml` 中显式排除。
- **HTTPS 与最小权限**：`usesCleartextTraffic="false"`，禁止明文 HTTP；禁用系统自动备份；零敏感日志输出（不记录 API Key、鉴权 Header、原始通知正文或 DeepLink 参数）。
- **包可见性最小化**：自定义 App 选择器仅声明 `MAIN`/`LAUNCHER` `<queries>`，不申请 `QUERY_ALL_PACKAGES`。

---

## 本地构建

- **环境要求**：JDK 17+（推荐 Android Studio 内置 JBR 21）、Android SDK `36.1`（`minSdk 26`、`targetSdk 36`）
- **构建命令**（Windows PowerShell 示例）：

```powershell
$env:JAVA_HOME = '<你的 JDK 路径>'
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

如需构建签名 Release（R8 混淆压缩）包，在项目根目录创建 `keystore.properties`（已被 `.gitignore` 忽略）：

```properties
storeFile=keystore/your-release.jks
storePassword=your-store-password
keyAlias=your-alias
keyPassword=your-key-password
```

然后执行：

```powershell
.\gradlew.bat :app:assembleRelease
```

---

## 技术栈

- **UI / 架构**：Kotlin 2.2 · Jetpack Compose (Material 3) · Navigation Compose · 手动 `AppContainer` DI
- **存储与安全**：Room 2.8 (KSP) · Jetpack DataStore · Google Tink (`AES256_GCM`)
- **网络与序列化**：OkHttp 4 · `kotlinx.serialization` · `ExifInterface`
- **图表与测试**：原生 Compose 图表 & Vico 3 · JUnit 4 · Robolectric · MockWebServer
- **构建**：Gradle 9.4 · AGP 9.2 (Built-in Kotlin) · R8

---

## 文档

- [实施计划 (docs/PLAN.md)](docs/PLAN.md)
- [视觉设计规范 (docs/DESIGN.md)](docs/DESIGN.md)
- [开发进展与里程碑记录 (docs/PROGRESS.md)](docs/PROGRESS.md)
- [协作与工程红线 (AGENTS.md)](AGENTS.md)
