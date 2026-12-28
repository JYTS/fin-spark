<div align="center">

# 溯流 · FinSpark

**一款安静、趁手、不上传云端的 Android 记账 App**

不用注册 · 没有广告 · 账单只存自己手机 · 支持自动记账与可选 AI 助手

[![Release](https://img.shields.io/badge/最新版本-v0.3.1-059669?style=flat-square)](https://github.com/JYTS/fin-spark/releases/tag/v0.3.1)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](https://github.com/JYTS/fin-spark/releases)
[![Offline First](https://img.shields.io/badge/纯本地存储-无官方服务器-475569?style=flat-square)](#常见疑问与安全承诺)
[![License](https://img.shields.io/badge/开源协议-GPLv3-F59E0B?style=flat-square)](LICENSE)

[下载安装包 (APK)](https://github.com/JYTS/fin-spark/releases/latest) · [界面预览](#界面预览) · [它能做什么](#它能做什么) · [三分钟上手](#三分钟上手) · [常见疑问](#常见疑问与安全承诺) · [给开发者](#给开发者)

</div>

---

## 界面预览

| 首页总览与固定折叠 | 每日消费热力图 | 算式键盘与 AI 记账 | 多维度统计图表 | Spark AI 消费洞察 |
| :---: | :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/home-donut.png" alt="首页分类彩环与流水" width="175" /> | <img src="docs/screenshots/home-heatmap.png" alt="首页每日消费热力图" width="175" /> | <img src="docs/screenshots/record-keyboard.png" alt="算式记账键盘" width="175" /> | <img src="docs/screenshots/stats.png" alt="统计分析图表" width="175" /> | <img src="docs/screenshots/ai-insights.png" alt="Spark AI 消费洞察" width="175" /> |

> 点击任意截图可查看大图。以上为实际应用截图（使用示例数据，浅色模式；App 同时支持深色模式）。

---

## 这是一款怎样的记账软件？

很多记账软件要么满屏广告和理财推销，要么强制注册登录把账单传到云端，要么想自动记账却折腾半天。**溯流 · FinSpark** 想做的很简单：

- **账本只属于你**：不用注册账号，没有广告和社区，也没有官方服务器，所有账单都只存在你自己的手机里。
- **平时顺手，懒得记也能记**：打开 App 可以用自带计算器键盘极速手记；不想打开 App 时，也能下拉通知栏打字、截屏分享识别，或直接读取支付通知自动记账。
- **AI 帮你管账，但绝不自作主张**：可以按需接入你自己的大模型（如 DeepSeek），用来识图记账、聊天查账和消费复盘。所有自动捕获和 AI 修改默认都要经你确认，改错了也能一键撤销。

> **零门槛提示**：不懂 AI、不想给一堆权限也没关系。装好就能直接当一款干净的纯离线手动记账本用，所有记账与统计功能完全免费、开箱即用。

---

## 它能做什么

### 1. 顺手的日常记账与清爽图表

- **键盘自带加减计算**：买了几样东西直接敲 `18+6.5`，实时算出结果并记账，不用切出去开计算器。
- **把“日常开销”和“固定收支”分开**：房租、工资这类每月固定的大额收支可以标为「周期固定」，首页默认折叠收纳，不会把你每天的日常花销节奏带偏。
- **首页一眼看懂花钱节奏**：首页顶部卡片支持在 **「分类占比环图」** 和 **「每日消费热力图」** 之间一键切换，支持浅色 / 深色模式自适应。
- **更好翻的统计页**：支持切换 **支出 / 收入 / 结余**，左右滑动即可切换周、月、年；支出默认聚焦「仅日常」，右上可一键切换「全部 / 仅日常 / 仅固定」，横屏时自动铺满全屏看大图。

### 2. 懒人记账：不用打开 App 也能记

- **支付通知自动抓账（无需 Root）**：支持微信、支付宝、云闪付、20+ 家常见银行与短信，以及美团、京东、淘宝、拼多多、抖音、12306、携程、饿了么、滴滴等主流 App，也可以手动勾选手机里的其他 App。如果银行短信和微信通知同时弹出，**10 秒内会自动合并成一笔**，并自动补全更准确的商家名和分类。
- **下拉通知栏一句话速记**：在通知栏常驻快捷条里直接输入“午饭 25”，不用切进 App 就能记下。
- **控制中心一键直达**：可以把 **「FinSpark 速记」** 和 **「截屏记」** 放到手机下拉控制中心，随时点一下就记。
- **截屏分享直接识图**：付完款随手截个图，点系统的「分享 → FinSpark」就能自动识别入账；也支持按需开启快捷截屏（识别完直接清理内存，不会往相册里塞废图）。
- **每晚温柔提醒**：可选每天固定时间提醒一次补记，避免遗漏。

### 3. Spark AI 助手（可选，自备 API Key，无会员费）

如果你愿意接入自己的大模型接口（支持 DeepSeek、OpenAI、Gemini 及常见兼容接口，按量计费、充几块钱能用很久），可以解锁：

- **文字 / 截图一次记多笔**：贴一段消费流水或发一张支付截图，自动拆出多笔记录，你核对确认后再一键保存。
- **像聊天一样查账**：直接问“上个月点外卖花了多少？”“我最近几个月有哪些重复扣费的会员？”，它会直接查你的本地账本回答。
- **帮你批量整理账单**：比如让 AI 帮你批量改分类、加标签或清理错账。**它绝不会偷偷改你的账本**，而是先列出一张修改清单让你逐条勾选批准；涉及删除或批量改动时会再次确认，改完反悔也能按顺序一键撤销。
- **消费复盘报告**：结合近几个月的记录，自动找出疑似周期扣费，并生成一份清晰的消费分析报告。
- **持久化自定义规则与记忆**：可添加最多 20 条长期偏好（如“吃饭支出截图固定备注午饭”），在截图/文字记账、速记兜底、对话与洞察中全局生效，也支持直接对话让 AI 提案添加。

### 4. 数据自由：随时导出，不怕换手机

- **完整备份与恢复**：一键导出本地备份文件（`.json`），换手机或重装随时原样恢复（备份文件绝不含 API Key 或网盘密码）。
- **导出表格**：一键导出 `.csv` 文件，用 Excel 或 WPS 打开不乱码。
- **可选网盘同步**：支持填自己的 WebDAV 网盘地址（如坚果云），手动把快照存到自己的私有云里。

---

## 三分钟上手

### 第一步：下载安装

前往 **[GitHub Releases](https://github.com/JYTS/fin-spark/releases)** 下载最新安装包：**`FinSpark-v0.3.1-release.apk`**（约 3.4 MB，支持 Android 8.0 及以上）。

> **覆盖升级说明**：已安装 `v0.1.0` / `v0.2.x` / `v0.3.0` 正式版的用户可以直接覆盖安装，本地账单和设置不会丢失。

### 第二步：按自己的需要勾选引导即可

首次打开 App 会进入简短的**新手引导**，不需要的功能直接跳过即可；以后随时能在 **设置 → 配置中心与使用指南** 里修改或查看状态：

1. **纯手动记账**：跳过后续步骤，立刻就能用。
2. **开启自动记账（可选）**：按引导打开「通知使用权」。
   - **Android 13+ / 小米澎湃 OS 常见问题**：由于是从 GitHub 下载安装的，系统可能会把「通知使用权」开关灰掉。只需打开手机 **系统设置 → 应用管理 → FinSpark → 右上角更多菜单 → 允许受限制的设置**，返回后即可正常打开。
3. **接入 AI 助手（可选）**：
   - **还没有 API Key**：引导页内置了 3 步教程，带你去 [DeepSeek 开放平台](https://platform.deepseek.com/api_keys) 申请一个 Key，复制进来后一键即可套用推荐配置（支持文字和识图）。
   - **已有 API Key**：直接填你的模型接口地址和 Key，测试通过即可使用。

---

## 常见疑问与安全承诺

**1. 自动记账会不会把广告、快递通知也记进去，把账本搞乱？**
不会。默认模式下，自动抓到的每一笔都会先放进 **「待确认箱」**，等你点确认才会真正入账；同时会自动过滤物流、营销和社交消息。即使你以后手动开启了「高置信度自动入账」，每入一笔也会立刻弹一条带 **「撤销 / 修改」** 按钮的通知，且疑似重复的账单永远不会自动入库。

**2. App 需要联网吗？开发者能看到我的账单吗？**
看不到，也收不到。FinSpark 没有官方后台，不做任何数据上报。平时完全离线使用；只有当你主动点 AI 功能，或者手动同步自己的 WebDAV 网盘时，手机才会直接连接你填的模型服务商或你自己的网盘。

**3. 我的 API Key 和网盘密码安全吗？**
密钥均采用 Android 系统级加密存储在本地，禁止随系统自动云备份上传，本地导出备份文件时也绝不会包含密钥。

**4. 算账会不会出现小数点精度误差？**
不会。App 内部所有金额均按“分”以整数精确计算，不会出现小数四舍五入误差。

---

## 给开发者

<details>
<summary>点击展开：技术栈、安全实现细节与本地构建方式</summary>

### 技术栈

- **UI 与架构**：Kotlin 2.2 · Jetpack Compose (Material 3) · Navigation Compose · 手动 `AppContainer` DI
- **存储与加密**：Room 2.8（KSP，Schema v3）· Jetpack DataStore · Google Tink（`AES256_GCM` + Android Keystore）
- **网络与序列化**：OkHttp 4 · `kotlinx.serialization` · `ExifInterface`
- **图表与测试**：原生 Compose 图表 & Vico 3 · JUnit 4 · Robolectric · MockWebServer
- **构建工具**：Gradle 9.4 · AGP 9.2（Built-in Kotlin）· R8

### 安全与权限实现细节

- 金额全程使用 `Long` 分运算，严禁浮点计算。
- `usesCleartextTraffic="false"`，默认强制 HTTPS，防止明文传输与重定向凭据泄密；日志不输出 API Key、鉴权 Header、原始通知正文或 DeepLink 参数。
- 凭据加密文件已排除出 Android Auto Backup；JSON 备份通过原子事务恢复且不包含任何密钥。
- 自定义监听 App 选择器仅声明 `MAIN` / `LAUNCHER` `<queries>`，不申请 `QUERY_ALL_PACKAGES`。
- 支持 `finspark://record` DeepLink；快捷截屏基于按需无障碍服务，单次内存缓冲不落盘。

### 本地构建

- **环境要求**：JDK 17+（推荐 Android Studio 内置 JBR 21）、Android SDK `36.1`（`minSdk 26`、`targetSdk 36`）
- **运行单测、Lint 与 Debug 构建**（Windows PowerShell）：

```powershell
$env:JAVA_HOME = '<你的 JDK 路径>'
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

- **签名 Release（R8）构建**：在仓库根目录创建 `keystore.properties`（已在 `.gitignore` 中忽略）：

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

> 若此前安装的是自行编译的 `debug` 包，因签名不同无法直接覆盖正式 Release 包，请先在 **设置 → 本地导出与 WebDAV 快照备份** 中导出 JSON，卸载旧包安装正式版后再导入恢复。

### 项目文档

- [实施计划 (docs/PLAN.md)](docs/PLAN.md)
- [视觉设计规范 (docs/DESIGN.md)](docs/DESIGN.md)
- [开发进展与里程碑 (docs/PROGRESS.md)](docs/PROGRESS.md)
- [协作与工程红线 (AGENTS.md)](AGENTS.md)

</details>

## 开源协议

本项目基于 [GNU General Public License v3.0 (GPLv3)](LICENSE) 开源。
