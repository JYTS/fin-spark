# FinSpark（溯流）极简视觉基调（Design Baseline）

> 定位：M1 起 `ui/theme/` 的最小视觉依据，只锁最影响观感和易返工的基础 Token，不提前写重型组件库文档。具体页面交互细节随各里程碑预览微调。

## 1. 已定风格方向
- **整体气质**：**方案 B · 翡翠清透风**（微冷灰背景 + 纯白圆角卡片 + 翡翠青主色，清爽耐看、层级干净）。
- **收支语义色**：**中性支出 + 绿色收入**（支出沿用主正文深黑/浅白，不制造焦虑；收入使用低饱和翡翠绿）。
- **外观模式**：跟随系统自动切换**浅色 / 深色模式**（首期即配齐两套 Token，不启用 Material You 动态取色覆盖品牌色）。

## 2. 核心 Color Token（Material 3 映射）

| 用途 / M3 Token | 浅色 Light | 深色 Dark | 说明 |
| :--- | :--- | :--- | :--- |
| `background`（页面底色） | `#F3F7F6` | `#0E1514` | 微冷灰 / 深青炭黑 |
| `surface`（卡片 / BottomSheet） | `#FFFFFF` | `#15201E` | 纯白卡片衬于灰底 |
| `surfaceVariant`（次级底 / 胶囊 / 运算符键） | `#E7F1EF` | `#1D2B29` | 柔和辅助底色 |
| `outlineVariant`（1dp 描边与分割线） | `#DFEAE8` | `#253734` | 优先细描边而非重阴影 |
| `onSurface`（主文字 & **支出金额**） | `#10211E` | `#ECFDF5` | 中性支出色，对比度充足 |
| `onSurfaceVariant`（次级文字 / 时间 / 备注） | `#5D726E` | `#8CA39E` | 辅助信息 |
| `primary`（品牌主色 / 主按钮 / 图表主线） | `#0F766E` | `#2DD4BF` | 翡翠青 |
| `onPrimary`（主色上文字） | `#FFFFFF` | `#042F2E` | — |
| `primaryContainer`（选中态胶囊 / AI 徽标底） | `#CCFBF1` | `#134E4A` | 轻柔强调底 |
| `onPrimaryContainer`（容器上文字） | `#0F766E` | `#CCFBF1` | — |
| **语义扩展 `income`**（收入金额） | `#059669` | `#34D399` | 低饱和绿，通过自定义 `FinSparkColors` 提供 |
| **语义扩展 `expense`**（支出金额） | `#10211E` | `#ECFDF5` | 与 `onSurface` 一致 |
| `error`（删除 / 危险操作 / 校验报错） | `#DC2626` | `#F87171` | 仅用于异常与不可逆操作，不用于普通支出 |

## 3. 排版与数字规范
- **字体**：直接使用 Android 系统默认无衬线字体（零字体包体积负担）。
- **金额强制等宽数字**：所有金额、汇总数字、算式与日期时间统一开启 `fontFeatureSettings = "tnum"`，避免键盘输入或列表滚动时左右抖动。
- **字重层级**：月度总支出 / 输入大额用 `Bold`；单条流水金额用 `SemiBold`；次级备注/时间戳用 `Regular` + `onSurfaceVariant`。

## 4. 形状、层级与图标
- **圆角体系**：主概览卡片与流水组卡片 `18.dp`；输入框、次级容器、自定义数字键盘按键 `12.dp`；分段切换器、选中态标签、FAB 主按钮全圆角（`CircleShape`）。
- **层级策略**：以「微灰底 + 纯白卡 + 1dp `outlineVariant` 描边」区分层次，避免重阴影。
- **图标方案**：首期统一使用 **Material Rounded Icons**（`Icons.Rounded.*`），分类图标配柔和浅底圆形容器（深色模式下使用 `surfaceVariant`）。
- **图表配色**：Vico 趋势折线与水平占比条以 `primary` 为主色，辅以透明度/明度梯度（避免高饱和彩虹色）；下钻/高亮沿用 `primary`。
- **Edge-to-Edge**：全局 `enableEdgeToEdge()`，BottomSheet 与自定义记账键盘必须正确应用 `navigationBarsPadding()` 与 `imePadding()`。
