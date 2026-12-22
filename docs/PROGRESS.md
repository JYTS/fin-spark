# 溯流 · FinSpark 开发进展

> **主计划**：[docs/PLAN.md](./PLAN.md)
> **视觉基调**：[docs/DESIGN.md](./DESIGN.md)
> **维护约定**：开工前先读本文件对齐现状；每个里程碑或子阶段完成验证并收口时同步更新。

---

## 1. 当前快照

- **当前阶段**：Phase 1 — **M4（Spark AI 对话查账 + 受控批量变更审批与撤销 + 周期消费洞察）已完成实现、单测与复审收口**，已安装至真机待实网验收，确认后进入 **M5（系统级自动记账）**
- **当前状态**：已完成 M4 全链路——方案 A 品牌收口（`Spark AI` / `FinSpark`）、零 Schema 迁移复用 Room v1 `ai_chat_messages` 与 `ai_reports`、可自定义轻量滚动单会话记忆（默认本地保留 20 条 / 发模型携带 10 条，设置页与对话顶栏均可调且即时修剪）、4 个本地只读 Tool + 1 个提案专用 `propose_ledger_changes`（全 4 类数据变更：改流水/删流水/补录流水/分类与标签整理含合并标签，永不静默写库）、多轮 Tool Calling（4 轮 + `reasoning_content` 透传 + Round-1 非 Tool 摘要直传降级）、逐项依赖联动 Diff 审批卡 + 高危二次确认 + 会话内严序 LIFO 5 条冲突安全撤销、以及「洞察」子页（当期纯本地摘要/环比/拿铁因子/大额 Top 5 + 近 3–4 月宽回看窗疑似周期订阅 + 可选自定义关注点生成 AI 深度报告并缓存）
- **当前分支**：`main`（M0–M3 `e6a412b` 已推送 `origin/main`；M4-A `7f69251`/`62dec68`、M4-B `bf85ea6` 及修复、M4-C 已提交待最终复审闭环与推送）
- **构建基线状态**：已验证通过（`:app:testDebugUnitTest` **67/67**、`:app:lintDebug` **0 error**、`:app:assembleDebug` 成功产出 `app-debug.apk` 并已安装至真机 `659e2218`）

---

## 2. Phase 1 里程碑总览（M0–M5）

| 里程碑 | 目标摘要 | 状态 | 验收证据 |
| :--- | :--- | :--- | :--- |
| **M0** | Gradle Wrapper (`9.4.1`) + AGP 9.x Built-in Kotlin + `compileSdk 36.1` 骨架 + 基础编译/单测通 | 已完成（已推 `312a61e`） | `testDebugUnitTest` (3/3)、`lintDebug` (0 errors)、`assembleDebug`、Review `No findings` |
| **M1** | Room v1 Schema + 预置分类 + 手动极速记账键盘（含加减算式）+ Home 流水页 + Settings 分类/标签管理 | 已完成（已推 `05698fb`） | `testDebugUnitTest` (24/24)、`lintDebug` (0 errors)、M1-A/B/C Review 闭环、`medium_phone` API 36 模拟器浅/深色实机验收通过 |
| **M2** | Tink + DataStore 加密底座 + Stats 页（Vico + Compose 占比条 + 下钻）+ JSON/CSV/WebDAV 快照备份 | 已完成（含模拟器验收） | `testDebugUnitTest` (36/36)、`lintDebug` (0 errors)、`assembleDebug`、M2-A/B/C Review `No findings`、`medium_phone` API 36 模拟器浅/深色统计页、分类下钻与备份页实测通过（0 crash） |
| **M3** | 多模型 AI Profile 管理（默认 + 识图专用 + 思考强度 + 自动拉取 `/models`）与连通性测试 + `OpenAiCompatibleClient` + AI 文字/截图记账 + 预览确认入账卡 + 刘海屏适配 + AI 标签复用与可取消 | 已完成（真机验收通过，已推 `e6a412b`） | `testDebugUnitTest` (54/54)、`lintDebug` (0 errors)、`assembleDebug`、真机实测通过 |
| **M4** | `Spark AI` 3 段页（对话/记账/洞察）+ 4 只读 Tool + `reasoning_content` 透传 + 非 Tool 降级 + 4 类受控批量变更逐项审批（含高危确认与会话内严序 LIFO 撤销）+ 可自定义滚动单会话记忆 + 周期本地/AI 消费洞察（自定义关注点 + 缓存） | 已完成（已装真机待实网验收） | `testDebugUnitTest` (67/67)、`lintDebug` (0 errors)、`assembleDebug`、M4-A/B/C Review 闭环 |
| **M5** | 系统级自动记账（免 Root `NotificationListenerService` + 规则/AI 兜底 + `finspark://record` DeepLink） | 未开始 | - |

---

## 3. 当前待办 / 下次接力起点

- **下一步起点（M5，待真机验收 M4 并确认后启动）**：
  - 系统级自动记账：免 Root `NotificationListenerService`（微信/支付宝/云闪付/银行通知白名单 + 本地正则规则秒解 + 可选 AI 文本兜底 + 时间窗 `externalId` 去重 + 确认通知/确认卡，永不静默入库）+ `finspark://record` DeepLink 对接 `AutoAccounting`。
- **未验证项**：
  - 真实公网模型在真机（`659e2218`）上的多轮 Tool Calling 查账、批量修改审批与会话内撤销、自定义关注点 AI 深度报告端到端实测；真实 WebDAV 服务端按需实网验证。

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
