# 动效移植评估：FeelCurve（Web）→ 作业提醒 APK（Compose）

- 日期：2026-12-03
- 来源：<https://feelcurve.com/classic>（源码 MIT，内容 CC BY 4.0）
- 目标：`app/`（Kotlin 2.1.0 + Compose BOM 2024.12.01 + Material3，minSdk 26，targetSdk 35）
- 现状：全工程 56 个 Kotlin 文件里 `animate*AsState` / `Animatable` / `AnimatedVisibility` / `spring` 出现次数为 **0**，即当前是完全静态 UI

## 1. 结论

**能用，但不是「复制提示词」那种用法。**

- 该站产出的是 **React / Tailwind / Motion 代码级提示词**，直接喂给 Android 侧的 AI 会生成一段用不了的 TSX。
- 它真正可迁移的是**提示词的工程结构**：把「手感」写成角色 + 任务 + 文件契约 + 精确数值 + 行为约束 + 禁止项 + 逐条验收。这套结构换掉技术栈后，对 Compose 一样成立，而且正好补上「AI 写动画容易随手糊一版」这个短板。
- 15 个效果里，**12 个可直接落到 Compose（其中 7 个值得优先做）**，1 个需要改交互（触屏没有 hover），2 个建议放弃（依赖 DOM 特性 / 高版本渲染能力）。

## 2. 网站本身的技术栈

| 层 | 站点自用 | 提示词可选目标栈 |
|---|---|---|
| 框架 | Next.js | 通用（自动适配）、React + Tailwind + Motion、Vanilla HTML/CSS/JS、React + GSAP 3、Vue 3 + Tailwind |
| 动画 | **Motion（原 Framer Motion）** | Motion / GSAP / 原生 CSS |
| 样式 | Tailwind | Tailwind / 纯 CSS |
| 参数 | 演示与提示词由同一份参数生成（改了滑块，提示词里的数字同步变） | — |

规模：15 个效果 · 4 种具体技术栈（+1 个通用）· 中文/英文 · 3 种变体（完整版 / 精简版 / 改造版）。示例「磁吸按钮」完整版 2,424 字符 / 58 行。

**关键设计**：动效的每个数字（刚度、阻尼、半径、比例）是数据，不是文案。演示和提示词共用同一份 constants，所以提示词里的规格可信、可验收。

## 3. 提示词的结构（这是最值得抄的部分）

以「磁吸按钮」完整版为例，九个段落：

1. **角色** —— 「你是资深前端工程师，技术栈是 X。只实现下面这一个微交互：不要加额外功能，不要顺手重构周围代码。」
2. **任务** —— 一句话说清物理行为。
3. **文件契约** —— 只新建 `components/effects/MagneticButton.tsx`；依赖上限；不许改 package.json / 全局 CSS / Tailwind 配置。
4. **实现要点** —— 指定 API 选择（`useMotionValue` + `animate()` 而不是 CSS transition）。
5. **规格（精确数值，不许四舍五入或"优化"）** —— 半径 140px；`strength = (1 − min(d/140,1))^1.6`；偏移 = 方向 × strength × 16px；弹簧刚度 260 / 阻尼 20 / 质量 1；文字视差 ×0.35；光晕 220px。
6. **行为** —— Pointer Events 而非 mouse；`pointerleave` 必须回 0；`pointerType === "touch"` 不吸附；容器不吞点击；键盘 focus-visible；`prefers-reduced-motion` 降级；卸载清理监听。
7. **禁止** —— 不许动 width/height/top/left/margin/box-shadow；不许弹簧 + CSS transition 叠加；不许 TODO / `any` / `console.log`。
8. **验收** —— 7 条可自查项，含「DevTools 里只有 transform 与 opacity 变化，零布局位移」。
9. **输出** —— 单代码块、不 diff、不省略；最后一行输出 `self-check: 1 ✓ · …`。

可以在 Compose 里原样保留 1/3/5/6/7/8/9，只把 2/4 换成 Compose 的物理模型。

## 4. 技术栈对照（React/Motion → Compose）

| Web 侧 | Compose 侧 | 备注 |
|---|---|---|
| `motion.div` + `style={{x, y}}` | `Modifier.graphicsLayer { translationX = ... }` | lambda 版不触发重组，只重绘 |
| `useMotionValue` + `animate()` | `Animatable<Float, AnimationVector1D>` | 命令式、可中断 |
| `animate*AsState` 等价物 | `animateFloatAsState(spec = spring(...))` | 声明式，会重组 |
| `spring({stiffness, damping, mass})` | `spring(dampingRatio = ..., stiffness = ...)` | **参数需换算，见 §5** |
| `useMotionTemplate` + CSS 变量 | `Brush.radialGradient(center = Offset(...))` | 光晕跟着手指走，没问题 |
| `useReducedMotion()` | `ValueAnimator.areAnimatorsEnabled()`（API 26+） | 关掉「动画时长缩放」即为 false |
| `prefers-reduced-motion` 媒体查询 | 同上，代码层判断 | 系统级「移除动画」映射到 animator scale = 0 |
| `pointerenter/move/leave` | `Modifier.pointerInput` + `awaitPointerEventScope`；`change.type == PointerType.Mouse` | 触屏没有 enter/leave |
| CSS `mask` / `clip-path` | `Modifier.clip` / `Canvas` + `Path` | 圆形揭示用 `Path` 或 `ViewAnimationUtils` |
| `backdrop-filter: blur()` | `Modifier.blur` | **需 API 31+**，26–30 上等于不模糊 |
| CSS `transition` | 不要用 —— Compose 里对应 `animateContentSize` / 手动 tween，容易和 spring 打架 | 遵守站点同款「禁止」 |

## 5. 弹簧参数换算（照抄会错，但只错一步）

Motion 与 Compose 用的是同一套二阶弹簧物理，所以 **刚度可以直接填**，阻尼要换成阻尼比：

```
dampingRatio = damping / (2 * sqrt(stiffness * mass))
```

站点示例（刚度 260、阻尼 20、质量 1）：

```
critial = 2 * sqrt(260 * 1) = 32.25
dampingRatio = 20 / 32.25 = 0.62
```

Compose 写法：

```kotlin
val spec = spring<Float>(dampingRatio = 0.62f, stiffness = 260f)
```

量级参考：Compose 内置 `StiffnessLow=200`、`StiffnessMediumLow=400`、`StiffnessMedium=1500`；`DampingRatioNoBouncy=1f`、`LowBouncy=0.75f`、`MediumBouncy=0.5f`。站点的 260/0.62 落在「偏软 + 轻微回弹」，与它在网页上的观感一致。

**但换算只是起点**：手机上手感受帧率、触摸采样、内容密度影响，最终仍要在真机上做一次主观校准。所以提示词里要写「验收：调 3 组参数，选回弹不过冲的一版」。

## 6. 15 个效果逐个判定

| 效果 | 判定 | Compose 落点 | 说明 |
|---|---|---|---|
| 磁吸按钮 | ✗ 建议放弃 | — | 纯 hover 交互，手机上不成立；只在接鼠标/触控笔的设备有意义 |
| 光斑卡片 | △ 改写 | `Canvas` + `Brush.radialGradient` | 光斑跟着「手指按下位置」而不是鼠标，可做，但会跟点按反馈抢戏 |
| 文字逐字浮现 | ○ 可用 | 每字 `AnimatedVisibility` + 递延 `tween` | 只用在空态/首启标语，正文用会拖慢阅读 |
| 液态玻璃按钮 | ✗ 建议放弃 | `Modifier.blur` | 依赖 API 31+；26–30 无模糊，两套观感无法统一 |
| 提交按钮三段变形 | ✓ 推荐 | `AnimatedContent` + `Animatable` 宽度 | 同步按钮「同步中 → 成功 → 复原」，是这个 App 最好的落点 |
| 果冻开关 | ✓ 推荐 | `Animatable` 轨道缩放 + `spring` | 提醒档位开关，M3 `Switch` 自带动效但偏死板 |
| 长按确认删除 | ✓ 推荐 | `pointerInput` + 长按进度 `Animatable` | 触屏上比网页更有价值：清空本周编辑、删除账号 |
| 数字滚动 | ✓ 推荐 | `Animatable` + 格式化文本 | 作业计数、剩余时间 |
| 数字滚轴 | ✓ 可用 | `Canvas`/`clipToBounds` 逐位滚轮 | 视觉更重，只给「摘要大数字」用一次 |
| 骨架屏流光 | ✓ 推荐 | `Brush.linearGradient` 偏移循环 | 同步/读取课表时的占位，替代现在的纯文字进度 |
| 列表错落入场 | ✓ 推荐 | `LazyColumn` item 递延 `tween(40ms * index)` | 只首帧播一次，滚动时不重播 |
| 浮层退场 | ✓ 可用 | `AnimatedVisibility(exit = ...)` | 应用内提醒、Toast 一致性 |
| 导航滑动指示条 | ✓ 推荐 | `NavigationBar` 自绘指示条 + `Animatable` 偏移 | 与 v2 底部三 Tab 直接对应 |
| 弹窗入场 | ✓ 可用 | `Dialog` + `AnimatedVisibility` / `scaleIn` | 课表课程详情、校准弹窗 |
| 圆形主题揭示 | ✓ 可用 | Overlay + `Path` 裁切动画 | 亮/暗切换那一下很值，但要处理 Activity 重建 |

统计：✓ 优先做 7 个，✓ 可用但克制 4 个，○ 谨慎用 1 个 —— 合计 12 个可落地；△ 需改交互 1 个；✗ 放弃 2 个。

## 7. 本项目落地约束

1. **minSdk 26**：`Modifier.blur`、`RenderEffect` 不可依赖；`ValueAnimator.areAnimatorsEnabled()` 可用。
2. **只动 transform 与 opacity**：沿用站点的禁止项，`graphicsLayer` 优先，避免 `Modifier.size`/`padding` 动画引发重排。
3. **零布局位移**：动画期间不能改变测量结果，否则列表会抖。
4. **一次性 6 个以内**：这是工具型 App，动效负责「状态可感知」，不是展示。全站铺满 15 个会显著增加包体积、电量与维护成本。
5. **无障碍**：`ValueAnimator.areAnimatorsEnabled() == false` 时全部降级为直接终态，不播。
6. **不做第三方动画库**：不引入 Lottie / Reanimated，纯 Compose 足够，也符合当前依赖面。

## 8. 推荐落地清单（按价值排序）

1. 导航滑动指示条 —— 与 v2 底部导航同批改，成本最低、感知最强
2. 提交按钮三段变形 —— 同步按钮的状态机本来就有，只补视觉
3. 列表错落入场 —— 作业列表首帧
4. 骨架屏流光 —— 替换同步中的纯文字
5. 长按确认删除 —— 清空本周编辑、删除账号
6. 果冻开关 + 数字滚动 —— 设置页与摘要数字

## 9. 可直接复用的 Compose 版提示词模板

> 把 `<效果>` 与数值按 §6 替换即可。结构与站点同源，但目标是 Compose。

```text
角色
你是一名资深 Android 工程师，技术栈是 Kotlin 2.1 + Jetpack Compose（Material3，minSdk 26）。
只实现下面这一个微交互，不要加额外功能，不要顺手重构周围代码。

任务
在 <文件路径> 中为 <组件> 加入 <效果名>：<一句话物理行为>。

文件契约
- 只修改 <文件路径>；如需新文件，只新建 <新文件路径>。
- 只使用现有依赖；不新增 gradle 依赖、不引入 Lottie / 第三方动画库。
- 不改动 Theme.kt、不新增全局单例、不改 build.gradle。

实现要点
- 用 Animatable<Float, AnimationVector1D> 或 animate*AsState 驱动，spec 用 spring(...)。
- 位移与缩放走 Modifier.graphicsLayer { } 的 lambda 版本，避免逐帧重组。
- 触屏没有 hover：用 pointerInput + awaitPointerEventScope 处理按下/抬起/取消，
  需要区分设备时用 change.type == PointerType.Mouse。
- 动画只允许改变 translationX/translationY/scaleX/scaleY/alpha/rotation。

规格（精确数值，不许四舍五入）
- 弹簧：stiffness = 260，dampingRatio = 0.62（由 damping 20 / mass 1 换算）。
- <其余数值：时长、位移、递延步长、比例>

行为
- 动画中再次触发时从当前值续接，不打断回跳。
- 取消或手势中断时回到终态，不允许停在中间值。
- 不吞掉点击：组件原有的 onClick / 无障碍语义保持不变。
- ValueAnimator.areAnimatorsEnabled() 为 false 时直接跳到终态，不播动画。
- 组合销毁时取消所有协程与 Animatable。

禁止
- 不要动画化 width/height/padding/margin。
- 不要在同一属性上叠加 tween 与 spring。
- 不要 TODO、不要 any、不要 Log.d、不要留注释掉的实验代码。

验收
1. 真机上动画期间无布局位移（可用布局边界检查）。
2. 连点 10 次不出现抖动、不复位到起点。
3. 关闭系统动画后功能完全可用。
4. 深色/浅色主题下都正常。
5. 卸载/离开页面后无残留协程。

输出
只输出改动的完整代码块，不要 diff，不要省略号。
最后一行输出 self-check: 1 ✓ · 2 ✓ · 3 ✓ · 4 ✓ · 5 ✓。
```

## 10. 参考

- 站点：<https://feelcurve.com/classic>
- 源码：<https://github.com/ZongAn-W/FeelCurve>（MIT）
- 本仓库 UI 基线：`docs/UI重设计规格v2-2026-12-03.md`