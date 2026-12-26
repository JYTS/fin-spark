<div align="center">

# 溯流 · FinSpark

**轻量、本地优先、零打断的原生 Android AI 记账应用**

*纯本地 Room / SQLite 存储 · 全程 `Long` 分计算 · Google Tink 加密凭据 · 可控 AI 记账与复盘*

[![Release](https://img.shields.io/badge/Release-v0.3.0-059669?style=flat-square)](https://github.com/JYTS/fin-spark/releases/tag/v0.3.0)
[![Android](https://img.shields.io/badge/Android-API%2026%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](https://github.com/JYTS/fin-spark/releases)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?style=flat-square&logo=jetpackcompose&logoColor=white)](https://developer.android.com/compose)
[![Offline First](https://img.shields.io/badge/Offline--First-No%20Backend-475569?style=flat-square)](#隐私与安全设计)
[![License](https://img.shields.io/badge/License-MIT-F59E0B?style=flat-square)](LICENSE)

[下载最新 APK](https://github.com/JYTS/fin-spark/releases/latest) · [快速上手](#下载与快速上手) · [功能一览](#功能一览) · [隐私与安全](#隐私与安全设计) · [本地构建](#本地构建)

</div>

---

## 为什么做 FinSpark？

市面上不少记账 App 要么充斥广告与社区推荐、要么强制登录云端、要么自动化体验割裂。**溯流 · FinSpark** 的设计原则很直接：

- **数据只属于你**：无自建后端、无账号体系、无统计上报，所有流水保存在本机 Room/SQLite。
- **记账足够快、够省心**：既保留了极速算式手动键盘，也打通了通知栏常驻快捷条、控制中心双磁贴、截屏分享识图、免 Root 通知监听和 BYOK 大模型。
- **账本安全有红线**：金额全程 `Long` 分运算零浮点误差；被动通知与 AI 兜底默认进待确认箱，AI 批量改账必须经用户逐项审批且支持撤销。

---

## 功能一览

| 模块 | 核心亮点 |
| :--- | :--- |
| **极速手记与周期固定** | 自定义加减算式键盘（实时求值）、`Long` 分精算、**日常变动 / 周期固定**分层（内置 `居住`/`工资` 默认固定，首页默认折叠「本月固定」卡）、12 色 Vivid-Soft 分类配色与配色选择器 |
| **方案 A 视觉与统计 v3** | 净白冷灰底板 + 翡翠青 × 暖琥珀主题（浅/深色自适应）；首页 **「分类彩环 ⇄ 月度消费热力图」** 双态 Hero 卡（`<5%` 自动合并「其他」）；统计页 `支出 \| 收入 \| 结余` + `全部/仅日常/仅固定` 口径筛选、左右滑动切周期、多选堆叠彩柱与横屏全屏 |
| **零打断记账体验** | HyperOS 适配全宽常驻快捷条（`VISIBILITY_SECRET`）、通知栏 `RemoteInput` 一句话记、控制中心双磁贴（**FinSpark 速记** / **截屏记**）、截屏「分享 → FinSpark」AI 识图、按需无障碍截屏（内存单次缓冲不存相册）、每晚补记提醒 |
| **免 Root 自动记账** | 内置微信、支付宝、云闪付、20+ 家银行/信用卡、系统短信及电商/生活服务（美团/京东/拼多多/抖音/淘宝/12306/携程/饿了么/滴滴）+ 自定义已安装 App；**10 秒跨源去重与智能补全**；`finspark://record` DeepLink；后台保活与断连重连引导 |
| **Spark AI（对话 / 记账 / 洞察）** | BYOK 多模型管理（OpenAI / DeepSeek / Gemini / 兼容 HTTPS 中转，支持默认与识图模型分离、思考强度、`GET /models` 自动拉取）；文字 & 截图一次解析多笔并预览确认；**4 只读查账 Tool + 周期固定口径 + `propose_ledger_changes` 逐项审批卡（高危二次确认、LIFO 撤销、幻觉自纠）**；近 3–4 月疑似周期订阅与缓存 AI 深度洞察报告 |
| **新手向导与配置中心** | 首次启动按需分流向导（手动必选，自动/AI 可跳过）、Android 13+ 侧载受限排坑提示、DeepSeek 新手 3 步申请与一键 **`ds-flash-low`** 预设、常驻「配置中心与使用指南」（实时体检清单 + 可展开技巧与 FAQ） |
| **备份与迁移** | 本地 JSON 全量备份与原子事务恢复（绝不含 API Key / WebDAV 密码）、UTF-8 BOM CSV 导出（兼容 Excel）、可选 HTTPS WebDAV 云端快照 |

---

## 下载与快速上手

### 1. 下载安装

前往 **[GitHub Releases](https://github.com/JYTS/fin-spark/releases)** 下载最新签名的 Release 包：**`FinSpark-v0.3.0-release.apk`**（约 `3.4 MB`，R8 混淆压缩 + v2 签名校验）。

> **覆盖升级说明**：已安装 `v0.1.0` / `v0.2.0` / `v0.2.1` 正式签名 Release 包的用户可**直接覆盖安装，本地账本与设置无损保留**。  
> 如此前使用自行编译的 `debug` 包，因签名不同无法直接覆盖，请先在 **设置 → 本地导出与 WebDAV 快照备份** 中导出 JSON，卸载旧包安装正式版后再导入恢复。

### 2. 三步配齐核心体验

首次打开会进入**按需分流新手向导**，也可随时在 **设置 → 配置中心与使用指南** 查看状态：

1. **手动记账**：零权限开箱即用，支持算式键盘与固定收支标记。
2. **自动记账与快捷入口（可选）**：
   - Android 13+ / HyperOS 侧载安装后若「通知使用权」开关呈灰色，打开系统 **应用信息 → 右上角菜单 → 允许受限制的设置** 即可解锁。
   - 默认采用安全模式：捕获先进入待确认箱 + 10 秒跨源去重，绝不擅自入库。
3. **Spark AI（可选，BYOK）**：
   - 无需 AI 也能完整使用离线记账与统计。
   - 想体验识图、对话查账与洞察，推荐在 [DeepSeek 开放平台](https://platform.deepseek.com/api_keys) 创建 API Key，在向导中一键测试并保存 **`ds-flash-low`**（`deepseek-flash` + 思考强度 `low` + 支持识图）。

---

## 隐私与安全设计

- **严格本地优先**：所有账单数据仅存设备本地 Room/SQLite，无任何自建后端与遥测上报。
- **敏感凭据加密**：API Key 与 WebDAV 密码通过 **Jetpack DataStore + Google Tink (`AES256_GCM` + Android Keystore)** 加密存储，并已显式排除出系统自动备份。
- **金额与账本安全红线**：
  - 金额全程使用 `Long` 分处理，严禁浮点计算。
  - 被动后台自动记账（通知监听）默认经用户确认；仅用户显式开启「本地规则高置信 + 非疑似重复」后可自动入账，且强制发送带「撤销 / 修改」入口的通知。
  - **AI 兜底与疑似重复严禁自动入库**；AI 批量修改/删除必须经过审批卡片逐项勾选。
- **网络与最小权限**：`usesCleartextTraffic="false"`，禁止明文 HTTP 与重定向泄密；不输出 API Key、鉴权 Header、原始通知正文或 DeepLink 参数到日志；自定义 App 选择器仅声明 `MAIN`/`LAUNCHER` `<queries>`，不申请 `QUERY_ALL_PACKAGES`。

---

## 本地构建

- **环境要求**：JDK 17+（推荐 Android Studio 内置 JBR 21）、Android SDK `36.1`（`minSdk 26`、`targetSdk 36`）
- **运行单测、Lint 与 Debug 构建**（Windows PowerShell）：

```powershell
$env:JAVA_HOME = '<你的 JDK 路径>'
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

- **签名 Release（R8）构建**：在仓库根目录创建 `keystore.properties`（已被 `.gitignore` 忽略）：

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
- **存储与安全**：Room 2.8 (KSP, Schema v3) · Jetpack DataStore · Google Tink (`AES256_GCM`)
- **网络与媒体**：OkHttp 4 · `kotlinx.serialization` · `ExifInterface`
- **图表与测试**：原生 Compose 图表 & Vico 3 · JUnit 4 · Robolectric · MockWebServer
- **构建**：Gradle 9.4 · AGP 9.2 (Built-in Kotlin) · R8

---

## 项目文档

- [实施计划 (docs/PLAN.md)](docs/PLAN.md)
- [视觉设计规范 (docs/DESIGN.md)](docs/DESIGN.md)
- [开发进展与里程碑 (docs/PROGRESS.md)](docs/PROGRESS.md)
- [协作与工程红线 (AGENTS.md)](AGENTS.md)

## 开源协议

本项目基于 [MIT License](LICENSE) 开源。
