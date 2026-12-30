# 溯流 · FinSpark 开发进展

> **主计划**：[docs/PLAN.md](./PLAN.md)
> **视觉基调**：[docs/DESIGN.md](./DESIGN.md)
> **维护约定**：开工前先读本文件对齐现状；每个里程碑或子阶段完成验证并收口时同步更新。

---

## 1. 当前快照

- **当前阶段**：Phase 2 — **`v0.3.3` 已发布（全入口统一自动去重与双向核销升级）**
- **当前状态**：已完成 `v0.1.0`–`v0.3.3` 开源发布（https://github.com/JYTS/fin-spark）；`v0.3.3`（`versionCode = 7`）以**零 DB 迁移**（保持 Room v3）落地全入口统一去重引擎 `DuplicateMatcher`、持久化分槽位墓碑额度与全入口（通知捕获 / AI 截图与文字 / 手动极速键盘 / 通知栏 `RemoteInput` / DeepLink / 待确认箱 / 设置页）双向去重核销，3 个阶段全部经独立 Code Review `No findings` 闭环，并在真机 `659e2218` 完成 R8 Release 无损覆盖实测与数据还原。
- **当前分支**：`main`（已真机无损覆盖安装并推送 `origin/main` 与 tag `v0.3.3`）
- **构建基线状态**：已验证通过（`:app:testDebugUnitTest` **192/192**、`:app:lintDebug` **0 error**、`:app:assembleRelease` R8 v2 签名包 **3.41 MB** 真机 `659e2218` 无损覆盖安装 `versionName=0.3.3` / `versionCode=7` **0 crash**）

---

## 2. Phase 1 里程碑总览（M0–M5）

| 里程碑 | 目标摘要 | 状态 | 验收证据 |
| :--- | :--- | :--- | :--- |
| **M0** | Gradle Wrapper (`9.4.1`) + AGP 9.x Built-in Kotlin + `compileSdk 36.1` 骨架 + 基础编译/单测通 | 已完成（已推 `312a61e`） | `testDebugUnitTest` (3/3)、`lintDebug` (0 errors)、`assembleDebug`、Review `No findings` |
| **M1** | Room v1 Schema + 预置分类 + 手动极速记账键盘（含加减算式）+ Home 流水页 + Settings 分类/标签管理 | 已完成（已推 `05698fb`） | `testDebugUnitTest` (24/24)、`lintDebug` (0 errors)、M1-A/B/C Review 闭环、`medium_phone` API 36 模拟器浅/深色实机验收通过 |
| **M2** | Tink + DataStore 加密底座 + Stats 页（Vico + Compose 占比条 + 下钻）+ JSON/CSV/WebDAV 快照备份 | 已完成（含模拟器验收） | `testDebugUnitTest` (36/36)、`lintDebug` (0 errors)、`assembleDebug`、M2-A/B/C Review `No findings`、`medium_phone` API 36 模拟器浅/深色统计页、分类下钻与备份页实测通过（0 crash） |
| **M3** | 多模型 AI Profile 管理（默认 + 识图专用 + 思考强度 + 自动拉取 `/models`）与连通性测试 + `OpenAiCompatibleClient` + AI 文字/截图记账 + 预览确认入账卡 + 刘海屏适配 + AI 标签复用与可取消 | 已完成（真机验收通过，已推 `e6a412b`） | `testDebugUnitTest` (54/54)、`lintDebug` (0 errors)、`assembleDebug`、真机实测通过 |
| **M4** | `Spark AI` 3 段页（对话/记账/洞察）+ 4 只读 Tool + `reasoning_content` 透传 + 非 Tool 降级 + 4 类受控批量变更逐项审批（含高危确认与会话内严序 LIFO 撤销）+ 可自定义滚动单会话记忆 + 周期本地/AI 消费洞察（自定义关注点 + 缓存）+ 杂志简报风洞察/Markdown 渲染/IME 适配 | 已完成（已推 `7fc9f04`） | `testDebugUnitTest` (70/70)、`lintDebug` (0 errors)、`assembleDebug`、M4-A/B/C & Polish Review 闭环 |
| **M5** | 系统级自动记账（Room v2 `pending_captures` + 20+ 银行/电商/自定义 App + 分级跨源去重与智能补全 + 可选高置信自动入账带撤销/修改 + `finspark://record` DeepLink） | 已完成（含模拟器与真机联调） | `testDebugUnitTest` (103/103)、`lintDebug` (0 errors)、`assembleDebug`、多轮 Review 闭环、API 36 模拟器 5 项 E2E 全通 + 真机 `659e2218` 已安装验证 |
| **v0.2.0** | 零打断记账体验（方案 A+C）：融合保活的常驻快捷条（`VISIBILITY_SECRET`）+ `RemoteInput` 一句话记（原子双向去重+撤销）+ 透明半屏速记弹窗 & `ACTION_SEND` 分享识图 + 按需 `takeScreenshot()` 无障碍服务 + 控制中心磁贴 + 每晚补记提醒 + 设置页 | 已发布（GitHub Release `v0.2.0`） | v0.2-A (`08ed4ce`) / v0.2-B (`6122f4a`) / v0.2-C (`655bd4a`) + review 收口 (`8dabdd9`)：`testDebugUnitTest` (118/118)、`lintDebug` (0 errors)、R8 Release **3.38 MB**、`emulator-5554` 冒烟 **0 crash** |
| **v0.2.1** | HyperOS 常驻快捷条全宽芯片卡片 & 「FinSpark 截屏记」磁贴 + AI/速记中文 IME 输入错位修复 + 统计/洞察周期切换金额闪烁修复 + 统计页横竖屏左右滑动切周期（防误触阈值、橡皮筋阻尼、快速滑出/滑入过渡） | 已发布（GitHub Release `v0.2.1`） | `685b0c7`..`c749538`：`testDebugUnitTest` (121/121)、`lintDebug` (0 errors)、R8 Release **3.24 MB**、真机 `659e2218` 实测验收通过（0 crash） |
| **UI 升级** | 方案 A（净白翡翠 × 琥珀点缀）高对比中性底板 + 鲜明柔彩分类图标全站打通 + 首页「分类彩环 ⇄ 月度消费热力图」双态浅色 Hero 卡（`<5%` 极小分类自动合并「其他」、统计单柱对齐方案 A）+ 中性支出金额色 | 已合并（PR #1 → `61084ee`） | `5246577` + `1198419` + `fed9b8e`：`testDebugUnitTest` (**129/129**)、`lintDebug` (0 errors)、`assembleDebug`、Review `No findings`、`emulator-5554` 浅/深色验收 **0 crash** |
| **周期固定 + 统计 v3 + 12 色分类** | Room v2→v3（`isPeriodicFixed` / `isPeriodicFixedDefault`，内置 `居住`/`工资`）+ 备份/CSV 兼容 + 首页默认折叠固定卡 + Hero 彩环含固定/热力图不含固定 + 统计页 v3（顶栏固定 `支出\|收入\|结余` + 下拉口径 `全部/仅日常/仅固定`）+ 记账胶囊联动 + 12 色 Vivid-Soft 配色与分类配色选择器（新增 `software`/`subscription` 图标） | 已完成并已推 `main` | `dfd8cbe` + `5539340`：`testDebugUnitTest` (**136/136**，含 `v1→v2→v3` 迁移链与防撞色测试)、`lintDebug` (0 errors)、R8 Release 真机 `659e2218` 无损覆盖安装验收 **0 crash** |
| **Setup & Guide（新手向导与配置中心）** | 首次按需分流向导（Step 0 选场景 → 通知快捷与双磁贴 → 自动保活与侧载受限排坑 → AI 双路径分流 [无 Key 引导 DeepSeek + 一键推荐 `ds-flash-low`] → 就绪总览与 4 大隐藏技巧）+ 设置页顶部进度卡 + 空账本引导 + 常驻「配置中心与使用指南」（实时体检清单 + 可展开 FAQ/技巧） | 已合并（PR #2） | `c43c240`..`b85f783` + PR 评审修复：`testDebugUnitTest` (**148/148**)、`lintDebug` (0 errors)、`assembleDebug`、两轮 Review 均 `No findings`、`medium_phone` API 36 模拟器浅/深色 E2E（首次自动弹窗/Step 0–4/空 Key 校验/冷重启防重弹/配置中心与指南）**0 crash** |
| **v0.3.0** | 整合 PR #1（方案 A 主题 + 双态 Hero）+ 周期固定分层（Room v3）+ 统计页 v3 + 12 色分类配色 + PR #2（Setup & Guide 新手向导与配置中心）+ AI 周期固定口径与提案审批卡全链路修复 + MIT `LICENSE` & 新版 `README.md` | 已发布（GitHub Release `v0.3.0`） | `0599a0f` + release：`testDebugUnitTest` (**154/154**)、`lintDebug` (0 errors)、R8 Release **3.34 MB**（v2 签名）、真机 `659e2218` 无损覆盖安装 + 真实模型提案卡生成/批准/LIFO 撤销还原验收 **0 crash** |
| **v0.3.1** | 统计分析页「支出」默认口径改为「仅日常」（「收入」保持「全部」，跨 Tab 独立保留）+ 全局 AI 持久化规则与记忆（全链路注入 + 多入口弹窗 + AI 对话 `ADD_AI_RULE` 审批卡与跨存储补偿撤销）+ `README.md` / `SetupGuideHubScreen` 同步 | 已发布（GitHub Release `v0.3.1`） | `34ae4c7` → `f428eaa` → `d421dd1`（两轮独立 Code Review 闭环）：`testDebugUnitTest` (**161/161**)、`lintDebug` (0 errors)、R8 Release **3.37 MB**（v2 签名）、API 36 模拟器 5 图验收 + 真机 `659e2218` 无损覆盖安装 **0 crash** |
| **v0.3.2** | 合入 `fix/config-lint-audit` 配置/Lint 清零与深度审计修复（移除未用 Vico 依赖、WebDAV/CSV/Keystore 加固、通知/周期固定/AI HTTP 与 ViewModel 竞态修复）+ 切换 GNU GPLv3 + 禁用 `dependenciesInfo` + Fastlane `en-US`/`zh-CN` 元数据与 `512×512` 图标 | 已发布（GitHub Tag `v0.3.2`） | `44a15cb`：`testDebugUnitTest` (**170/170**)、`lintDebug` (**0 error / 6 warning**)、R8 Release **3.36 MB**（v2 签名，无 `0x504b4453`）、真机 `659e2218` 无损覆盖安装 `versionName=0.3.2` / `versionCode=6` **0 crash** |
| **v0.3.3（全入口统一自动去重）** | 零 DB 迁移落地纯领域 `DuplicateMatcher`（时间精度对称区间 + 中文泛化/活动词/商户冲突防误杀 + 多笔 1-to-1 贪心认领）+ `pending_captures` 双槽位墓碑（A1 用户记账后 3 分钟无冲突静默去重，Layer 2A/2B 隔离）+ 通知/AI 截图与文字/手动极速键盘/`RemoteInput` 速记/DeepLink/待确认箱全覆盖双向核销与对比补全 + 跨源短窗扩至 `0/10/15/30/60s`（默认 30s） | 已发布（GitHub Tag `v0.3.3`） | `8830c50`→`eb75698` / `98d6107`→`09f0097` / `b21a2e9`→`b3a262e`（三阶段独立 Review 均 `No findings`）：`testDebugUnitTest` (**192/192**)、`lintDebug` (**0 error**)、R8 Release **3.41 MB**（`versionName=0.3.3` / `versionCode=7`）真机 `659e2218` 无损覆盖实测设置/手动3分钟防重更新/待确认冲突对比合并并还原 **0 crash** |

---

## 3. 当前待办 / 下次接力起点

- **下一步起点**：
  1. **真机端到端验收（全入口去重）**：安装最新构建到真机实测「先下拉截屏记 → 延迟微信/银行通知静默去重」「先银行自动入账 → 下拉截屏一键更新补全原记录」「多笔账单长截图默认取消勾选已入账项」「手动记账 3 分钟防手滑弹窗与自动核销待确认通知」。
  2. **F-Droid / IzzyOnDroid 上架**：在 GitHub Releases 上传 Release APK 并推进 IzzyOnDroid Issue（Codeberg）与 F-Droid `fdroiddata` MR。
  3. **可选扩展**：如后续有季付/年付需求，可规划归属月与按月分摊（Amortization）以及周期自动入账模板。
- **未验证项**：
  - 真实微信/支付宝/银行推送通知与下拉截屏混用可在日常使用中继续观察反馈（核心逻辑与真机设置/手动 3 分钟防重/待确认箱冲突合并均已实测通过）；真实 WebDAV 服务端按需实网验证。

---

## 4. 偏差与关键决策记录

| 日期 | 事项 | 决策 / 原因 |
| :--- | :--- | :--- |
| 2026-12-22 | 进展文档维护机制 | 采用 `docs/PROGRESS.md` + `AGENTS.md` 常驻规则维护，避免 Skill 漏触发与过度设计。 |
| 2026-12-22 | 工具链与依赖基线 | 对齐本机缓存 AGP `9.2.1`、Kotlin `2.2.10`、Compose BOM `2026.02.01`，配合 Gradle `9.4.1`、KSP `2.3.6`、Room `2.8.5`、Navigation Compose `2.9.8`、Robolectric `4.16` 验证全通。 |
| 2026-12-22 | 品牌与桌面命名 | 桌面启动名（`app_name`）固定为英文 `FinSpark`；应用内与文档中文名弃用「灵账」，统一改为 `溯流`。 |
| 2026-12-22 | 日期选择交互简化 | 经 M1 实机验收反馈，移除「今天/昨天/日历」中转弹窗，改为点击日期胶囊一步直达系统日历 `DatePickerDialog`（`05698fb`）。 |
| 2026-12-22 | Vico 版本对齐 `compileSdk 36.1` | 实测 `vico:compose-m3:3.4.0` 及其传递的 Compose `1.12.1` 强制要求 `compileSdk 37`，故锁定兼容 `compileSdk 36.1` 的 **`vico:compose-m3:3.0.3`**，配合 `tink-android:1.24.0`、`datastore-preferences:1.3.0`、`okhttp:4.12.0` 全通。 |
| 2026-12-22 | 统计分析页 v2 交互升级 | 按用户验收反馈升级为：按周（直接写日期）/按月（ISO 自然周段）/按年（12月）；`支出/收入/对比` 可选三段切换（对比高对比绿收暖橙支 + 选柱联动总览）；顶部分类多选胶囊与展开面板；底部无抽屉智能切换内联明细；原生 Compose `StatsBarChart` 支持动态 `Long` 纵坐标、分档渐变、多选堆叠彩柱及真实横屏全屏。C9 自定义日期范围留待后续迭代。 |
| 2026-12-22 | M3 产品边界与 M4/M5 顺序调整 | 经 `/grill-me` 锁定：AI 模型管理与切换统一放设置页（默认模型 + 可选识图专用模型），底栏 AI 页不放模型切换；单张选图、单/多笔预览确认卡、分类先匹配后提议新建/恢复；同时按用户优先级将 **AI 对话查账 + 受控批量修改审批 + 消费报告** 提前为 **新 M4**，系统级自动记账顺延至 **新 M5**。 |
| 2026-12-23 | M4 品牌收口、可配置滚动记忆与 LIFO 撤销 | 经 `/grill-me` 锁定：App 主视觉收口为 `FinSpark` / `Spark AI`；AI Tab 默认进「对话」，三段切换「对话 \| 记账 \| 洞察」；采用可自定义上限的轻量滚动单会话记忆（默认保留 20 条 / 带入上下文 10 条，设置页与对话顶栏即时修剪）；全 4 类受控批量变更均走逐项依赖联动 Diff 卡 + 删除/≥10 项二次确认 + 会话内严序 LIFO 5 条冲突安全撤销；洞察页结合近 3–4 月宽回看窗识别疑似订阅，并支持自定义关注点生成缓存 AI 深度报告。 |
| 2026-12-23 | M5 系统级自动记账边界与测试钩子 | 经 `/grill-me` 锁定：默认混合确认模式（系统通知点入可编辑确认卡 + 待确认箱/首页横幅），可选开启通知栏快捷按钮（默认关；疑似重复永不给快捷按钮）；4 组白名单（微信/支付宝/云闪付/银行与短信），本地正则优先 + 可选 AI 文本兜底（默认关）；设置页不放测试工作台 UI，仅 Debug 包内允许 `com.android.shell` 带 `finspark_test_` tag 映射测试来源。 |
| 2026-12-23 | 视觉对比度与色彩层次待优化 | 用户反馈当前全页偏单绿、对比度偏低易审美疲劳，记录至 M5 后统一规划色彩层次拉开与提亮。 |
| 2026-12-23 | M5 白名单扩充与自定义监听 App | 按真机反馈补齐 20+ 家主流银行/信用卡 App、新增「电商与生活服务」组（美团/京东/拼多多/抖音/淘宝/12306/携程/饿了么/滴滴，严格要求支付动词+货币符号且过滤促销/物流/社交通知），并基于 `<queries>` + `InstalledAppScanner` 新增自定义已安装 App 选择器（支持手动输入包名）。 |
| 2026-12-23 | M5 分级跨源去重与可选自动入账 | 按用户决策修订 `AGENTS.md`：允许显式开启「本地规则高置信 + 非疑似重复」自动入账（默认关、不限金额、强制发带「撤销/修改」通知；AI 兜底/DeepLink/疑似重复仍待确认）；跨源短窗口默认 `10 秒`（可选 `关闭/10/15/30 秒`），窗口内自动合并并用微信/支付宝/美团等更具体的商户与分类补全先到的银行短信记录，`10s~3 分钟` 仍标黄人工核对。 |
| 2026-12-24 | 后台保活、性能优化与 v0.1.0 开源发布 | 新增后台保活第 1+2 档（实时连接状态/断连重连/电池优化/HyperOS 自启动引导 + 默认关静默前台服务）；完成主线程卸载与 Compose 性能优化（`105/105` 单测全过、Lint `0 error`）；配置本地签名与 R8 Release 包（3.34 MB，v2 签名校验通过），补齐 `README.md`，发布 GitHub Release `v0.1.0` 并转为 Public 仓库。 |
| 2026-12-25 | v0.2.0 零打断记账体验（方案 A + C） | 经 `/grill-me` 与交互式 UI 预览确认：合并保活与常驻快捷条（共享 `60_001`、`VISIBILITY_SECRET`）；`RemoteInput` 一句话记走 `PendingCaptureRepository` 同把 `mutex` 原子双向去重（单笔非重复直入带撤销回执，疑似重复与 AI 多笔拦截待确认）；新增 `ACTION_SEND` `content://` 分享截图自动识图 + 默认关闭的纯按需 `QuickScreenshotAccessibilityService`（不读屏幕文字、不监听后台、内存单次缓冲不存相册）；控制中心单磁贴 + `setAndAllowWhileIdle` 每晚补记提醒；版本号升至 `0.2.0` (`versionCode = 2`)。 |
| 2026-12-26 | v0.2.1 体验修复与统计交互打磨 | 针对真机体验反馈收口：升级通知渠道 `finspark_quick_bar_v2` 并改用纯全宽 `RemoteViews` 解决 HyperOS 折叠与裁切，新增「FinSpark 截屏记」控制中心磁贴；AI 与速记文本框改为同步 Compose `mutableStateOf` 消除中文 IME 错位；统计/洞察 ViewModel 为查询流绑定 key 丢弃过期发射，消除切周期金额闪动；统计页主体与横屏全屏图表新增左右滑动切周期（屏宽 28% / `64dp + 950dp/s` 防误触阈值、同步阻尼跟手、`75ms/155ms` 方向滑出滑入）；版本号升至 `0.2.1` (`versionCode = 3`)。 |
| 2026-12-26 | 视觉色彩层次升级（方案 A + 双态 Hero 卡） | 经交互式效果图预览确认：采用净白冷灰底板（浅 `#ECEFF3` / 深 `#0A0D10`）+ 翡翠青主色 + 暖琥珀第二强调色（待确认横幅/AI 徽标/待审批）+ 中性支出/翡翠收入；全站打通 `CategoryColorPalette` 鲜明柔彩图标（含统计页 `StatsChartPalette` 联动）；首页总览升级为「分类彩环（默认，`<5%` 合并「其他」）⇄ 月度消费热力图」双态浅色 Hero 卡（`HomeHeroCalculator` 纯 `Long` 运算 + `EncryptedSettingsStore` 本地持久化）。 |
| 2026-12-26 | 周期固定分层（Room v3）、统计页 v3 与 12 色分类配色 | 经交互式预览确认并合并 PR #1（`61084ee`）后落地：Room v2→v3 新增 `isPeriodicFixed` / `isPeriodicFixedDefault`（内置 `居住`/`工资` 默认固定，AI/自动捕获/速记自动继承，JSON 向后兼容，CSV 末尾追加列）；首页彩环含固定、热力图仅日常，新增默认折叠「本月固定 (N)」卡；统计页顶栏固定 `支出 \| 收入 \| 结余`（支出周/月/年，收入月/年，结余按年双柱锁全部），口径收进右上下拉 `全部/仅日常/仅固定`；扩展 `CategoryColorPalette` 至 12 套无撞色 Vivid-Soft 色系，新增 `software`/`subscription` 图标并在分类编辑弹窗加入 12 色选择器（复用 `colorArgb` 零迁移）。 |
| 2026-12-26 | 新手向导与配置中心（Setup & Guide） | 因暂无存量老用户，移除老用户静默跳过判断，全新安装直接进 Step 0 按需分流（仅存 `setup_guide_completed_v1`）；AI 步骤提供「还没有 API Key / 已有 API Key」切换，前者分 3 步引导至 DeepSeek 开放平台并一键推荐 `ds-flash-low`（`deepseek-flash` + 思考强度 `low` + 支持识图）；向导严格不自动开启无确认入账或 AI 文本兜底。 |
| 2026-12-26 | 修复 AI 声称已提交提案但未弹出审批卡片 | 从协议层、工具层、编排层与 UI 层闭环修复：`OpenAiCompatibleClient` 兼容缺失 `id` 的 `tool_call`、透传 `extra_content` 并支持旧式 `function_call`；`AiRecordParser` 支持 `元` 后缀；`LedgerToolExecutor` 新增账本分类/标签元数据注入、字段别名容错（`id`/`amount_yuan`/`category`/`tags`、字符串化 `operations`、`#id`）与引用新标签时自动合成可勾选前置 `CREATE_TAG` 依赖项；`AiChatViewModel` 将 `MAX_TOOL_ROUNDS` 提至 6、注入分类/标签清单与硬约束，并增加 1-Shot 幻觉自纠（检测到口头声称已提交提案却无提案对象时自动纠偏）及兜底警示；`AiChatContent` 将审批卡片拆为独立 `LazyColumn` item 并修复自动滚动。`:app:testDebugUnitTest` **154/154**、`:app:lintDebug` **0 error**、`:app:assembleRelease` 通过，并在真机 `659e2218` 真实模型下完成「生成提案审批卡 → 批准执行 → LIFO 撤销还原」实测通过（0 crash，测试后账本完全恢复）。 |
| 2026-12-29 | 统计默认「仅日常」与 AI 持久化规则/记忆 | 1) `StatsViewModel`：统计页「支出」默认口径由 `全部` 改为 `仅日常`（「收入」因工资默认固定保持 `全部`，「结余」锁 `全部`），`expenseScope`/`incomeScope` 跨 Tab 独立保留并保留下拉切换，首页不受影响。2) 全局 AI 持久化规则：`EncryptedSettingsStore` 存储最多 20 条/120 字规则（去重/清洗/启停开关），经 `AiCustomRulePromptFormatter` 全链路注入 AI 截图/文字记账、`RemoteInput` 速记兜底、通知自动捕获 AI 兜底、Spark AI 对话（工具/降级双模式）与消费洞察；新增复用弹窗 `AiCustomRulesDialog`（AI Tab 顶栏、AI 记账输入区与 `QuickRecordBottomSheet`、`设置 → AI 模型配置` 均可管理）；Spark AI 对话支持 `ADD_AI_RULE` 经提案审批卡确认新增与冲突安全撤销。`:app:testDebugUnitTest` **159/159**、`:app:lintDebug` **0 error**、`:app:assembleDebug` 通过（后续 `v0.3.1` 补齐两轮 Review 闭环并达 **161/161**；待真机核验真实模型对自定义规则的遵循效果）。 |
| 2026-12-29 | 开源协议切换为 GPLv3 | 将根目录 `LICENSE` 由 MIT 切换为 GNU GPLv3 并同步更新 `README.md` 徽章与说明，防止闭源换皮分发；历史已发布版本（`v0.1.0`–`v0.3.0`）保留原发布协议。 |
| 2026-12-29 | F-Droid / IzzyOnDroid 分发适配（`feature/fdroid-distribution`） | 基于 `ba6ca00`（已含 `fix/config-lint-audit` 审计修复与移除未使用 Vico 依赖）禁用 `dependenciesInfo`（移除 Google Play `DependencyInfoBlock`），版本升至 `0.3.2`（`versionCode = 6`）；因本机仅安装 `android-36.1` SDK，保留 `compileSdk = 36.1`；新增 `fastlane/metadata/android/`（`en-US` / `zh-CN` 文案、`changelogs/6.txt` 含审计修复摘要、512×512 `icon.png` 及 5 张截图）并同步更新 `README.md`。验证：`:app:testDebugUnitTest` **170/170**、`:app:lintDebug` **0 error / 6 warning**、`:app:assembleRelease` **3.36 MB**（v2 签名通过，`0x504b4453` 已移除）；待真机验收后推送发布 `v0.3.2`。 |
| 2026-12-30 | 全入口统一自动去重与双向核销 | 解决通知漏捕与下拉「截屏记」/手动速记混用导致的重复处理痛点：保持 Room v3 零 DB 迁移，引入纯领域 `DuplicateMatcher`（`EXACT_SECOND`/`MINUTE_ONLY`/`DATE_ONLY` 对称区间距离 + 中文泛化备注/活动词/商户冲突保护 + 多笔 1-to-1 贪心认领）与 `pending_captures` 双槽位墓碑（单笔交易限 1 次主支付/电商源 + 1 次银行/短信源静默核销，复用原通知 `externalId` 保留 >5m 重放幂等，备份恢复自动清理）；严格隔离 Layer 2A（用户主动记账后 3 分钟静默去重，不受短窗关闭影响）与 Layer 2B（通知↔通知短窗扩至 `0/10/15/30/60s` 默认 `30s`）；全链路接入 AI 截图/文字（单笔推荐更新/忽略、多笔默认跳过已入账、极速编辑提交前强制重查、全量跳过不写库不建标签）、手动极速键盘（防抖检测 + 极速保存 3 分钟高置信确认框 + 透传 `keepOpen`/`isPeriodicFixed` + 自动核销待确认）、`RemoteInput` 速记（仅命中待确认时原子入账并核销撤回通知）及待确认箱（监听账本变化实时对比冲突 + 一键合并补全）。经两轮 Plan Review + 三阶段 Code Review 全 `No findings` 闭环，`:app:testDebugUnitTest` **192/192**、`:app:lintDebug` **0 error**、`:app:assembleDebug` 通过。 |
