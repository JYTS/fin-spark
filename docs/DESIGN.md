# FinSpark（溯流）极简视觉基调（Design Baseline）

> 定位：`ui/theme/` 的视觉依据，锁定全站 Color Token、语义分类色与首页双态 Hero 卡规范。具体页面交互细节随各里程碑预览微调。

## 1. 已定风格方向
- **整体气质**：**方案 A · 净白翡翠 × 琥珀点缀**（纯中性冷灰底板 + 纯白圆角卡片 + 清晰 1dp 描边 + 翡翠青主色 + 暖琥珀第二强调色）。
- **收支语义色**：**中性支出 + 绿色收入**（支出沿用主正文深石板黑/浅白，不制造焦虑；收入使用翡翠绿）。
- **分类图标显色**：**鲜明柔彩（Vivid-Soft）**——柔和同色圆底 + 1dp 细描边 + 高辨识深色/亮色图标，首页、记账面板、统计页、AI 洞察与分类管理全站统一。
- **首页总览 Hero 卡**：浅色高质感卡片（深色模式自适应），顶部微翡翠淡渐变，支持右上角切换 **「分类彩环（默认） ⇄ 月度消费热力图」** 并本地持久化记忆。
- **外观模式**：跟随系统自动切换**浅色 / 深色模式**（配齐两套 Token，不启用 Material You 动态取色覆盖品牌色）。

## 2. 核心 Color Token（Material 3 映射）

| 用途 / M3 Token | 浅色 Light | 深色 Dark | 说明 |
| :--- | :--- | :--- | :--- |
| `background`（页面底色） | `#ECEFF3` | `#0A0D10` | 纯中性冷灰 / 深石墨黑（去青绿雾感） |
| `surface`（卡片 / BottomSheet） | `#FFFFFF` | `#151A20` | 纯白卡片衬于中性灰底，明度对比鲜明 |
| `surfaceVariant`（次级底 / 胶囊 / 运算符键） | `#E4E9F0` | `#1F2731` | 柔和中性辅助底色 |
| `outline`（强描边） | `#BCC6D2` | `#3A4656` | 表单与交互边框 |
| `outlineVariant`（1dp 描边与分割线） | `#D7DEE6` | `#28323F` | 清晰细描边替代重阴影 |
| `onSurface`（主文字 & **支出金额**） | `#0F172A` | `#F3F6FA` | 中性支出色，对比度充足 |
| `onSurfaceVariant`（次级文字 / 时间 / 备注） | `#526071` | `#8E9BAA` | 辅助信息 |
| `primary`（品牌主色 / 主按钮 / 选中高亮） | `#0D7A6F` | `#2DD4BF` | 翡翠青 |
| `onPrimary`（主色上文字） | `#FFFFFF` | `#042F2E` | — |
| `primaryContainer`（选中态胶囊 / 导航指示底） | `#D8F3EE` | `#123A36` | 清透翡翠容器 |
| `onPrimaryContainer`（容器上文字） | `#0A5C53` | `#99F6E4` | — |
| `secondary`（冷暖点缀 / AI 徽标 / 待确认） | `#D97706` | `#F59E0B` | 暖琥珀 |
| `onSecondary`（第二强调色上文字） | `#FFFFFF` | `#2D1902` | — |
| `secondaryContainer`（待确认横幅 / 提示徽标底） | `#FEF3C7` | `#3D290B` | 柔和琥珀容器 |
| `onSecondaryContainer`（琥珀容器上文字） | `#92400E` | `#FDE68A` | — |
| **语义扩展 `income`**（收入金额） | `#059669` | `#34D399` | 翡翠绿，通过 `FinSparkColors` 提供 |
| **语义扩展 `expense`**（支出金额） | `#0F172A` | `#F3F6FA` | 与 `onSurface` 一致 |
| **语义扩展 `heroTopTint`**（Hero 顶部淡渐变） | `#100D7A6F` | `#172DD4BF` | 首页总览卡微翡翠光晕 |
| `error`（删除 / 危险操作 / 校验报错） | `#DC2626` | `#F87171` | 仅用于异常与不可逆操作 |

## 3. 鲜明柔彩分类色系（`CategoryColorPalette`）
- **暖陶橙**（`food`, `coffee`）：Light `#FDE2CE`/`#F6B98E`/`#C24B12`；Dark `#432414`/`#6B3920`/`#FFA573`
- **海雾蓝**（`transport`, `travel`）：Light `#D4E8FD`/`#9BC7F7`/`#1854A4`；Dark `#142D4A`/`#224A75`/`#7DC0FF`
- **莓果玫红**（`shopping`）：Light `#FAD6E2`/`#F2A4BE`/`#B82958`；Dark `#431A2B`/`#6E2B46`/`#FF8AB1`
- **靛蓝紫**（`entertainment`, `study`）：Light `#E3DAFC`/`#BFAEF7`/`#5A39B8`；Dark `#2B1F4D`/`#45327A`/`#B7A2FF`
- **翡翠绿**（`salary`, `bonus`, `investment`, `other_income`）：Light `#CCF2E2`/`#8ADCC0`/`#077A50`；Dark `#103B2C`/`#1B5E46`/`#4BE5AC`
- **松青蓝绿**（`housing`）：Light `#CEEEF0`/`#8CD3D8`/`#0B6B73`；Dark `#10373B`/`#1D5B61`/`#5CE0EA`
- **暖琥珀金**（`daily`）：Light `#FDECC8`/`#F2CE7E`/`#A66208`；Dark `#3D2C0F`/`#644718`/`#F9C563`
- **钴蓝**（`digital`, `software`）：Light `#DCE3FE`/`#A6B8FB`/`#364FC7`；Dark `#1C254F`/`#2E3D7A`/`#91A7FF`
- **丁香紫**（`social`, `subscription` 及「软件服务/订阅」兜底）：Light `#F3D8FA`/`#DDA4EC`/`#8E24AA`；Dark `#3A1C46`/`#5D2E70`/`#E299F8`
- **珊瑚红**（`medical`）：Light `#FDDAD8`/`#F5A49F`/`#C8322B`；Dark `#451A19`/`#6E2C2A`/`#FF948E`
- **青柠绿**（`pets`, `fitness`）：Light `#DCF4CC`/`#A4DF82`/`#3F7D1E`；Dark `#1F3914`/`#345E21`/`#8FE063`
- **净石板**（`other_expense` 及未知 key）：Light `#E2E8F0`/`#CBD5E1`/`#475569`；Dark `#242D38`/`#3A4656`/`#94A3B8`

## 4. 排版与数字规范
- **字体**：直接使用 Android 系统默认无衬线字体（零字体包体积负担）。
- **金额强制等宽数字**：所有金额、汇总数字、算式与日期时间统一开启 `fontFeatureSettings = "tnum"`，避免键盘输入或列表滚动时左右抖动。
- **字重层级**：月度总支出 / 输入大额用 `Bold`；单条流水金额用 `SemiBold`；次级备注/时间戳用 `Regular` + `onSurfaceVariant`。

## 5. 形状、层级与图标
- **圆角体系**：主概览卡片与流水组卡片 `18.dp`；输入框、次级容器、自定义数字键盘按键 `12.dp`；分段切换器、选中态标签、FAB 主按钮全圆角（`CircleShape`）。
- **层级策略**：以「纯中性冷灰底 + 纯白卡 + 1dp 清晰描边」区分层次，避免重阴影。
- **图标方案**：统一使用 **Material Rounded Icons**（`Icons.Rounded.*`），分类图标统一使用 `CategoryIconBadge`。
- **热力图色阶**：无支出 → 低消 → 中消 → 偏高 → 峰值 5 档（Light `#E4E9F0` → `#BFEAE0` → `#38B29D` → `#F5B041` → `#D95D39`；Dark `#202832` → `#164A42` → `#26A695` → `#D98A2B` → `#E06646`）。
- **Edge-to-Edge**：全局 `enableEdgeToEdge()`，BottomSheet 与自定义记账键盘正确应用 `navigationBarsPadding()` 与 `imePadding()`。
