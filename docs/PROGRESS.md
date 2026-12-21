# 溯流 · FinSpark 开发进展

> **主计划**：[docs/PLAN.md](./PLAN.md)
> **视觉基调**：[docs/DESIGN.md](./DESIGN.md)
> **维护约定**：开工前先读本文件对齐现状；每个里程碑或子阶段完成验证并收口时同步更新。

---

## 1. 当前快照

- **当前阶段**：Phase 1 — **M2 已完成全部实现与离线验证**，待 M2-C 复审与模拟器验收后进入 **M3**
- **当前状态**：Tink (`AES256_GCM` + Android Keystore) + DataStore 加密配置底座、JSON 全量导出/事务恢复、UTF-8 BOM CSV 导出、HTTPS WebDAV 快照同步（`MKCOL`/`PUT`/`PROPFIND`+`XmlPullParser`/`GET` + 空库拦截）、Stats 统计页（Vico `3.0.3` 趋势折线图 + Compose 分类水平占比条 + 点击下钻编辑）均已实现
- **当前分支**：`main`（M0 `312a61e`、M1 + 直达日历优化 `05698fb` 已推送 `origin/main`；M2-A `ea07a39`/`7b5f797`、M2-B `23f2cf5`/`a593b8f` 与 M2-C 本地提交完成）
- **构建基线状态**：已验证通过（`:app:testDebugUnitTest` **35/35**、`:app:lintDebug` **0 error**、`:app:assembleDebug` 成功产出 `app-debug.apk`）

---

## 2. Phase 1 里程碑总览（M0–M5）

| 里程碑 | 目标摘要 | 状态 | 验收证据 |
| :--- | :--- | :--- | :--- |
| **M0** | Gradle Wrapper (`9.4.1`) + AGP 9.x Built-in Kotlin + `compileSdk 36.1` 骨架 + 基础编译/单测通 | 已完成（已推 `312a61e`） | `testDebugUnitTest` (3/3)、`lintDebug` (0 errors)、`assembleDebug`、Review `No findings` |
| **M1** | Room v1 Schema + 预置分类 + 手动极速记账键盘（含加减算式）+ Home 流水页 + Settings 分类/标签管理 | 已完成（已推 `05698fb`） | `testDebugUnitTest` (24/24)、`lintDebug` (0 errors)、M1-A/B/C Review 闭环、`medium_phone` API 36 模拟器浅/深色实机验收通过 |
| **M2** | Tink + DataStore 加密底座 + Stats 页（Vico + Compose 占比条 + 下钻）+ JSON/CSV/WebDAV 快照备份 | 已完成 | `testDebugUnitTest` (35/35，含 Tink/DataStore、JSON/CSV、MockWebServer WebDAV、Stats & Backup ViewModel)、`lintDebug` (0 errors)、`assembleDebug`、M2-A/B/C Review 闭环 |
| **M3** | 多模型 AI Profile 管理与连通性测试 + `OpenAiCompatibleClient` + AI 文字/截图记账 + 预览确认入账卡 | 未开始 | - |
| **M4** | 系统级自动记账（免 Root `NotificationListenerService` + 规则/AI 兜底 + `finspark://record` DeepLink） | 未开始 | - |
| **M5** | AI 对话查账（4 个本地只读 Tool + `reasoning_content` 透传 + 非 Tool 降级）+ 周报/月报/隐性洞察缓存 | 未开始 | - |

---

## 3. 当前待办 / 下次接力起点

- **M2 收口项**：
  1. 跑通 M2-C 全量单测（含 `BackupSettingsViewModelTest`）、Lint 与 Debug APK；
  2. 完成 M2-C 提交与独立 Code Review；
  3. 在 `medium_phone` 模拟器实测 Stats 趋势图/下钻与备份设置页并截图汇报。
- **下一步起点（M3，待用户确认后启动）**：
  - 在 `EncryptedSettingsStore` 扩展多套加密 AI 模型 Profile（GPT / DeepSeek 兼容与一键切换）、实现 `OpenAiCompatibleClient`（长超时、多轮 `reasoning_content` 透传、非流式）、`ScreenshotProcessor`（`PickVisualMedia` + 两阶段采样 + EXIF + 体积压缩）及 AI 文字/截图记账预览确认入账卡。

---

## 4. 偏差与关键决策记录

| 日期 | 事项 | 决策 / 原因 |
| :--- | :--- | :--- |
| 2026-12-22 | 进展文档维护机制 | 采用 `docs/PROGRESS.md` + `AGENTS.md` 常驻规则维护，避免 Skill 漏触发与过度设计。 |
| 2026-12-22 | 工具链与依赖基线 | 对齐本机缓存 AGP `9.2.1`、Kotlin `2.2.10`、Compose BOM `2026.02.01`，配合 Gradle `9.4.1`、KSP `2.3.6`、Room `2.8.5`、Navigation Compose `2.9.8`、Robolectric `4.16` 验证全通。 |
| 2026-12-22 | 品牌与桌面命名 | 桌面启动名（`app_name`）固定为英文 `FinSpark`；应用内与文档中文名弃用「灵账」，统一改为 `溯流`。 |
| 2026-12-22 | 日期选择交互简化 | 经 M1 实机验收反馈，移除「今天/昨天/日历」中转弹窗，改为点击日期胶囊一步直达系统日历 `DatePickerDialog`（`05698fb`）。 |
| 2026-12-22 | Vico 版本对齐 `compileSdk 36.1` | 实测 `vico:compose-m3:3.4.0` 及其传递的 Compose `1.12.1` 强制要求 `compileSdk 37`，故锁定兼容 `compileSdk 36.1` 的 **`vico:compose-m3:3.0.3`**，配合 `tink-android:1.24.0`、`datastore-preferences:1.3.0`、`okhttp:4.12.0` 全通。 |
