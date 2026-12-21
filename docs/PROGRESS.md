# 溯流 · FinSpark 开发进展

> **主计划**：[docs/PLAN.md](./PLAN.md)
> **视觉基调**：[docs/DESIGN.md](./DESIGN.md)
> **维护约定**：开工前先读本文件对齐现状；每个里程碑或子阶段完成验证并收口时同步更新。

---

## 1. 当前快照

- **当前阶段**：Phase 1 — **M1 已完成全部实现与离线验证**，待确认后进入 **M2**
- **当前状态**：Room v1（6 张表 + `schemas/1.json` + 同步预置 9 支出 / 4 收入分类）、纯 `Long` 算式输入状态机/求值器、翡翠清透风浅/深色主题、4 Tab 导航、Home 流水页、极速记账 BottomSheet（含双键盘防挤压与行内新建标签）及设置·分类/标签管理 UI 均已闭环
- **当前分支**：`main`（M0 `312a61e` 已推送 `origin/main`；M1-A `754eee4`/`62d19d8`、M1-B `acbf3bd`/`6a84379` 与 M1-C 本地提交完成，未 push）
- **构建基线状态**：已验证通过（`:app:testDebugUnitTest` **24/24**、`:app:lintDebug` **0 error / 0 代码与资源警告**、`:app:assembleDebug` 成功产出 `app-debug.apk`）

---

## 2. Phase 1 里程碑总览（M0–M5）

| 里程碑 | 目标摘要 | 状态 | 验收证据 |
| :--- | :--- | :--- | :--- |
| **M0** | Gradle Wrapper (`9.4.1`) + AGP 9.x Built-in Kotlin + `compileSdk 36.1` 骨架 + 基础编译/单测通 | 已完成（已推 `312a61e`） | `testDebugUnitTest` (3/3)、`lintDebug` (0 errors)、`assembleDebug`、Review `No findings` |
| **M1** | Room v1 Schema + 预置分类 + 手动极速记账键盘（含加减算式）+ Home 流水页 + Settings 分类/标签管理 | 已完成 | `testDebugUnitTest` (24/24，含 Robolectric `4.16` Room + ViewModel)、`lintDebug` (0 errors, 0 code/resource warnings)、`assembleDebug`、M1-A/B/C Review 闭环 |
| **M2** | Tink + DataStore 加密底座 + Stats 页（Vico + Compose 占比条 + 下钻）+ JSON/CSV/WebDAV 快照备份 | 未开始 | - |
| **M3** | 多模型 AI Profile 管理与连通性测试 + `OpenAiCompatibleClient` + AI 文字/截图记账 + 预览确认入账卡 | 未开始 | - |
| **M4** | 系统级自动记账（免 Root `NotificationListenerService` + 规则/AI 兜底 + `finspark://record` DeepLink） | 未开始 | - |
| **M5** | AI 对话查账（4 个本地只读 Tool + `reasoning_content` 透传 + 非 Tool 降级）+ 周报/月报/隐性洞察缓存 | 未开始 | - |

---

## 3. 当前待办 / 下次接力起点

- **下一步起点（M2，待用户确认后启动）**：
  1. 引入 Google Tink (`AES256_GCM` + Android Keystore) + Jetpack DataStore 加密配置底座（含 Keystore 异常温和恢复）；
  2. 落地 Stats 统计页（Vico `3.4.0` 日/月趋势折线图 + Compose 分类水平占比条 + 点击下钻流水明细）；
  3. 落地本地 JSON 全量导出/事务恢复、UTF-8 BOM CSV 导出与 HTTPS WebDAV（`MKCOL` + 时间戳快照 + `PROPFIND`/`XmlPullParser` + 空库拦截确认）。
- **已知残余记录**：
  - M1-B `QuickRecordViewModel` 存在 1 条非阻塞 `P3` 建议（`formState.update` CAS 重试分支重置局部变量，主线程 UI 无竞争，后续迭代顺手收口）；
  - 真机键盘手感仍按 [AGENTS.md](../AGENTS.md) 留待真机实测确认。

---

## 4. 偏差与关键决策记录

| 日期 | 事项 | 决策 / 原因 |
| :--- | :--- | :--- |
| 2026-12-22 | 进展文档维护机制 | 采用 `docs/PROGRESS.md` + `AGENTS.md` 常驻规则维护，避免 Skill 漏触发与过度设计。 |
| 2026-12-22 | 工具链与依赖基线 | 对齐本机缓存 AGP `9.2.1`、Kotlin `2.2.10`、Compose BOM `2026.02.01`，配合 Gradle `9.4.1`、KSP `2.3.6`、Room `2.8.5`、Navigation Compose `2.9.8`、Robolectric `4.16` 验证全通。 |
| 2026-12-22 | 品牌与桌面命名 | 桌面启动名（`app_name`）固定为英文 `FinSpark`；应用内与文档中文名弃用「灵账」，统一改为 `溯流`。 |
| 2026-12-22 | M1 视觉与交互锁定 | 严格遵循 `docs/DESIGN.md`（方案 B 翡翠清透风 + 中性支出/绿色收入 + 浅/深色全套 M3 `surfaceContainer*` + `tnum` + 1dp 细描边）；极速记账弹窗采用右下角 FAB + 「再记一笔/保存」双动作 + 备注聚焦/IME 展开自动收起 4×4 键盘防挤压。 |
