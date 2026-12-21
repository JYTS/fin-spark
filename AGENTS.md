# FinSpark 协作与开发约定

## 协作原则（轻量版）
1. **先判难点，再动手**：做法明确的任务直接用最简方案交付，不提前过度设计；成败依赖未经验证的假设时（如新依赖兼容、AI 解析、系统监听等），先做成本最低的可证伪验证，通过后再做打磨与扩展。
2. **保留反对权**：当前方案或文档设计均视为候选。如发现方向走不通、隐含高风险或有更便宜的替代方案，直接指出证据并提议调整。
3. **验证看反例、防回退**：涉及核心计算、规则匹配或 AI 解析的改动，验收时同时核对“修了什么”和“是否破坏了原有正确用例”；规则/Prompt 类改动尽量将调试样例与验收样例分开，避免过拟合。
4. **阶段检查点与刹车线**：完成当前约定阶段，或连续两轮调试无实质改善时，先停下用 3–4 句话汇报：**验证了什么 / 存在哪些反例或未验证项 / 下一步建议**。未经确认，不自动开启下一阶段或擅自扩大范围。

## 工程与安全红线
- **计划与范围**：动手前以 `docs/` 下当前任务对应的生效计划为准，不跨出已确认的当期范围。
- **进展文档维护**：`docs/PROGRESS.md` 为项目实时进度单一事实源。每次新开任务或续做前必须先阅读 `docs/PROGRESS.md` 对齐当前里程碑与未决项；每个里程碑或子阶段完成验证并收口时，必须同步更新 `docs/PROGRESS.md`（记录状态、验收证据、已知反例/阻塞与下一步起点，不写冗长流水账）。
- **金额与账本安全**：金额统一按 `Long` 分处理，严禁浮点计算；AI 与自动记账结果必须经用户确认，严禁静默入库。
- **凭据与网络**：严禁在日志中输出 API Key、密码或鉴权 Header；网络请求默认仅走 HTTPS。
- **视觉基调**：UI 配色、字体与组件风格遵循 [docs/DESIGN.md](docs/DESIGN.md)。

## 本地构建与调试基线
- 本机默认 `java` 非构建版本，命令行执行 Gradle 前需指定 Android Studio 内置 JDK：
  ```powershell
  $env:JAVA_HOME = 'D:\as\jbr'
  .\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
  ```
- **模拟器（日常 UI/常规流程）**：已配置 AVD `medium_phone`（API 36，`D:\assdk`），常规启动用：
  ```powershell
  android --sdk=D:\assdk emulator start medium_phone
  ```
  如本机双显卡（AMD 780M + RTX 4060）遇到黑屏、花屏或渲染闪退，改用原生命令加 `-gpu` 启动：
  ```powershell
  D:\assdk\emulator\emulator.exe -avd medium_phone -gpu angle_indirect
  ```
  （若需直通可试 `-gpu host`，纯排错/无头测试用 `-gpu swiftshader_indirect`）。
- **真机**：记账键盘手感、相册真实截图及通知监听/自动记账等系统级场景以真机验证为准。
