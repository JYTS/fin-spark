# 溯流 · FinSpark 开发进展

> **主计划**：[docs/PLAN.md](./PLAN.md)
> **视觉基调**：[docs/DESIGN.md](./DESIGN.md)
> **维护约定**：开工前先读本文件对齐现状；每个里程碑或子阶段完成验证并收口时同步更新。

---

## 1. 当前快照

- **当前阶段**：Phase 1 — **M3 已完成实现、单测与复审收口**，已安装至真机待实网验收，确认后进入 **新 M4（AI 对话查账 + 受控批量修改审批 + 消费报告）**
- **当前状态**：已完成 M3 全链路——`INTERNET` 权限补齐、Tink 加密多模型 Profile（默认模型 + 可选识图专用模型 + `reasoning_effort` 思考强度配置）、`OpenAiCompatibleClient`（HTTPS/禁重定向/可取消异步请求/自动拉取 `/models`/预留 M4 Tool Calling 与 `reasoning_content`）、2026 主流官方预设模型（`gpt-5.6-luna` / `deepseek-flash` / `gemini-3.8-flash`）、全页刘海/挖孔屏安全区适配、`ScreenshotProcessor`（流式 20MB 保护/全 8 种 EXIF/1.5MB 压图）、`AiRecordParser`（纯 `BigDecimal` 转分 + 分类先匹配后提议）、Room 批量原子事务入库、设置页 AI 模型配置与连通性测试、首页 `+` 弹窗与底栏「AI」Tab 双入口文字/截图记账与可编辑预览确认卡
- **当前分支**：`main`（M0–M2 与统计页 v2 `e11b234`、M3 主体 `e3ce1ac` 已推送 `origin/main`；M3 实机体验增强（`/models` 自动拉取、刘海屏修复、`reasoning_effort` 思考强度与 2026 模型预设）已提交待复审与推送）
- **构建基线状态**：已验证通过（`:app:testDebugUnitTest` **54/54**、`:app:lintDebug` **0 error**、`:app:assembleDebug` 成功产出 `app-debug.apk` 并已安装至真机 `659e2218`）

---

## 2. Phase 1 里程碑总览（M0–M5）

| 里程碑 | 目标摘要 | 状态 | 验收证据 |
| :--- | :--- | :--- | :--- |
| **M0** | Gradle Wrapper (`9.4.1`) + AGP 9.x Built-in Kotlin + `compileSdk 36.1` 骨架 + 基础编译/单测通 | 已完成（已推 `312a61e`） | `testDebugUnitTest` (3/3)、`lintDebug` (0 errors)、`assembleDebug`、Review `No findings` |
| **M1** | Room v1 Schema + 预置分类 + 手动极速记账键盘（含加减算式）+ Home 流水页 + Settings 分类/标签管理 | 已完成（已推 `05698fb`） | `testDebugUnitTest` (24/24)、`lintDebug` (0 errors)、M1-A/B/C Review 闭环、`medium_phone` API 36 模拟器浅/深色实机验收通过 |
| **M2** | Tink + DataStore 加密底座 + Stats 页（Vico + Compose 占比条 + 下钻）+ JSON/CSV/WebDAV 快照备份 | 已完成（含模拟器验收） | `testDebugUnitTest` (36/36)、`lintDebug` (0 errors)、`assembleDebug`、M2-A/B/C Review `No findings`、`medium_phone` API 36 模拟器浅/深色统计页、分类下钻与备份页实测通过（0 crash） |
| **M3** | 多模型 AI Profile 管理（默认 + 识图专用 + 思考强度 + 自动拉取 `/models`）与连通性测试 + `OpenAiCompatibleClient` + AI 文字/截图记账 + 预览确认入账卡 + 刘海屏适配 | 已完成（已装真机待实网验收） | `testDebugUnitTest` (54/54)、`lintDebug` (0 errors)、`assembleDebug`、M3-A/B/C Review 清零 |
| **M4** | AI 对话查账（4 个只读 Tool + `reasoning_content` 透传 + 非 Tool 降级）+ **受控批量修改/删除审批（Diff 预览 + Approve 事务执行）** + 周/月消费报告与隐性洞察 | 未开始 | - |
| **M5** | 系统级自动记账（免 Root `NotificationListenerService` + 规则/AI 兜底 + `finspark://record` DeepLink） | 未开始 | - |

---

## 3. 当前待办 / 下次接力起点

- **下一步起点（新 M4，待真机验收 M3 并确认后启动）**：
  - 基于 M3-A 预留的 `OpenAiCompatibleClient` Tool Calling 契约，实现 4 个只读查账 Tool + **受控写操作提案 Tool（生成改前/改后 Diff 审批卡，经用户勾选并点击 Approve 后在单个 Room 事务内原子修改/删改）**、AI 单会话对话查账与周期消费报告/隐性洞察缓存。
- **未验证项**：
  - 真实公网 AI API（OpenAI / DeepSeek / Gemini）连通性、文字与真机相册截图端到端解析留待装入真机（`24053PY09C`）填入真实 Key 后实测；真实 WebDAV 服务端同样留待按需真机实网验证。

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
