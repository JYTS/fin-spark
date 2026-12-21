# 灵账 · FinSpark 开发进展

> **主计划**：[docs/PLAN.md](./PLAN.md)
> **维护约定**：开工前先读本文件对齐现状；每个里程碑或子阶段完成验证并收口时同步更新。

---

## 1. 当前快照

- **当前阶段**：Phase 1 — **M0 已完成基线验证**，待确认后启动 **M1**
- **当前状态**：M0 工程骨架、Gradle 9.4.1 Wrapper、安全基线与单测/Lint/Debug APK 均已通过验证
- **当前分支**：`main`（已创建 M0 初始基线 commit，未推送远端）
- **构建基线状态**：已验证通过（`:app:testDebugUnitTest` 3/3、`lintDebug` 0 error、`assembleDebug` 生成 `app-debug.apk`）

---

## 2. Phase 1 里程碑总览（M0–M5）

| 里程碑 | 目标摘要 | 状态 | 验收证据 |
| :--- | :--- | :--- | :--- |
| **M0** | Gradle Wrapper (`9.4.1`) + AGP 9.x Built-in Kotlin + `compileSdk 36.1` 骨架 + 基础编译/单测通 | 已完成 | `testDebugUnitTest` (3/3 pass)、`lintDebug` (0 errors, 6 version advisories)、`assembleDebug` (`app-debug.apk` built) |
| **M1** | Room v1 Schema + 预置分类 + 手动极速记账键盘（含加减算式）+ Home 流水页 + Settings 分类/标签管理 | 未开始 | - |
| **M2** | Tink + DataStore 加密底座 + Stats 页（Vico + Compose 占比条 + 下钻）+ JSON/CSV/WebDAV 快照备份 | 未开始 | - |
| **M3** | 多模型 AI Profile 管理与连通性测试 + `OpenAiCompatibleClient` + AI 文字/截图记账 + 预览确认入账卡 | 未开始 | - |
| **M4** | 系统级自动记账（免 Root `NotificationListenerService` + 规则/AI 兜底 + `finspark://record` DeepLink） | 未开始 | - |
| **M5** | AI 对话查账（4 个本地只读 Tool + `reasoning_content` 透传 + 非 Tool 降级）+ 周报/月报/隐性洞察缓存 | 未开始 | - |

---

## 3. 当前待办 / 下次接力起点

- **下一步起点（M1）**：
  1. 在 `gradle/libs.versions.toml` 与 `app/build.gradle.kts` 引入 Room `2.8.5`（含 KSP2 + `room.schemaLocation`）、Navigation Compose、Robolectric `4.16` + `room-testing`；
  2. 实现 Room v1 Schema（`categories` / `transactions` / `tags` / `transaction_tags` / `ai_reports` / `ai_chat_messages`）、索引/约束与预置分类；
  3. 实现领域层纯 `Long` 加减表达式求值器、极速记账 BottomSheet（自定义数字键盘 + 算式计算）、Home 流水页与 Settings 分类/标签管理（含归档与同名恢复）。
- **已知未验证项**：
  - M0 仅完成 JVM 离线单测与 APK 构建，尚未在真机/模拟器安装启动验证 UI 渲染；
  - `kspDebugKotlin` 在 M0 中无处理器故跳过（`SKIPPED`），KSP2 实际代码生成将在 M1 引入 Room 注解处理器时完成验证。

---

## 4. 偏差与关键决策记录

| 日期 | 事项 | 决策 / 原因 |
| :--- | :--- | :--- |
| 2026-12-22 | 进展文档维护机制 | 采用 `docs/PROGRESS.md` + `AGENTS.md` 常驻规则维护，避免 Skill 漏触发与过度设计。 |
| 2026-12-22 | 工具链与依赖基线 | 本机缓存已包含 AGP `9.2.1`、Kotlin `2.2.10`、Compose BOM `2026.02.01`，配合 Gradle `9.4.1`、KSP `2.3.6`、`kotlinx-serialization-json 1.9.0` 验证全通。 |
| 2026-12-22 | 自适应图标目录 | 因 `minSdk = 26`，将 `mipmap-anydpi-v26` 合并为 `mipmap-anydpi` 并补齐 `<monochrome>` 层，消除 Lint 资源警告。 |
