# 溯流 · FinSpark — 轻量原生安卓 AI 记账 App 实施计划（定稿）

> **仓库**：本地 `D:\gemini-work\fin-spark` ｜ 远端 `https://github.com/JYTS/fin-spark`（初始 `private`，Phase 1 完成后转 `public`）
> **包名**：`com.finspark.app` ｜ **状态**：已通过两轮独立架构审查（`No findings`），准备启动 M0

---

## 1. 产品目标与锁定范围

打造一款**轻量、本地优先、完全自用可控**的原生 Android 记账应用（**溯流 · FinSpark**）。

### 已锁定的产品边界
- **技术路线**：从零搭建干净的 **Kotlin + Jetpack Compose** 单模块轻分层骨架（借鉴开源项目精华，不背多账户/信用卡历史包袱）。
- **底层模型**：**极简收支流水**（支出 / 收入 + 一级分类 + 可选自由标签 + 备注），不做多账户余额与转账。
- **币种**：Phase 1 锁定**单币种人民币（CNY / `¥`）**。
- **存储与备份**：纯本地优先（Room/SQLite），零后端运维；支持本地 JSON 全量导出/恢复、CSV 导出与 WebDAV（如坚果云等 HTTPS 服务）快照备份。
- **网络策略**：严格 **HTTPS**（`usesCleartextTraffic="false"`），适配 GPT / DeepSeek 官方或常规 HTTPS 中转及 HTTPS WebDAV。
- **AI 接入**：App 内直连 OpenAI 兼容 API，支持保存多套模型配置（如 GPT / DeepSeek）并一键切换，单模型即可完整工作。
- **Phase 1 截图录入**：App 内通过系统相册选择器（`PickVisualMedia`，无需存储权限）选图；系统级“分享图片到 App（`ACTION_SEND`）”留待后续迭代。
- **分期边界**：
  - **Phase 1（M0–M5）**：手动极速记账 + 分类/标签管理 + 本地统计 + JSON/CSV/WebDAV 备份 + 多模型加密配置 + AI 文字/截图记账 + **AI 对话查账、受控批量修改/删除审批（Diff 预览卡 + 用户 Approve 事务执行）与周期消费报告/隐性洞察（M4）** + **系统级自动记账（免 Root 通知监听 + 本地规则/AI 兜底 + DeepLink 对接 AutoAccounting，M5）**。
  - **Phase 2**：微信/支付宝历史导出账单（CSV）批量导入 + 系统分享图片入账 + 可选无障碍屏幕捕获增强。

---

## 2. 本机环境事实与构建基线

- **Android Studio**：`D:\as`（`AndroidStudio2026.1.1`，内置 JBR **OpenJDK 21.0.10** 位于 `D:\as\jbr`）
- **Android SDK**：`D:\assdk`（已安装 `android-36.1`、Build-Tools `36.0.0 / 36.1.0 / 37.0.0`）
- **本地缓存 Gradle**：`%USERPROFILE%\.gradle\wrapper\dists\gradle-9.4.1-bin` 已就绪，M0 可直接配合 `D:\as\jbr` 初始化 Wrapper。
- **系统 PATH 注意**：默认 `java` 为 JDK 11 且未设 `ANDROID_HOME`，故 `local.properties` 显式写入 `sdk.dir=D\:\\assdk`，命令行构建统一使用：
  ```powershell
  $env:JAVA_HOME = 'D:\as\jbr'
  .\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
  ```
- **构建配置锁定**：
  - **Gradle 9.4.1 + AGP 9.0.x Built-in Kotlin**（不应用 `org.jetbrains.kotlin.android`，仅应用 `com.android.application`、`org.jetbrains.kotlin.plugin.compose`、`org.jetbrains.kotlin.plugin.serialization`、`com.google.devtools.ksp`）。
  - `compileSdk { version = release(36) { minorApiLevel = 1 } }`、`targetSdk = 36`、`minSdk = 26`（原生 `java.time`）。
  - `MainActivity` 启用 `enableEdgeToEdge()`，BottomSheet 与自定义键盘严格适配 `navigationBarsPadding()` 和 `imePadding()`。

### 核心依赖选型
| 层次 | 选型 | 说明 |
| :--- | :--- | :--- |
| UI & 导航 | Jetpack Compose (`BOM 2026.02.00`) + Material 3 + Navigation Compose | 兼容 `compileSdk 36.1` |
| 图表 | **Vico (`3.4.0`, `compose-m3`)** + 轻量 Compose 自定义水平占比条 | Vico 画日/月趋势图，Compose 自定义条画分类占比 |
| 本地数据库 | Room (`2.8.5` + KSP2, `exportSchema = true`) | 配置 `room.schemaLocation` 保留迁移历史 |
| JVM 数据库单测 | **Robolectric (`4.16`, `@Config(sdk = [35])`)** + `room-testing` + `MockWebServer` | 全量离线单测支持 |
| 依赖注入 | 手动 `AppContainer` | 零 Hilt/AGP9 耦合，轻量快速 |
| 敏感配置加密 | Jetpack DataStore + **Google Tink (`AES256_GCM` + Android Keystore)** | 替代已废弃的 `EncryptedSharedPreferences` |
| 网络 & JSON | OkHttp 4 + `kotlinx.serialization` + `ExifInterface` | AI 长超时客户端 + WebDAV (`XmlPullParser`) |

---

## 3. 核心包结构（`com.finspark.app`）

```text
app/src/main/java/com/finspark/app/
├── data/
│   ├── local/
│   │   ├── db/            # FinSparkDatabase, Entity, DAO, PrepopulateCallback
│   │   ├── prefs/         # TinkCryptoManager, EncryptedSettingsStore (DataStore)
│   │   └── backup/        # JsonBackupManager, CsvExporter, WebDavClient (XmlPullParser)
│   └── repository/        # TransactionRepository, CategoryRepository, AiRepository
├── domain/
│   ├── model/             # 纯 Kotlin 领域模型（金额统一 Long 分，Currency 锁定 CNY）
│   └── calculator/        # 键盘加减表达式求值、半开区间日期计算、内存时区分桶、消费模式统计
├── ai/
│   ├── client/            # OpenAiCompatibleClient (非流式 Chat/Vision/Tools + reasoning_content)
│   ├── image/             # ScreenshotProcessor (两阶段采样 + EXIF 旋转 + 短边/体积压缩)
│   ├── parser/            # 文本/截图记账 Prompt & 容错 JSON 解析器
│   ├── tools/             # 本地只读工具注册与调度器 (LedgerToolExecutor)
│   └── report/            # 周期消费报告 & 隐性消费洞察指标构造器
├── capture/               # M4: PaymentNotificationListener, RuleParser, DeepLinkParser
├── ui/
│   ├── theme/             # Material 3 主题与色彩
│   ├── navigation/        # 4 Tab 底部导航 + finspark://record DeepLink 路由
│   ├── ledger/            # 流水首页 + 极速记账 BottomSheet（手动键盘 / AI 文字 / AI 截图）
│   ├── stats/             # 本地实时统计页（Vico 趋势图 + Compose 分类水平占比条 + 分类下钻）
│   ├── ai/                # AI 助手页（单会话对话查账 + 周期消费报告/洞察 + 模型切换）
│   └── settings/          # 模型配置管理、一级分类/标签管理、自动记账开关、导出与 WebDAV 快照备份
└── FinSparkApp.kt         # AppContainer 组装与 Clock/ZoneId 注入
```

---

## 4. 数据库 Schema（Room v1）与安全契约

- **金额**：统一 `Long` 存“分”（`amountCents > 0`），严禁浮点计算。
- **时区与区间**：半开区间 `[startEpochMillis, endExclusiveEpochMillis)` + 注入 `Clock`/`ZoneId`，日/周（ISO 周一起）/月分桶在 Kotlin 领域层统一完成。
- **表结构与索引**：
  - `categories` (`id`, `name`, `type`, `iconKey`, `colorArgb`, `sortOrder`, `isArchived`) — `UNIQUE(type, name)`；新建同名已归档分类时提示直接恢复。
  - `transactions` (`id`, `amountCents`, `type`, `categoryId` FK `RESTRICT`, `note`, `occurredAt`, `createdAt`, `updatedAt`, `source`, `rawContent`, `externalId`) — 索引 `(occurredAt)`、`(categoryId, occurredAt)`、`(type, occurredAt)`、`UNIQUE(externalId)`；写入校验 `type == category.type`、`externalId = trim().ifBlank { null }`；`AI_IMAGE` 严禁将图片 Base64 存入 `rawContent`。
  - `tags` (`id`, `name` `UNIQUE`) & `transaction_tags` (PK `(transactionId, tagId)` 双向 `CASCADE`，额外索引 `(tagId)`).
  - `ai_reports` (`id`, `reportType`, `periodStart`, `periodEnd`, `markdownContent`, `modelName`, `createdAt`) — `UNIQUE(reportType, periodStart, periodEnd)`（重生成按同周期 Upsert 覆盖）。
  - `ai_chat_messages` (`id`, `sessionId`, `role`, `content`, `toolSummary`, `createdAt`) — 索引 `(sessionId, createdAt)`。
- **安全与备份隔离**：
  - `android:allowBackup="false"`、`android:usesCleartextTraffic="false"`、`data_extraction_rules.xml` 与 `backup_rules.xml` 显式排除 Tink keyset 与加密 DataStore。
  - Keystore 解密异常时温和清空损坏凭据并提示重填，不崩溃；严禁把 `Authorization` Header / API Key / WebDAV 密码写入 Logcat。

---

## 5. AI 协议（GPT + DeepSeek 兼容）与防幻觉设计

- **客户端**：AI 独立 OkHttp 超时 `connect=15s / write=30s / read=120s / call=150s`；默认不盲传 `temperature`/`max_tokens`/`response_format`；多轮 Tool Calling 原样透传 `reasoning_content`（兼容 `deepseek-reasoner`）；Phase 1 统一 `stream = false` 保稳定。
- **AI 记账（文字/截图）**：截图经 `PickVisualMedia` + 两阶段 `inSampleSize` + `ExifInterface` + 短边 `<= 1024px` / 总像素 `<= 4M` / JPEG `<= 1.5MB` 压缩；无 Vision 模型给清晰提示与快捷切换；解析结果必经**可编辑预览确认卡**再入库。
- **AI 对话查账**：4 个本地只读 Tool（`get_period_summary` / `search_transactions` / `get_trend_series` / `get_spending_patterns`），所有金额统一以**元字符串**（`"28.50"`）进出，`BigDecimal` 转分；最多 4 轮 Tool Calling；上下文滑动窗口最近 10 条消息；不支持 `tools` 的接口自动降级为近 3 个月摘要 JSON 直传模式。
- **`get_spending_patterns` 确定性规则**（上限 366 天）：备注归一化（`trim().lowercase()` 去尾部数字/标点）；拿铁因子（`<= 50` 元且出现 `>= 4` 次）；疑似订阅（跨 `>= 2` 自然月、间隔 25–35 天、金额波动 `<= 5%` 且 `>= 5` 元）；单笔 Top 10。

---

## 6. 备份与 WebDAV 协议

- **JSON 全量备份**：仅含核心账本业务数据（`categories`, `tags`, `transactions`, `transactionTags`，不含 API Key、WebDAV 密码及 AI 缓存）；校验后在 `withTransaction` 内按子到父清空再按父到子保留 ID 回填。
- **CSV 导出**：UTF-8 BOM（兼容 Excel）。
- **WebDAV**：上传前 `MKCOL` 建目录；时间戳快照 `finspark_backup_YYYYMMDD_HHmmss.json`；空库上传拦截确认；`PROPFIND` + `XmlPullParser` 列举远端快照。

---

## 7. Phase 1 里程碑（M0–M5）

- **M0**：Gradle Wrapper (`9.4.1`) + AGP 9.x Built-in Kotlin + `compileSdk 36.1` 骨架 + 基础编译/单测通。
- **M1**：Room v1 Schema + 预置分类 + 手动极速记账键盘（含加减算式）+ Home 流水页 + Settings 分类/标签管理 UI（含归档与同名恢复）。
- **M2**：Tink + DataStore 加密底座 + Stats 页（Vico 趋势图 + Compose 分类占比条 + 下钻）+ JSON/CSV/WebDAV 快照备份。
- **M3**：多模型 AI Profile 管理（默认模型 + 可选识图专用模型）与连通性测试 + `OpenAiCompatibleClient` + AI 文字/截图记账 + 可编辑预览确认入账卡。
- **M4**：AI 对话查账（4 个本地只读 Tool + `reasoning_content` 透传 + 非 Tool 降级）+ **受控数据批量修改/删除提案（变更前后 Diff 预览卡 + 用户逐项勾选 Approve 后原子事务执行，永不静默写库）** + 周报/月报/隐性洞察报告生成与缓存。
- **M5**：**系统级自动记账** — 免 Root `NotificationListenerService`（微信/支付宝/云闪付/银行通知白名单 + 本地正则规则秒解 + 可选 M3 AI 文本解析兜底 + 时间窗 `externalId` 去重 + 确认通知/确认卡，永不静默入库）+ `finspark://record` DeepLink（无缝对接 `AutoAccounting`）。

### Phase 2（后续迭代）
- 微信/支付宝 CSV 历史账单导入 + 系统分享图片入账（`ACTION_SEND`）+ 可选无障碍服务增强。
