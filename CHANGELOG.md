# 更新日志（Changelog）

所有可感知的界面与功能变化都会记录在这里。格式参考「 Keep a Changelog 」，版本号遵循 语义化版本（主版本.次版本.修订号）。

## v2.28.0 — 2027-01-02

**图片渲染再次增强（截图 / 图示阅读体验）**：在 v2.27.0 的「内嵌位图 + `<img>` + 全屏查看」基础上，补上**图注、HTML 尺寸属性、行内 `<img>` 标签、GIF / 动画 WebP 播放**，并按调研结论重做全屏查看的手势几何（Fit 基准边界钳制、双击锚点缩放、动画过渡）。基线为 v2.27.0（versionCode 150），版本号升至 v2.28.0（versionCode 151），SemVer 记为 Minor（新增能力，无破坏性变更；未新增依赖）。**未构建 APK/AAB**；新增 / 修改的纯函数已在 JVM 上用 Kotlin 2.0.21 + JUnit 4 实际执行（见第 6 节），Compose 与 Android 图形 API 部分只做静态核对。

### 1. 调研与参考（网络检索）

| 参考 | 用到的结论 |
|---|---|
| 「Jetpack Compose 图片双指缩放：焦点补偿、边界与手势冲突」（CSDN，2026-11）及同系列文章 | 图片缩放的完整模型 = 缩放 + 平移 + **每帧边界约束**；`graphicsLayer` 用 lambda 形式只在绘制阶段读状态、不触发重组；焦点不变公式 `t' = (t − p) × (newScale / oldScale) + p`（p 为相对容器中心的坐标）；Fit 基准下 `maxOffset = max(0, (fitSize × scale − containerSize) / 2)`；`clipToBounds` 必须挂在外层否则放大后盖住其它内容；`transformable` 回调没有 centroid，只能用 `t' = (t + pan) × r` 的中心近似；双击应以双击点为锚点并共用一条进度动画。 |
| Android `AnimatedImageDrawable` / `ImageDecoder` 用法示例（CSDN 等） | API 28+ 用 `ImageDecoder.decodeDrawable(ImageDecoder.createSource(ByteBuffer))` 得到 `AnimatedImageDrawable`，`setRepeatCount(REPEAT_INFINITE)` + `start()` 循环播放；放在 `ImageView` 中承载。 |
| Markdown 图片语法与最佳实践（Pandoc Images 文档、图片写作指南） | 图片可带 title：`![alt](url "title")`，title 作为图注（caption）、alt 作为替代文本；HTML `<img>` 可用 `width` / `height` 控制显示尺寸。 |

> 以上资料仅用于设计参考，未引入任何新依赖；全部仍为离线实现。

### 2. 图注与尺寸属性

- **图注（caption）**：
  - Markdown 图片行支持 title：`![架构图](data:image/png;… "整体架构")`（双引号或单引号），title 作为图注；
  - HTML `<img … title="说明">` 的 `title` 同样作为图注；
  - 未提供 title 时回退 alt（`caption.ifBlank { alt }`），两者都为空则不显示；图注居中、`labelSmall`、最多两行省略、过长截断到 120 字。
  - 仅整行渲染的图片（SVG / 位图）显示图注；远程图片链接卡片与行内图片不变。
- **HTML 尺寸属性**：`<img width="240" height="120">` / `width="240px"` 解析为 dp 提示（百分比、`auto`、非数字忽略；钳制 16–4096）：
  - `width` 作为展示宽度上限（不超过容器宽度）；未提供时沿用「宽图铺满 / 小图原尺寸」规则；
  - `height` 作为展示高度上限（同时仍受屏幕高度 70% 约束），等比缩放不拉伸。
  - SVG data URI 的 `<img width=…>` 同样生效（宽度上限）；`ParsedImage.Svg / Raster / Remote` 新增 `title`、`widthDp`、`heightDp` 字段，`MarkdownBlock.InlineSvg / RasterImage` 新增 `caption`、`widthHintDp`、`heightHintDp`（均有默认值，旧调用不受影响）。
- **行内 `<img>` 标签**：段落里的 `<img src="…" alt="说明">` 不再原样露出标签，只显示 alt（空则「图片」）；`src` 为 http(s) 时生成可点击链接，data URI 行内不展开 base64（整行才渲染成图片）。

### 3. GIF / 动画 WebP 播放

- `MarkdownRasterImage` 收到 `mimeType`：GIF / WebP 且系统为 Android 9（API 28）及以上时，用 `ImageDecoder` 解码为 `AnimatedImageDrawable`（无限循环），放在 `ImageView`（`AndroidView`）中按计算好的显示尺寸播放；`onRelease` 时调用 `stop()` 停止动画省电。
- 任何失败（非动画 WebP、解码异常、单帧 GIF）都回退到已解码的首帧位图；API 26–27 仍显示首帧（旧行为）。首帧位图仍用于列表缓存与全屏查看（查看 GIF 时为静态首帧）。
- `ImageDataSupport.isAnimatedCandidate(mimeType)` 判定 GIF / WebP；输入仍受 6MB / 2048px 等既有校验约束。

### 4. 全屏查看重做（按调研结论）

新增纯函数文件 `ui/ImageZoomMath.kt`（可单测）：

| 函数 | 作用 |
|---|---|
| `zoomPanLimit(containerW, containerH, imageW, imageH, scale)` | Fit 基准下的最大平移量：`max(0, (图宽/高 × fit × scale − 容器) / 2)`，某方向未溢出则锁定为 0 |
| `clampZoomOffset(x, y, limit)` | 把平移量钳制在对称范围内 |
| `focalZoomOffset(x, y, pivotX, pivotY, oldScale, newScale)` | 焦点缩放 `t' = (t − p) × r + p`：锚点下方内容保持不动（双击锚点） |
| `panZoomOffset(x, y, panX, panY, oldScale, newScale)` | `transformable` 增量近似：`t' = (t + pan) × r`（先平移再以中心缩放） |

`ImageZoomDialog` 同步更新：
- 外层 `clipToBounds()`：放大后不再画到容器外；`onSizeChanged` 记录容器尺寸；
- 双指缩放 1×–6× + 拖动：每帧用 `panZoomOffset` 算新偏移并立刻按 `zoomPanLimit` 钳制（旧实现只按 `屏幕 × (scale−1)/2` 近似，对 Fit 留白图片不准确）；
- 双击：以双击点（相对容器中心）为锚点，1× ↔ 2.5×，220ms `FastOutSlowInEasing` 单进度动画同时驱动缩放与平移；手势开始会取消进行中的动画；
- 容器尺寸变化（旋转 / 分屏）时重新钳制偏移；轻点 / ✕ / 返回关闭不变。

### 5. 代码与文档

- `ImageDataSupport.kt`：`MarkdownImageLinePattern` 支持可选 title；`ParsedImage` 三个成功分支增加 `title / widthDp / heightDp`；新增 `parseDimension`、`isAnimatedCandidate`。
- `Markdown.kt`：`MarkdownBlock.InlineSvg / RasterImage` 增加 `caption / widthHintDp / heightHintDp`；块解析透传 title 与尺寸；行内解析增加 `<img>` 标签处理；`MarkdownSvgImage / MarkdownRasterImage` 支持图注、尺寸提示、动图分支；抽出 `ImageCaption / ImageLoadingPlaceholder / ImageFailureText / imageCaptionText`、`MarkdownAnimatedImage / createAnimatedDrawable`；重写 `ImageZoomDialog`；导入相应 Compose / Android API 并按字典序整理 import。
- README：功能表「内嵌图片」更新、源码结构新增 `ImageZoomMath.kt`、测试计数更新。

### 6. 测试与验证

- 新增 `ImageZoomMathTest`（6 项）：Fit 下 1× 不可拖、2×/4× 仅溢出方向可拖且数值正确、竖图与非法尺寸、边界钳制、焦点缩放锚点内容不动（含一般公式校验）、`panZoomOffset` 先平移后缩放与旧缩放非法兜底。
- `ImageDataSupportTest` 增 4 项（共 14 项）：Markdown title 解析（远程 / 位图 / 无 title）、HTML `title` 与 `width/height`（含 `px` 后缀、百分比 / 非法值忽略）、`parseDimension` 钳制与非法值、`isAnimatedCandidate` 仅 GIF / WebP。
- `MarkdownTest` 增 2 项（共 47 项）：解析器捕获 title 与 HTML 尺寸提示（位图 / SVG）；行内 `<img>` 标签只显示 alt（http 链接、data 空 alt「图片」、不完整标签保持原文）。
- **实际执行**：`ImageDataSupport.kt`、`ImageZoomMath.kt`、`SvgSupport.kt`、`SvgCssSupport.kt`、`MarkdownTextSupport.kt` 及其测试用 Kotlin 2.0.21（JDK 17）编译，JUnit 4.13.2 运行：`ImageDataSupportTest`（14）+ `ImageZoomMathTest`（6）+ `SvgCssSupportTest`（17）+ `MarkdownTextSupportTest`（8）共 **45 项全部通过**。
- **未执行**：Android / Compose 完整编译、`./gradlew test`、真机 `ImageDecoder / AnimatedImageDrawable` 播放与全屏缩放手感（按约定不构建）；`Markdown.kt`、`ImportSupport.kt`、`MarkdownTest.kt` 只做语法扫描、括号配平与单位纪律检查（0 违规）。
- 全项目测试规模：28 个测试类 / 242 项。

## v2.27.0 — 2027-01-02

**图片渲染增强**：在已有「SVG data URI / `<svg>` 原文块 / http(s) 图片链接卡片」的基础上，新增**内嵌位图（PNG / JPEG / WebP / GIF / BMP data URI）**与 **HTML `<img>` 标签**的离线渲染，图片展示尺寸、失败兜底、缓存与全屏查看（缩放 / 拖动）一并补齐。基线为 v2.26.2（versionCode 149），版本号升至 v2.27.0（versionCode 150），SemVer 记为 Minor（新增能力，无破坏性变更；未新增依赖）。**未构建 APK/AAB**；新增的纯函数模块已在 JVM 上用 Kotlin 2.0.21 + JUnit 4 实际执行（见第 5 节），Compose 相关部分只做静态核对。

### 1. 背景与目标

v2.26.x 的图片渲染只覆盖：`![alt](data:image/svg+xml,…)`、`<svg>…</svg>` 原文块、`![alt](https://…)`（只显示为链接卡片，不联网加载）。AI 生成的笔记里还常见两类图片，此前都不支持、会被当普通文字（露出整段 base64）：

- `![alt](data:image/png;base64,…)` / `data:image/jpeg` / `webp` / `gif` / `bmp`（位图型 data URI）；
- `<img src="data:image/png;base64,…" alt="…">`（HTML 标签写法，`src` 也可能是 SVG data URI 或 http(s) 链接）。

另外图片只能按容器宽度静态显示，密集图示无法放大查看。

### 2. 识别与解析（新增 `ui/ImageDataSupport.kt`，纯 Kotlin）

- **整行图片语法统一解析** `parseImageBlockLine(line)`：
  - Markdown `![alt](url)`（独占一行，允许前导 ≤3 空格）；
  - HTML `<img …>` / `<img … />`（独占一行，属性大小写不敏感，支持双引号 / 单引号 / 无引号值，`alt` 可含中文与空格）；
  - 按 `src` / `url` 分类：`data:image/svg+xml…` → Svg（交给 `SvgSupport` 原有校验）；`data:image/<位图>` → Raster；`http(s)://` → Remote（继续显示为图片链接卡片）；其它 → None（按普通文本）。
- **位图 data URI 校验** `parseRasterDataUri`：
  - 只接受白名单 MIME：`image/png`、`image/jpeg`、`image/jpg`、`image/webp`、`image/gif`、`image/bmp`；
  - 大小上限：编码后的 data URI ≤ **8 MB**、base64 解码前按 2× 上限准入、二进制 ≤ **6 MB**（先于解码拒绝，避免内存峰值）；
  - 支持 `;base64,` 与百分号编码（位图用字节级百分号解码，不经过 String，避免破坏二进制）；非十六进制 `%XX` / 截断视为非法；
  - **以文件头魔数为准**识别真实格式（PNG / JPEG / GIF87a·89a / RIFF…WEBP / BM），声明 MIME 写错时按实际格式渲染；不是受支持位图直接判非法（不把任意二进制交给 BitmapFactory）；
  - 非法载荷（坏 base64、非图片数据、超限、不支持的 MIME）→ `ParsedImage.Invalid`，解析层回退为普通段落显示原文，便于用户修正。
- **辅助**：`looksLikeImageBlockLine`（段落收集时判断是否图片行，只做正则）；`containsEmbeddedRasterImage` / `containsHtmlImageTag`（纯文本笔记自动识别 Markdown）；`linearizeDataImageLinesForPreview`（列表摘要 / 纯文本导出把整行图片 data URI 替换为 alt，空 alt 显示「图片」）。
- `ImportSupport.looksLikeMarkdown`：样本含内嵌位图或独占一行的 `<img>` 标签时直接按 Markdown 预览，不再把纯图片笔记留在纯文本模式里显示 base64。

### 3. 渲染（`Markdown.kt`）

- 模型新增 `MarkdownBlock.RasterImage(mimeType, bytes, alt, startOffset)`；块解析把原来的「仅 SVG 图片行」判断替换为统一的 `ImageDataSupport.parseImageBlockLine`（Svg / Raster / Remote / Invalid / None 五分支），`<svg>…</svg>` 原文块与 http 图片链接卡片行为不变。
- **解码**：`decodeRasterBitmap()` 在 `Dispatchers.Default` 上先 `inJustDecodeBounds` 读尺寸，再按 2 的幂设置 `inSampleSize` 使单边 ≤ 2048px 后解码为 `ARGB_8888`；损坏 / 不支持编码返回失败，UI 显示「无法显示的图片：alt」。
- **缓存**：`RasterBitmapCache` LRU（按内容哈希 + 字节数索引，最多 8 项 / 总像素约 1200 万 ≈ 48MB），与 SVG 的 `SvgRenderCache` 同策略；命中时同步出图不闪进度圈。
- **展示尺寸** `MarkdownRasterImage`：
  - 宽图（原始宽度 ≥ 200px）铺满可用宽度；小图按原始 dp 尺寸显示不放大；
  - 超高图按屏幕高度 70% 上限等比收窄，一屏可见全貌；
  - 圆角 6dp、水平居中；首次解码期间显示 120dp 高度的进度占位。
- **行内**：`MarkdownImagePattern` 扩展为同时匹配 `data:image/…`；行内 data 图片（非独占一行）只显示 alt 文字（空 alt 显示「图片」），不生成点不开的链接、不暴露 base64；http(s) 行内图片仍为可点击链接。
- **全屏查看** `ImageZoomDialog`（SVG 渲染结果与位图共用，二者都是 `Bitmap`）：点击图片进入黑色全屏 Dialog，`Image` 以 `Fit` 居中；`transformable` 支持双指缩放 1×–6× 与放大后拖动平移（按屏幕尺寸钳制范围），双击在 1× / 2.5× 间切换，轻点、右上角「✕」或系统返回关闭。
- 搜索：`RasterImage` 的搜索展示文本只取 alt（位图数据不进搜索索引）；`containsSourceOffset` 映射到 alt 的源位置。

### 4. 兼容与边界

- 未新增依赖、未改数据库 / 备份 / WebDAV / 偏好；`Markdown.kt` 的 `InlineSvg`、`Image`（链接卡片）、SVG 的 CSS 预处理全部保留。
- 本地文件路径（`file://` / 相对路径）与远程图片联网加载仍不支持（离线优先，避免新增存储 / 网络权限面）；GIF / 动画 WebP 只渲染首帧（`BitmapFactory` 静态解码）。
- 单张位图上限定为 6MB / 2048px 单边，避免长笔记多张大图导致内存与卡顿。

### 5. 测试与验证

- 新增 `ImageDataSupportTest`（10 项）：PNG base64 解码与 MIME 识别、百分号编码二进制解码、声明 MIME 与魔数不一致时按魔数纠正、非法载荷（坏 base64 / 非受支持 MIME / 非图片数据 / 相对路径 / 普通文本）、超长 data URI 解码前拒绝、五种格式魔数识别、HTML `<img>`（data 位图 / 单引号+无引号+大写 / 远程 / SVG data / 非整行 / 相对路径）、HTML 属性解析（双引号 / 单引号 / 无引号 / 大小写 / 带空格值）、摘要线性化、内嵌位图自动识别。
- `MarkdownTest` 新增 6 项：位图 data URI 图片行成为 `RasterImage` 块、`<img>` 标签（data 位图 / 远程链接）、非法图片行回退段落、行内 data 图片只显示 alt、列表摘要替换为 alt、位图块搜索只取 alt。
- **实际执行**：`ImageDataSupport.kt` + `ImageDataSupportTest.kt`（连同 `SvgSupport.kt`、`SvgCssSupport.kt`、`MarkdownTextSupport.kt` 及各自测试）用 Kotlin 2.0.21（JDK 17）编译，JUnit 4.13.2 运行：`ImageDataSupportTest` / `SvgCssSupportTest` / `MarkdownTextSupportTest` 共 35 项全部通过。
- **未执行**：Android / Compose 完整编译、`./gradlew test` 与真机 `BitmapFactory` 解码 / 全屏缩放交互（按约定不构建）；`Markdown.kt` / `ImportSupport.kt` / `MarkdownTest.kt` 改动只做语法扫描、括号配平与单位纪律检查（0 违规）。
- 全项目测试规模：27 个测试类 / 230 项。

## v2.26.2 — 2027-01-02

**修复 v2.26.1 之后「SVG 现在是蓝的了」**：变量全部落到同一个蓝灰兜底色。基线为 v2.26.1（versionCode 148），版本号升至 v2.26.2（versionCode 149），SemVer 记为 Patch。**未构建 APK/AAB**；纯 Kotlin 预处理已在 JVM 上用 Kotlin 2.0.21 + JUnit 4 实际执行（17/17），并用 Chromium 渲染用户提供的原图核对观感。

### 1. 现象与根因

用户提供的原图（`viewBox="0 0 680 430"` 的多元宇宙分支图）里：

- `<style>` 只写了 `text { fill: var(--foreground) }`、`.muted { fill: var(--muted-foreground) }`、`.panel { fill: var(--card); stroke: var(--border); rx: 12 }`、`.node-bg { fill: var(--node-bg); stroke: var(--node-border) }`、`.node-text { fill: var(--node-text); font-size: 12px }`，以及若干 `stroke="var(--viz-series-1…5)"`；
- 元素上还用了 `class="node-bg c-blue"`、`c-teal`、`c-purple`、`c-amber`、`c-green`、`c-pink`、`c-red`、`c-gray`；
- **但这份 SVG 自身没有定义任何一个变量，也没有定义 `.c-blue` 等颜色类**——它们原本来自生成该图的网页（宿主页面）的全局主题样式表（`--foreground`、`--card`、`--border`、`--viz-series-N` 等是常见的 shadcn / Tailwind 主题 token）。

v2.26.1 解决了「CSS 变量让 AndroidSVG 整表失效 → 全黑」，但对**未定义变量一律用了同一个兜底色 `#334155`**（蓝灰 slate-700）：`--card`、`--node-bg`、`--node-text`、`--foreground`、`--node-border` 全部变成同一种蓝灰 → 三块面板、节点、文字全是蓝灰色（文字与底色同色，看不见），看上去就是「整张图变成蓝的色块」。

### 2. 修复内容（`SvgCssSupport.kt`）

不再用单一兜底色，而是**按变量名语义**给出内置的深浅两套主题色；对缺失的颜色类按颜色名补规则：

| 变量 / 类名 | 浅色主题 | 深色主题 |
|---|---|---|
| `--background` / `--bg` / `--page` | `#f8fafc` | `#0f172a` |
| `--foreground` / `--text` / `--fg` | `#0f172a` | `#e2e8f0` |
| `--card` / `--panel` / `--surface` / `--popover` | `#ffffff` | `#1e293b` |
| `--muted` / `--muted-foreground` | `#f1f5f9` / `#64748b` | `#334155` / `#94a3b8` |
| `--border` / `--outline` / `--divider` | `#e2e8f0` | `#334155` |
| `--primary` / `--accent` / `--ring` | `#6366f1` | `#818cf8` |
| `--destructive` / `--error`；`--success`；`--warning` | `#ef4444`；`#16a34a`；`#d97706` | `#f87171`；`#4ade80`；`#fbbf24` |
| `--viz-series-1…5`（也认 `--series-N` / `--chart-N` / `--cat-N`） | 蓝 `#2563eb`、青 `#0d9488`、紫 `#7c3aed`、琥珀 `#d97706`、绿 `#16a34a`（循环 8 色） | 同左（系列色不随主题变） |
| `--node-text` / `--chip-text`（含 node + text） | `#ffffff`（彩色节点上的白字） | `#ffffff` |
| `--node-bg` / 其它含 `bg`/`fill`/`surface`/`card`/`panel` 的未知变量 | 卡片底色 `#ffffff` | `#1e293b` |
| `--node-border` / 含 `border`/`stroke`/`outline` 的未知变量 | 边框色 `#e2e8f0` | `#334155` |
| 仍无法推断的未知变量、`oklch()` 等无法解析的颜色 | `#64748b` | `#94a3b8` |

- **缺省颜色类**：扫描 `class="…"` 里被引用、但整个样式表都没有定义的颜色类名（`c-blue`、`c-teal`、`c-purple`、`c-amber`、`c-green`、`c-pink`、`c-red`、`c-gray`、`node-red`、`bg-green-500`、`fill-teal` 等，识别 `c-/color-/fill-/bg-/node-/badge-/tag-/chip-/dot-/line-/stroke-/text-` 前缀与 `-<色名>` 后缀），按内置 27 色调色板（Tailwind 500 量级）补 `.类名{fill:颜色}`；规则**追加在最后一个 `<style>` 末尾**，同等优先级下后出现者生效，因此 `class="node-bg c-blue"` 会以蓝色覆盖 `.node-bg` 的基础填充；若整份 SVG 没有 `<style>`，则在 `</svg>` 前插入一个 `<style>`。
- 同一变量出现在呈现属性里（如 `<line stroke="var(--viz-series-1)">`）也走同一套语义解析；`var(--x, fallback)` 仍优先用字面 fallback。
- 语义默认值只用于「SVG 内确实没有定义」的变量：SVG 自带 `:root{--card:#…}` 时仍严格使用 SVG 自己的值；深浅色仍跟随应用主题（`prefers-color-scheme` 分支 + 主题默认值）。

以用户原图为例，预处理后浅色输出为：

```
text{fill:#0f172a} .muted{fill:#64748b}
.panel{fill:#ffffff;stroke:#e2e8f0;rx:12} .node-bg{fill:#ffffff;stroke:#e2e8f0}
.node-text{fill:#ffffff;font-size:12px}
.c-blue{fill:#3b82f6} .c-teal{fill:#14b8a6} .c-purple{fill:#a855f7} .c-amber{fill:#f59e0b}
.c-green{fill:#22c55e} .c-pink{fill:#ec4899} .c-red{fill:#ef4444} .c-gray{fill:#6b7280}
```

连线 `stroke="var(--viz-series-1…5)"` 依次变成 `#2563eb / #0d9488 / #7c3aed / #d97706 / #16a34a`。

### 3. 测试与验证

- `SvgCssSupportTest` 扩充到 17 项：原 13 项（其中「未定义变量 / 无法解析颜色」的期望由 `#334155` 更新为 `#64748b`，深色 `#94a3b8`）+ 新增 4 项：
  - `hostThemeOnlyDiagram_lightTheme_getsSemanticColorsAndColorClasses`：直接使用用户粘贴的原图，断言 `text` / `.muted` / `.panel` / `.node-bg` / `.node-text` 的浅色语义色、5 条 `viz-series` 连线的系列色、7 个 `c-*` 类的生成规则出现在样式表末尾且颜色正确、未引用的 `c-red`（测试样例里未引用）不会凭空生成；
  - `hostThemeOnlyDiagram_darkTheme_getsDarkSemanticColors`：深色语义色与不随主题变化的节点 / 连线色；
  - `hostThemeVariablesInAttributes_getSemanticDefaults`：`fill="var(--card)"` / `stroke="var(--border)"` / `fill="var(--foreground)"` / `stroke="var(--viz-series-3)"` 在深浅主题下的解析；
  - `colorClassesWithoutAnyStyleBlock_getGeneratedStyleElement`：没有 `<style>` 时自动补 `<style>`。
- **实际执行**：`SvgCssSupport.kt` + `SvgCssSupportTest.kt` 用 Kotlin 2.0.21（JDK 17）编译，JUnit 4.13.2 运行：17/17 通过。
- **渲染核对**：把用户原图经预处理后的浅色 / 深色版本放进 Chromium（Playwright）截图：浅色面板 `rgb(255,255,255)`、正文文字 `rgb(15,23,42)`、节点依次为蓝 `rgb(75,140,246)` / 青 `rgb(20,184,166)` / 粉 `rgb(236,72,153)` / 灰 `rgb(107,114,128)`；深色面板 `rgb(30,41,59)`、文字 `rgb(226,232,240)`，节点色不变；两张截图人工复核均无异常黑 / 蓝色块，文字清晰可读。
- **未执行**：Android / Compose 完整编译与 `./gradlew test`（按约定不构建）；本轮只改了纯 Kotlin 的 `SvgCssSupport.kt` 与测试，`Markdown.kt` 未改动，仍按 v2.26.1 的静态检查结果（语法 / 配平 / 单位纪律 0 违规）。

## v2.26.1 — 2027-01-02

**修复：预览里内联 SVG 整张图变成纯黑（用户截图复现）**。基线为 v2.26.0（versionCode 147），版本号升至 v2.26.1（versionCode 148），SemVer 记为 Patch（只修缺陷，不改数据 / 备份 / 协议）。**未构建 APK/AAB**；新增的纯 Kotlin 预处理已在 JVM 上用 Kotlin 2.0.21 + JUnit 4 实际执行，并用 Chromium 对拍验证（见第 4 节）。

### 1. 现象与根因

用户截图：浅色主题的预览页里，原本是一张「多元宇宙分支」流程图的 SVG（编辑态可见 `<rect class="node-bg c-teal" …/>`、`<text class="node-text" …>`、`.panel` 等 class 写法），渲染结果只剩三块**纯黑圆角矩形**，里面看不到任何文字和彩色节点。

根因在 AndroidSVG 1.4 的 CSS 解析器（`CSSParser`，已对照其 1.4 源码核对）：

| 触发点 | AndroidSVG 1.4 的行为 |
|---|---|
| `<style>` 里的 CSS 自定义属性声明（`:root { --bg: #fff; --panel: #fff; … }`，AI 生成的 SVG 极常见） | `CSSTextScanner.nextIdentifier()` 不认 `--bg`，返回 null → `parseDeclarations` 抛「Expected ':'」→ `parseRuleset` 捕获后**终止整个样式表解析**，后面的 `.panel{fill:var(--panel)}`、`.c-teal{fill:var(--teal)}` 等规则全部丢失 |
| `var(--x)` 写在声明值里 | 即使样式表没被前面的自定义属性带崩，`fill: var(--x)` 交给 `parseColourSpecifer` 也会解析失败并返回 null（被 try/catch 吞掉）→ 该声明不生效 |
| `@media (prefers-color-scheme: dark) { … }` | `parseMediaList` 把 `prefers-color-scheme` 当媒体类型后，遇到 `:` 而不是 `{` → 抛「Invalid @media rule」→ 同样**终止整个样式表解析** |
| `:is()` / `:where()` / `::before` 等 Selectors 4 语法 | 抛「Unsupported pseudo class」→ 终止整个样式表解析 |

样式表一旦丢失（或 `fill` 声明失效），SVG 的 `fill` 就回落到规范默认值 **黑色**：`.panel`、`.node-bg` 等矩形全是黑底，`.node-text` 的文字也是黑色，于是一整张图看上去就是「三块纯黑」。

### 2. 修复内容

新增 `ui/SvgCssSupport.kt`（纯 Kotlin，可 JVM 单测），在 `SVG.getFromString` 之前对 SVG 做兼容预处理：

1. **CSS 变量**：解析 `<style>` 里所有 `--name: value` 声明（`:root` / `svg` / 任意选择器，后定义覆盖先定义，支持 `style="--x:…"` 内联定义）；从规则中删除自定义属性声明，把 `var(--x)`、`var(--x, fallback)` 及嵌套变量递归展开成实际值；无法解析的变量用主题中性色兜底（浅色主题 `#334155`、深色主题 `#E2E8F0`），不再回落成黑色。
2. **`@media`**：`(prefers-color-scheme: dark/light)` 按**应用当前深浅色**（`surface` 亮度判定）只保留匹配的一支并展开内部规则——SVG 现在跟随应用主题；`print` 丢弃；其余无法求值的特性查询保留内容；`@supports` / `@keyframes` / `@font-face` / `@import` / `@charset` 等 at-rule 整条丢弃。
3. **选择器**：含 AndroidSVG 不支持的伪类（`:is` `:where` `:has` `:focus-visible` 等）、伪元素（`::`）或 CSS 嵌套（`&`）的规则整条丢弃，不再让一条坏选择器把整张样式表带崩；受支持的规则（含 `:hover`、`:root`、`:nth-child` 等）保留。
4. **颜色写法**：`rgb(r g b / a)`、`hsl(h s% l% / a)` 等现代空格 / 斜杠语法转成 `rgba(r,g,b,a)` / `hsla(...)`；`oklch()`、`color-mix()`、`lab()` 等 AndroidSVG 解析不了的颜色值替换为主题中性色（CSS 规则、内联 `style` 与 `fill="…"` / `stroke="…"` 等呈现属性三处都处理）；`#hex`、命名色、`none`、`currentColor`、`transparent`、`url(#grad)` 原样保留。
5. **`<style>` 规范化输出**：去掉 CDATA / `<!-- -->` / 注释 / `!important`，重新输出干净的 `选择器{属性:值;…}`；`url(data:…;base64,…)` 里的分号不会被误当声明分隔符。
6. `Markdown.kt`：`renderSvgToBitmap(svg, density, darkTheme)` 先调 `SvgCssSupport.prepareSvg(svg, darkTheme)` 再交给 AndroidSVG；`SvgRenderCache` 的键增加 `darkTheme`，切换深浅色主题后重新渲染并缓存；`MarkdownSvgImage` 用 `MaterialTheme.colorScheme.surface` 亮度判定深色主题。
7. 不改变原有安全边界（仍在校验阶段拒绝 `<script`、超限、非 `<svg>` 根元素）；预处理只作用于已通过校验、即将渲染的 SVG 文本。

### 3. 保留 / 兼容

- 不含 `<style>`、也不含 `var()` / 现代颜色写法的 SVG：输出与输入语义一致（无样式、普通 `fill="red"` 等不受影响）。
- 用户提供的 SVG 原文（`svg` 字段）不改写：预处理只发生在渲染前的临时字符串上，预览、复制、备份仍是原文。
- 依赖、数据库、备份、WebDAV、偏好文件均未改动。

### 4. 测试与验证

- 新增 `SvgCssSupportTest`（13 项）：`:root` 变量展开到 class 规则、`@media (prefers-color-scheme)` 随深浅色取舍、未定义变量的主题兜底、`var()` fallback 与嵌套 / 前向引用、内联 `style="--x"` 变量提取与清理、不支持的伪类规则被丢弃但保留其余规则、`@charset/@import/@supports/@keyframes/@media print` 丢弃与 `@media screen` 展开、注释 / CDATA / `!important` 规范化、`rgb()/hsl()` 斜杠语法转换、`oklch()/color-mix()` 兜底、呈现属性与内联 style 的颜色规范化、类截图结构的整份图示样式表（亮 / 暗两套断言）、无样式 SVG 原样返回。
- **实际执行**：`SvgCssSupport.kt` + `SvgCssSupportTest.kt` 用 Kotlin 2.0.21（JDK 17）编译并以 JUnit 4.13.2 运行：13/13 通过。
- **浏览器对拍**：把「复刻截图结构的图示 SVG」原始版与预处理版分别放进 Chromium（Playwright），在 `prefers-color-scheme: light` 与 `dark` 两种配色下截图逐像素比较：原始版（浏览器原生支持 `var()` 与 `@media`）与预处理版差异像素为 0（亮色均 246/248/249 色调、暗色均 24/34/52 色调），证明预处理后的颜色与原始 CSS 语义等价。
- 已对照 AndroidSVG 1.4 源码（`CSSParser.java` / `SVGParser.java`）确认 `--name`、`var()`、特性查询 `@media`、Selectors 4 伪类会分别导致样式表终止或声明失效并回落黑色，以及 `rgb/rgba/hsl/hsla` 只支持逗号或空格数值、不支持 `/` 透明度写法。
- **未执行**：Android / Compose 完整编译、`./gradlew test` 与真机位图渲染（按约定不构建）；`Markdown.kt` 改动只做语法扫描、括号配平与单位纪律检查（0 违规）。

## v2.26.0 — 2027-01-01

**合并用户的内联 SVG「图片渲染」并修复其问题**。基线为本仓库 v2.25.0（versionCode 146）；用户上传的 `an-jian-notes-v2.23.0-source.zip` 实际是基于 v2.22.1 的源码 + 内联 SVG 渲染（AndroidSVG 1.4），**不包含** v2.23.0 / v2.24.0（公式） / v2.25.0（文本格式）的改动。本版以 v2.25.0 为基线把用户的 SVG 功能完整合入，同时修掉其代码与测试里的若干编译 / 运行时 / 安全问题，版本号升至 v2.26.0（versionCode 147），SemVer 记为 Minor。**按约定未构建 APK/AAB**；纯函数部分已在 JVM 上用 Kotlin 2.0.21 + JUnit 4 实际执行（见第 6 节），AndroidSVG 位图渲染与 Compose 集成只做静态核对 + 对照 AndroidSVG 1.4 的 javap 签名。

### 1. 合并内容（来自用户的 v2.23.0 图片渲染）

- 新依赖 `com.caverock:androidsvg:1.4`（Apache-2.0，约 0.3 MB）写入 `gradle/libs.versions.toml` 与 `app/build.gradle.kts`；未引入任何网络图片加载依赖。
- 新增 `ui/SvgSupport.kt`（原样保留功能，做了修复与增强，见第 2 节）：`data:image/svg+xml`（base64 / UTF-8 百分号编码）解码、`<svg>…</svg>` 原文块识别、512KB 上限、`<script` 拒绝、`</svg>` 结束行扫描。
- `Markdown.kt`：新增 `MarkdownBlock.InlineSvg(svg, alt, startOffset)`；解析独占一行的 `![alt](data:image/svg+xml,…)` 与行首的 `<svg>…</svg>` 块；渲染为 `MarkdownSvgImage`（后台线程 `renderToBitmap`、占位进度圈、失败提示、`BoxWithConstraints` 限制展示宽度）；搜索只取 alt；`containsSourceOffset` / `blockSearchSegments` / `MarkdownBlockRenderer` 分支补齐。
- 新增 `SvgSupportTest`（用户原 17 项 + 本版扩充到 23 项）。
- 与 v2.24.0 / v2.25.0 共存：公式块（`Math`）、图片链接卡片（`Image`）、SVG（`InlineSvg`）三种块互不干扰；`startsSpecialBlock` 同时识别 Markdown 公式 / 图片 / SVG 起始行；列表摘要预处理按「公式线性化 → SVG 图片行替换 alt」顺序执行。

### 2. 修复用户实现中的错误（逐条）

| 现象 | 原因 | 修复 |
|---|---|---|
| **无法编译**：`containsSourceOffset` 里 `is MarkdownBlock.InlineSvg -> block.alt.containsSourceOffset(...)` 报 `unresolved reference: block` | 扩展函数以 `when (this)` 分派，没有 `block` 这个变量（应写 `alt`） | 改为 `is MarkdownBlock.InlineSvg -> alt.containsSourceOffset(sourceOffset)` |
| **无法编译**：`document.renderToPicture(targetWidth.toFloat(), targetHeight.toFloat())` | AndroidSVG 1.4 的 `renderToPicture` 只有 `()`、`(int, int)`、`(RenderOptions)`、`(int, int, RenderOptions)` 重载（已用 `javap` 核对），没有 `(Float, Float)` | 改传 `Int`：`renderToPicture(targetWidth, targetHeight)`；同时去掉多余的 `picture == null` 判断（Java 端返回平台类型，真正失败会抛异常并被外层捕获） |
| SVG 图片的 alt 文本变成 `架构图](data:image/svg+xml;…)`，列表搜索 / 偏移 / `SvgSupportTest` 的 `parser_imageLine_becomesInlineSvgBlock` 全部对不上 | alt 用 `line.asSourceText(altRange.first)` 构造，该函数从起点截到**行尾**，把 `](data:…)` 一并截入 | 新增 `SourceLine.sliceAsSourceText(start, endExclusive)`，只取 alt 捕获组范围；测试同时断言 alt 不含 `data:` |
| 极瘦高 SVG（如 `100×20000`）会生成 2048 宽 × 约 40 万高的位图，直接 OOM | 只按宽度封顶：`scale = min(宽×密度, 2048)/宽`，高度 = 高 × scale 不受限 | 宽、高**同时**按 2048px 封顶：`scale = min(密度, 2048/宽, 2048/高)`；`documentWidth/documentHeight` 为 NaN / Infinity（百分比尺寸等）时也先回退 viewBox，两处都不合法则判失败 |
| 测试 `utf8Payload_plusSignStaysLiteral` 恒失败 | 断言 `validSvg.contains("+")`，但 `validSvg` 本身根本不含 `+`（用户实现里的测试缺陷，旧测试未真正运行过） | 改用载荷里确实带 `+` 的 SVG（`<!-- a+b -->`），并断言解码结果与原文一致 |
| `<html><svg>…</svg></html>` 这类 HTML 包裹的内容能通过校验进入渲染层才失败 | `validateSvg` 只做 `svg.contains("<svg")` | 改为根元素正则：允许 BOM、XML 声明、前置注释与 DOCTYPE，之后必须是 `<svg` 起始；`<rect/>`、HTML 包裹均被拒 |
| 超长 data URI 会先做 base64 / 百分号解码再被 512KB 上限拒绝，产生不必要内存峰值 | 只校验解码后的 `svg.length` | 新增 `MAX_SVG_URI_LENGTH`（编码前体积 ×3 + 256）在解码前准入；base64 解码前再按 2× 上限准入 |
| 百分号解码把 `%-1` 当成合法字节 `0xFF` | `substring(...).toIntOrNull(16)` 接受负号 | 改为逐字符十六进制校验（`hexDigit`），非 `0-9a-fA-F` 一律返回 null |
| 同一张 SVG 每次进出详情 / 重组都要重新解析 + 光栅化 | 只在 Composable 内 `remember`，离开组合即失效 | 新增进程内 `SvgRenderCache`（8 项 / 总像素约 1200 万 ≈ 48MB 的 LRU），命中时同步出图不闪进度圈；失败结果不缓存，重进可重试 |
| 卡片摘要 / 纯文本导出露出 `![alt](data:image/svg+xml;base64,AAAA…)` 长串 | 预览预处理不认识 SVG data URI，行内解析器也只认 `http(s)` 图片 | 新增 `SvgSupport.linearizeSvgImageLinesForPreview`：整行 SVG 图片替换为 alt（空 alt 显示「图片」），接入 `markdownToListPreview` / `markdownToPlainText` 预处理 |
| 只有 `<svg>…</svg>` 或 SVG data URI 图片的纯文本笔记不会自动进入 Markdown 预览（显示源码） | `ImportSupport.looksLikeMarkdown` 只认常见 Markdown 语法 | 新增 `SvgSupport.containsSvgContent`（原文块或整行 data URI 图片），`looksLikeMarkdown` 命中即返回 true |

### 3. 保留的行为（与用户版一致）

- `![alt](data:image/svg+xml,…)` 必须独占一行；远程 `http(s)` 图片仍走 v2.25.0 的图片链接卡片，不加载网络图片；本地文件路径不渲染。
- 校验失败（编码损坏 / 缺根元素 / 含 `<script` / 超限）的 SVG 图片行与未闭合 `<svg` 块按普通段落展示原文；渲染失败显示「无法渲染的 SVG」+ alt。
- 单边 2048px、原文 512KB 上限、`<script` 纵深防御、不执行脚本 / 不加载外部资源。
- 已知边界：SVG 滤镜等 AndroidSVG 不支持的特性可能缺省绘制；data URI 内不能含未编码的 `)`。

### 4. 代码与文档

- `Markdown.kt`：新增 `SvgRenderResult` / `SvgRenderCache` / `renderSvgToBitmap` / `MarkdownSvgImage`；`SourceLine.sliceAsSourceText`；模型新增 `InlineSvg`；导入新增 `Image` / `BoxWithConstraints` / `CircularProgressIndicator` / `asImageBitmap` / `ContentScale` / `Dispatchers` / `withContext` / `roundToInt`。
- `SvgSupport.kt`：在用户原文件基础上增加 `MAX_SVG_URI_LENGTH`、`SvgRootPattern`、`hexDigit`、`containsRawSvgBlock`、`containsSvgContent`、`linearizeSvgImageLinesForPreview`。
- `ImportSupport.kt`：`looksLikeMarkdown` 增加 SVG 识别。
- README：功能表新增「内联 SVG」、源码结构新增 `SvgSupport.kt`、测试计数更新；`gradle/libs.versions.toml`、`app/build.gradle.kts` 增加 AndroidSVG 依赖。

### 5. 版本与兼容性

- 版本 2.26.0（versionCode 147），基于 v2.25.0 的完整功能集（v2.23.0 九项优化 + v2.24.0 公式 + v2.25.0 文本格式）+ 用户的 SVG 图片渲染。
- 数据库（8）、备份 JSON / TXT / Markdown ZIP 格式、WebDAV 清单（2）、SharedPreferences 文件名与返回层级均未改动；可直接覆盖安装（AndroidSVG 为新增的纯 Java 依赖）。
- 用户上传包中的 README / CHANGELOG 仅作为参考合入，以本仓库更完整的 v2.25.0 文档为基线续写。

### 6. 验证

- 新增 / 合并测试：`SvgSupportTest` 23 项（原 17 项 + 修复 1 项恒失败用例 + 新增 6 项：非十六进制 `%XX`、超长 data URI 解码前拒绝、XML 声明 / 注释 / BOM 后的根元素、`containsSvgContent`、摘要线性化、列表摘要只显示 alt）。全项目 25 个测试类 / 197 项。
- **实际执行**：`SvgSupport.kt` 与其中 18 项纯函数用例用 Kotlin 2.0.21（JDK 17）编译并以 JUnit 4.13.2 运行，18/18 通过；其余 5 项解析器集成用例依赖 `Markdown.kt`（Compose），与 `Markdown.kt` / `ImportSupport.kt` 一起仅做语法扫描、括号配平、单位纪律检查（0 违规）与逐行审阅。
- 额外核对：下载 AndroidSVG 1.4 的 jar 用 `javap` 确认 `SVG.getFromString / getDocumentWidth / getDocumentHeight / getDocumentViewBox / renderToPicture(int,int)` 的实际签名，修正了用户代码里不存在的 `(Float, Float)` 重载调用。
- **未执行**：Android / Compose 完整编译与 `./gradlew test`（按约定不构建、不依赖 Android SDK）；位图渲染观感需在真机确认。

## v2.25.0 — 2027-01-01

**Markdown 文本格式识别与显示增强**：在 v2.24.0 的公式能力之外，补齐并增强「非公式」的文本排版能力——任务清单、Setext 标题、嵌套引用、行内高亮 / 下划线 / 自动链接、图片语法卡片，以及有序列表序号与摘要清洗的细节。基线为 v2.24.0（versionCode 145），版本号升至 v2.25.0（versionCode 146），按 SemVer 记为 Minor（新增可感知的格式支持，无破坏性变更；数据库、备份、WebDAV、偏好文件均未改动）。**按约定未构建 APK/AAB**；新增的纯函数已在 JVM 上用 Kotlin 2.0.21 + JUnit 4 实际执行（见第 5 节），Compose 相关改动只做静态核对。

### 1. 修复 / 增强的文本格式识别

| 格式 | v2.24.0 | v2.25.0 |
|---|---|---|
| 任务清单 `- [ ]` / `- [x]` / `- [X]` | 按普通列表项显示，`[ ]` 原样留在正文里 | 解析出勾选状态（`MarkdownListItem.task`），正文去掉标记；渲染为只读复选框 `☐` / `☑`（已勾选主色）；同样支持嵌套缩进；`[x]` 后必须紧跟空白才算标记（`[x]foo` 保持原文） |
| Setext 标题 | 只识别 `#` 开头的 ATX 标题，`标题` + `===`/`---` 会被当成普通段落 / 分隔线 | 段落紧跟 `===`（一级）或两个及以上 `-`（二级）时识别为标题；`---` 在段落之后按 CommonMark 规则优先作为二级标题下划线；单个 `-` 仍按空列表项处理 |
| ATX 标题尾部闭合 `#` | `## 标题 ##` 的 `##` 留在标题文字里 | 按 CommonMark 规则去掉尾部空白 + 可选的闭合 `#` 序列（`## 标题 ##` → `标题`）；`标题###` 这种 `#` 前无空白的写法保留原文 |
| 引用 `>` | 每行只剥一层 `>`，`>>` 会把多余的 `>` 当正文显示 | 连续剥离多层 `>` 得到嵌套深度（`>>`、`> >` 都算 2 层，最多 4 层）；单独一行 `>` 视为引用内空行（段落间隔） |
| 行内高亮 `==文本==` | 不识别，原样显示等号 | 识别为高亮底纹（复用主题的搜索高亮配色，深浅色主题都清晰）；开标记后不能是空白、闭标记前不能是空白，`a == b` 这类带空格的等号比较不触发；转义的 `\==` 不闭合 |
| 行内下划线 `<u>文本</u>` | 原样显示标签 | 识别为下划线文本（`TextDecoration.Underline`），未闭合时按原文输出 |
| 自动链接 `<https://…>` | 原样显示尖括号 | 识别 `<http://…>`、`<https://…>`、`<mailto:…>`（内容不能含空白或 `<`），显示为可点击链接；`<b>` 等其它尖括号内容保持原文 |
| 行内图片 `![alt](url)` | 显示为 `!` + 普通链接（alt 文字） | 识别为图片语法：空 alt 显示「图片」，其余显示 alt 文字并作为链接；点击打开 `url` |
| 独占一行的图片 `![alt](url)` | 按段落文本显示（`!` + 链接） | 识别为独立 `MarkdownBlock.Image` 块，渲染为「图片链接卡片」：左侧「图」徽标 + 标题（alt，空则「图片」）+ 链接地址（单行省略）+ `›`，整卡可点；离线不加载网络图片（应用无图片加载依赖，也不为主预览引入联网行为），仅支持 `http(s)://` 图片地址 |

### 2. 显示与排版改进

- **引用**：引用卡片左侧新增 3dp 主题色引用条（用 `drawBehind` 按卡片实际高度绘制，不参与布局测量）；嵌套层级按 `(depth - 1) × 12dp` 缩进并略降文字对比度（0.92 → 0.78）；`>` 空行渲染为 4dp 段落间隔。
- **任务清单**：条目左侧固定 24dp 复选框字形 `☐` / `☑`，颜色区分（未勾选 onSurfaceVariant、已勾选 primary）；正文仍支持全部行内格式（强调、链接、公式、高亮等）。
- **有序列表**：序号列宽由固定 30dp 改为按序号位数计算（`(长度 × 8 + 10)dp`，钳制 26–46dp），`10.`、`100.` 不再被截断。
- **图片卡片**：圆角 8dp、与代码块 / 引用同一套 `CardCorner` 语言；标题 `bodyLarge`、地址 `labelSmall` 省略显示，超长 URL 不撑破版心。
- **列表摘要（卡片预览）**：任务清单去掉 `[ ]` / `[x]` 只留正文；`==高亮==`、`<u>`、自动链接、行内图片都经行内解析器输出纯文字（独占一行的图片显示为替代文字，空 alt 显示「图片」，不再露出 `![` 语法）。

### 3. 代码与契约

- 新增纯 Kotlin 文件 `ui/MarkdownTextSupport.kt`（不依赖 Compose / Android，可独立单测）：
  - `parseTaskListMarker`（任务清单标记与正文偏移）；
  - `setextHeadingLevel`（Setext 下划线级别）；
  - `headingContentLength`（ATX 闭合 `#` 裁剪长度）；
  - `findHighlightClose`（`==…==` 闭合位置与空白边界）；
  - `findAngleAutolinkEnd`（`<https://…>` / `<mailto:…>` 结束位置）；
  - `findUnderlineClose`（`<u>…</u>` 闭合位置）；
  - `parseStandaloneImageLine`（独占一行图片语法，仅 `http(s)://`）；
  - `stripTaskMarkerForPreview`（摘要 / 纯文本导出清洗）。
- `Markdown.kt` 模型调整：`MarkdownBlock.Quote` 的行类型改为 `QuoteLine(depth, text)`；新增 `MarkdownBlock.Image`；`MarkdownListItem` 增加 `task: Boolean?`。`containsSourceOffset`、`blockSearchSegments`、`blockSearchDisplayText`、`MarkdownBlockRenderer` 全部分支补齐。
- `parseMarkdownInline` 增加 `highlightColor` 参数（默认黄色，界面渲染传主题搜索高亮色），新增图片 / 尖括号 / 高亮三个分支，全部在通用反斜杠转义与 `*`/`_` 标记判断之前处理，避免 `![`、`<u>`、`==` 被拆成普通字符。
- `MarkdownQuote` / `MarkdownList` 渲染更新，新增 `MarkdownImageCard`；`MarkdownInteractiveText` 的 `remember` 键加入高亮配色。

### 4. 与现有行为的兼容性

- 未改动任何存储、备份、WebDAV、数据库版本与偏好文件；仅影响 Markdown 预览、列表摘要与纯文本导出的显示。
- 已有 Markdown 测试保持不变并通过（本版未改动旧断言的期望值）；旧文档里的 `==`、`<…>`、`![…](…)` 只有在满足严格边界时才会被识别为新格式，普通文本（如 `a == b`、`<b>`、`<https://…>` 之外的尖括号内容）保持原文。
- 独占一行的 `![alt](http…)` 以前会渲染成「`!` + 链接文字」，现在渲染成图片卡片；非 http(s) 地址（如本地路径）不会被识别为图片块，仍按普通文本处理。

### 5. 测试与验证

- 新增 `MarkdownTextSupportTest`（8 项）：任务清单标记（勾选 / 未勾选 / 空格边界 / 非法输入）、Setext 级别、ATX 闭合 `#` 裁剪、高亮闭合与空白 / 转义边界、尖括号自动链接（http / mailto / 非链接 / 含空白 / 含 `<`）、`<u>` 闭合、独占一行图片（空 alt / 内嵌 / 后缀 / 本地路径 / 普通文本）、摘要任务标记清洗。
- `MarkdownTest` 新增 8 项：任务清单解析、Setext 标题、ATX 闭合 `#`、嵌套引用深度与空行、独占一行图片块、行内高亮 / 下划线 / 自动链接 / 图片、列表摘要去任务标记、引用行进入文本搜索段。合计 24 个测试类 / 174 项。
- **实际执行**：`MarkdownTextSupport.kt` + `MarkdownTextSupportTest.kt` 用 Kotlin 2.0.21 编译器（JDK 17）编译并以 JUnit 4.13.2 运行，8 项全部通过。**未执行**：Android / Compose 相关完整编译与 `./gradlew test` 未运行；`Markdown.kt`、`MarkdownTest.kt` 的新增代码仅做语法扫描、括号配平、单位纪律扫描（0 违规）与逐行审阅。

## v2.24.0 — 2027-01-01

**Markdown 公式能力增强**：公式识别从「只认 `$…$` 且只做字符串替换」升级为「完整定界符识别 + LaTeX 子集解析 + 行内线性化 + 独立公式结构化排版」。基线为 v2.23.0（versionCode 144），版本号升至 v2.24.0（versionCode 145），按 SemVer 记为 Minor（新增能力，无破坏性变更）。仍在离线、无第三方渲染库的前提下实现。**按约定未构建 APK/AAB**；新增的纯 Kotlin 公式模块已在 JVM 上用 Kotlin 2.0.21 编译器单独编译并以 JUnit 4 跑了 18 项断言（见第 6 节），与 Compose 的集成部分只做静态核对。

### 1. 调研与参考（网络检索）

| 参考 | 用到的结论 |
|---|---|
| KaTeX「Function Support」清单（GitHub Wiki） | 公式符号表的分组与覆盖范围（希腊字母、二元运算符、关系符、箭头、大型运算符、命名函数、定界符、间距命令的量级），以及 matrix / pmatrix / bmatrix / cases / aligned / array 等环境的定界符约定。 |
| remark-math / markdown-it-katex 的定界符规则（npm 文档、`@ziloen/remark-math` 说明） | `$…$` 与 `\(…\)` 为行内、`$$…$$` 与 `\[…\]` 为独立公式、围栏代码块可作公式块；单个 `$` 的边界要收紧（开头后不接空白、结尾前不接空白、结尾后不接数字），否则「$123, $123」这类价格写法会被误判成公式。 |
| Android 官方 `DrawScope.drawText` / `TextMeasurer` API 文档 | 用 `TextMeasurer.measure` 预先量出 `TextLayoutResult`、再用 `drawText(textLayoutResult, topLeft)` 直接绘制，是 Compose 1.4+ 的稳定文本绘制路径；据此把公式排版做成「先测量、算盒模型、再一次性绘制」。 |
| Tiqian Math、huarangmeng/latex（Compose / KMP 的 TeX 排版库，仅参考思路，未引入依赖） | 用 Compose 原生测量与基线做数学排版、公式继承正文字号与颜色、解析层与渲染层分离；本版因不新增依赖、且要求离线轻量，只保留「纯 Kotlin 盒模型 + Compose 测量适配」这一自研精简实现。 |

> 说明：以上第三方库均**未**加入 `build.gradle.kts`，本应用仍只有原来的 AndroidX / Compose / Room 依赖。

### 2. 公式识别（增强）

| 能力 | v2.23.0 | v2.24.0 |
|---|---|---|
| 行内 `$…$` | 任意两个 `$` 之间内容都按公式处理 | 收紧边界：开头 `$` 后不能是空白、结尾 `$` 前不能是空白 / 后不能是数字、内容不能是纯数字或金额（`5`、`12.50`、`1,299`）；`\$` 正确转为字面美元符号 |
| 行内 `$$…$$` | 与单个 `$` 混用，规则含糊 | 明确识别为公式（内容可跨行），文本中任意位置可用 |
| `\(…\)`、`\[…\]` | 不识别（`\(` 还会被当成被转义的普通括号） | 识别为行内 / 独立公式 |
| 独立公式 `$$` 块 | 只有单行能碰巧生效 | 支持单行、跨多行（首行 / 末行可带文字，最多向后找 400 行，未闭合则回退普通段落） |
| ```math / ```latex / ```tex / ```katex / ```stex 围栏 | 当普通代码块显示 | 作为独立公式块排版 |
| 自动识别（纯文本笔记转 Markdown 预览） | `containsMathFormula` 只找 `$…$` 且要求含反斜杠 | 交给 `MathNotation.containsMath`：五类分隔符 + 数学围栏都能识别；快速排除新增 `\` 触发字符（`\(`、`\[`、`\frac` 不再漏判）；价格写法不会把普通笔记误判成 Markdown |
| 列表卡片摘要 | `$$…$$` / `\[…\]` 以原始 LaTeX 出现在摘要里 | 独立公式先线性化为 Unicode 文本再进摘要 |
| 正文搜索索引 | 公式块被当普通段落文本 | 公式块不参与正文搜索（展示文本是排版结果而非字符串），不影响其它块命中计数 |

### 3. 公式解析（新增 `ui/math/`，纯 Kotlin）

- `MathLatexParser`：LaTeX 数学子集 → AST（`MathModel`），递归下降、永不抛异常（未知命令按正体命令名输出；残缺括号 / 环境按已读内容收尾；`%` 注释、`\\` 与 `\cr` 行分隔、`&` 列分隔）。
- `MathSymbols`：约 400 个命令的符号表（希腊字母、二元运算符、关系符、箭头、大型运算符、命名函数、定界符、`\mathbb` / `\mathcal` 字母映射、`\not` 取反表）；`\mathbb{A-Z}`、`\mathcal{A-Z,a-z}` 映射为对应 Unicode 数学字母。
- 结构支持：
  - 分式 `\frac` `\dfrac` `\tfrac` `\cfrac`、二项式 `\binom` `\dbinom` `\tbinom`（`a/b`、`C(n,k)`，复合分子分母自动加括号）；
  - 根式 `\sqrt{x}`、`\sqrt[n]{x}`；
  - 上下标 `^` `_` `'`（多级、`\limits` / `\nolimits` 覆盖默认位置），大型运算符 `\sum` `\prod` `\int` `\oint` `\bigcup`… 的上下限：`\sum` / `\lim` / `\max` 等上下堆叠，`\int` 系列在右侧；
  - 自适应定界符 `\left…\right`（含 `\middle`、`\left.` / `\right.` 空定界符）、`\big` `\Big` `\bigg` `\Bigg` 系列；
  - 矩阵 / 分段 / 对齐环境：`matrix` `pmatrix` `bmatrix` `Bmatrix` `vmatrix` `Vmatrix` `smallmatrix` `cases` `dcases` `rcases` `aligned` `align(*)` `gathered` `split` `array`（跳过列格式参数）`equation(*)` 等；
  - 重音：`\hat` `\widehat` `\bar` `\overline` `\underline` `\vec` `\tilde` `\widetilde` `\dot` `\ddot` `\check` `\breve` `\acute` `\grave` `\overrightarrow` / `\overleftarrow` / `\underrightarrow` / `\underleftarrow`；
  - 堆叠：`\overset` `\underset` `\stackrel` `\overbrace` `\underbrace`；
  - 字体 / 文本：`\mathrm` `\mathbf` `\mathit` `\mathbb` `\mathcal` `\mathtt` `\mathsf` `\text` `\textbf` `\textit` `\texttt` `\operatorname` `\mbox`；
  - 间距：`\,` `\:` `\;` `\!` `\quad` `\qquad` `\enspace` `\hspace{…}` `\kern` 等；杂项：`\pmod`、`\boxed`、`\not`、`\verb`、`\color` / `\textcolor`（忽略颜色保留内容）。
- 行内间距按 TeX 量级：二元运算符两侧 0.22em、关系符 0.28em、标点右侧 0.17em、函数名与参数之间 0.17em（紧跟 `(` 不留空），行首不补间距；一元正负号自动判定（`-b`、`(-α)`、`=-\tan` 不额外留空）。

### 4. 公式显示（增强）

- **行内公式（线性化）**：`MathLinearizer` 把 AST 转成带风格的 Unicode 文本——变量 Serif 斜体、数字 / 运算符 / 函数名正体、`\text{}` 沿用正文字体（中文用内置 Noto Sans SC）、`\mathbb` / `\mathcal` 双线体 / 花体；
  - 上下标优先 Unicode（`x²`、`x₁`、`aₙ₊₁`、`e⁻ˣ`、`∑ᵢ₌₁ⁿ`），映射不全时退回 `_(…)` / `^(…)`；
  - 分式 `a/b`（复合加括号）、根式 `√x` / `√(x+1)` / `³√x`、二项式 `C(n,k)`、矩阵 `(a, b; c, d)`、分段 `{x, x ≥ 0; -x, x < 0}`；
  - 不再像旧版那样把整段公式硬套一个斜体 Serif 样式（中文 `\text{}` 也因此不再被拉成斜体）。
- **独立公式（结构化排版）**：`MathLayout` 是纯 Kotlin 的 TeX 盒模型引擎，`MathFormula` 用 Compose `TextMeasurer` 测量字形、`Canvas` + `drawText` 绘制：
  - 分式：分子 / 分母缩为当前字号的 0.84 倍、围绕数学轴（0.26em）上下堆叠，画分数线；
  - 根式：根号字形按正文高度自动放大，叠加上划线，可带左上角根指数；
  - 上下标：0.7 倍（嵌套 0.58 倍）字号、按 TeX 的抬高 / 下沉量（0.42em / 0.16em）错位；
  - 大型运算符上下限：`\sum` / `\lim` 等基准居中于数学轴，上限在正上、下限在正下；`\int` 上下标在右侧；
  - 定界符 / 矩阵 / 分段函数：定界符按内容高度自动缩放并以数学轴居中；矩阵列宽取每列最大、列间距 0.7em、行间距 0.32em，整块以数学轴居中；`cases` 只有左花括号、`aligned` 左对齐；
  - 重音：`\hat` / `\tilde` / `\dot` 等用间距修饰符字形居中压在正上方；`\overline` / `\underline` 为自适应宽度的横线；`\vec` / 箭头类用箭头字形；
  - 超宽公式：宽度不超过可用宽度时水平居中，超过时改为横向滚动（不裁切、不缩小字号）；排版失败时回退等宽源码，绝不影响整篇预览。
  - 颜色跟随主题（`onSurface`），字号基准 19sp；`\text{}` 中文使用正文字体族；每次排版按（源码、字号、颜色、字族、密度）记忆化，滚动与重组不重复测量。
- **列表预览 / 自动识别 / 搜索**：见第 2 节；`MarkdownBlock` 新增 `Math` 块，`containsSourceOffset`、`blockSearchSegments`、`MarkdownBlockRenderer` 全部补齐分支。

### 5. 代码与契约

- 新增 7 个主源码文件（`ui/math/`）：`MathModel.kt`（AST 与间距规则）、`MathSymbols.kt`（符号表与字体映射）、`MathLatexParser.kt`、`MathLinearizer.kt`、`MathNotation.kt`（定界符识别与预览线性化）、`MathLayout.kt`（纯 Kotlin 排版引擎，泛型于字形类型 `G`，可脱离 Compose 单测）、`MathFormula.kt`（Compose 测量适配 + 绘制 + `MathBlockView`）。
- `Markdown.kt`：`parseMarkdownInline` 重写公式分支（先于反斜杠转义判断 `\(` / `\[`，美元符号走收紧边界）；块解析新增 `readDisplayMathBlock` 与数学围栏；删除旧的 `latexToDisplayText` / `findClosingMathDelimiter` / `toSuperscript` / `toSubscript`（约 100 行字符串替换式实现）；`markdownToPlainText` / `markdownToListPreview` 先做独立公式线性化预处理。
- `ImportSupport.kt`：`mayContainMarkdownSyntax` 快速排除补充 `\` 触发字符。
- 文档：README 功能表新增「数学公式」、源码结构新增 `ui/math/`、测试计数更新。

### 6. 测试与验证

- 新增 3 个测试类共 18 项：`MathLatexParserTest`（7 项：分式 / 根式、上下标与上下限、运算符间距、矩阵 / 分段 / 定界符、重音与字体、AST 结构、残缺输入不抛异常）、`MathNotationTest`（5 项：五类分隔符识别、价格写法不误判、单个 `$` 边界、预览线性化、围栏语言）、`MathLayoutEngineTest`（6 项：分式高度与分数线、根号与上划线、上下标 / 上下限、矩阵字形数与尺寸、分段函数、残缺输入布局有限）。`MarkdownTest` 新增 7 项（多行 / 单行 / `\[…\]` 独立公式块、数学围栏、未闭合 `$$` 回退段落、`\(…\)` 与 `$` 边界、列表摘要线性化、公式块不计入正文搜索）。合计 23 个测试类 / 158 项。
- **实际执行**：用 Kotlin 2.0.21 编译器（JDK 17）单独编译 6 个纯 Kotlin 公式源文件与 3 个公式测试类，并以 JUnit 4.13.2 运行：18 项全部通过；另以 3000 条随机 token 组合 + 60 条残缺输入对解析 / 线性化、4000 条随机组合对排版引擎做 fuzz，0 崩溃、0 NaN / 负尺寸。
- **未执行**：Android / Compose 相关的完整编译与 `./gradlew test` 未运行（按约定不构建、不依赖 Android SDK），`Markdown.kt`、`MathFormula.kt` 与 `MarkdownTest` 的改动仅做词法 / 括号配平 / 单位纪律扫描与逐行 diff 审阅。
- 兼容性：数据库版本（8）、备份 JSON / TXT / Markdown ZIP 格式、WebDAV 清单（2）、SharedPreferences 文件名与既有返回层级均未改动；公式只影响 Markdown 预览与列表摘要的显示。行内公式的间距与样式比旧版更接近排版惯例（例如 `$a+b$` 现在显示为 `a + b`，`$k\in\mathbb{Z}$` 显示为 `k ∈ ℤ`），`MarkdownTest` 中 3 处旧断言已同步更新。

## v2.23.0 — 2027-01-01

一次覆盖「修复错误 / 优化代码 / 优化性能 / 优化逻辑 / 优化操作逻辑 / 美化界面 / 优化动画 / 优化动画速度 / 省电」九项的修订版本。基线为 v2.22.1（versionCode 143），版本号升至 v2.23.0（versionCode 144），按 SemVer 记为 Minor：含可感知的交互与视觉改进（专注阅读出口、标题占位、选中态过渡、动效提速），并修复搜索、删除、恢复、外部文件导入、备份编解码等处的缺陷。**按约定未构建 APK/AAB、未运行 Gradle 与单元测试**，以下内容均为静态核对结果。

### 1. 修复的错误（逐条可复现）

| 现象 | 原因 | 修复 |
|---|---|---|
| 搜索框输入 `%` 会列出全部笔记，输入 `_` 时任意单字都被当作命中 | 关键词原样拼进 SQL `LIKE '%' || :query || '%'`，`%` / `_` 仍是通配符 | 新增 `escapeLikePattern()` 转义 `%`、`_` 与 `\`，DAO 查询加 `ESCAPE '\'`，单个关键词也按字面匹配 |
| 删除笔记后，新建的同 id 笔记继承了旧笔记的阅读位置、光标与「纯文本 / Markdown」手动覆盖 | Room 的 `INTEGER PRIMARY KEY` 在删除最大行后会把同一 id 重新分配给新笔记，而 `NotePositionStore` / `NoteFormatOverrideStore` 从未在删除路径清理 | 删除单条、批量删除、删除收藏夹（`deleteFolder` 现返回被删笔记 id）后由 `NotesViewModel.forgetNotePreferences()` 清除这些偏好；恢复备份时整表清空（`NotePositionStore.clear()` 为新增） |
| 恢复备份后「看起来恢复成功」，但重启应用后列表为空、收藏夹还停在旧位置 | `restoreSnapshot` 只改了内存里的 `selectedFolderId`，没有写回 `FolderSelectionPreferences`，重启后读回的收藏夹 id 可能已不存在 | 新增 `resetLocalStateAfterRestore()`：统一清空格式覆盖 / 阅读位置、清空搜索词，并用 `selectFolder(DEFAULT_FOLDER_ID)` 持久化 |
| 双栏模式下恢复备份，右侧详情仍展示被替换掉的旧笔记 | 恢复成功回调只清了墓碑与格式覆盖，没有清 `selectedDetail` | 四处恢复回调（ZIP / JSON / TXT / WebDAV）成功后改为调用 `clearDetailPaneSelection()` |
| 从其他应用打开文本文件时，若 Activity 因语言切换、字体缩放或进程重建再次创建，会重复导入、多出一篇相同笔记 | `LaunchedEffect(externalFileUri)` 只在 URI 变化时触发，重建后 Intent 仍是同一个 URI | 用 `rememberSaveable` 记住已处理的 URI（`handledExternalUri`），重建后直接跳过 |
| 双栏（平板）下从其他应用打开文件，按返回后页面停在详情页出不来 | 导入流程直接 `page = AppPage.Detail(...)` 绕过了双栏的保存交接；`handleDetailBack` 空意图分支又只在 `!twoPane` 时回列表 | 导入改为走 `openDetailTarget()`；`handleDetailBack` 空意图分支在「双栏且 page 仍为 Detail」时同样回列表 |
| 专注阅读隐藏顶栏后没有任何可见出口，只认系统返回 | 专注模式只留正文；`onClick` / 返回键是唯一退出路径，且没有提示 | 进入后底部浮出约 2.6 秒的「轻点正文退出专注阅读」提示胶囊；Markdown 与纯文本预览点击空白处即可退出（点到链接仍打开链接），双击编辑、系统返回行为不变 |
| 编辑新笔记时标题区一片空白，看不到该在哪里写标题 | 原生标题 `EditText` 没有 hint | 标题输入框加占位「标题」（正文色 36% 透明度，随主题变化）；同时标题字号 22sp → 26sp，贴近预览的 28sp |
| 编辑中从菜单「切换为纯文本 / Markdown」，可能把最后一两个字写丢 | 切换调用的 `markEdited()` 读的是 Compose 状态里的 `contentValue`，可能落后于原生输入框 | 编辑态改为直接取 `nativeContentEditor.text` 作为本次草稿内容 |
| 收藏夹「移到最前」在多个收藏夹 `sortOrder` 相同（同毫秒创建 / 历史数据）时点了没反应 | 旧实现写回「最小值 − 1」，目标已在最小值时直接 `return` | 新增纯函数 `movedFolderToFront()`，与上移 / 下移一样整体重排为 `0..n-1` 后在同一事务写回；仓库层抽出 `writeFolderOrder()` |
| Markdown ZIP 备份里标题含字面量「反斜杠 + n」（如路径 `C:\new`）时，恢复后变成换行 | `yamlUnquote` 按固定顺序做三次 `replace`，`\\n` 先被当成转义换行 | 改为逐字符单遍反转义，只处理 `\n`、`\"`、`\\`，其它组合原样保留 |
| TXT 明文备份恢复后正文末尾的换行丢失（`"第一行\n"` 往返成 `"第一行"`） | 旧格式「末尾无换行就补一个」，解码时无条件去掉一个，无法区分原本是否有结尾换行 | 笔记区块新增 `trailingNewline=true/false` 字段；旧解码器会忽略这个未知键，旧备份缺该键时仍走旧规则，向后兼容 |
| WebDAV 列目录时，名字里带 `notes` 字样的条目被当成目录自身过滤掉 | `listFiles` 用 `!it.contains("notes")` 一刀切 | 改为只排除与请求目录同名的自身条目（`it != selfName`） |
| 新建 / 重命名收藏夹时名称为空，确认按钮仍可点且没有任何反应 | 回调里 `if (name.isNotBlank())` 静默返回，按钮没有禁用 | 按钮 `enabled` 跟随输入；输入框支持键盘「完成」直接提交 |

### 2. 代码优化

- 详情页在「双栏 pane」与「整页导航」两处逐字重复的 `NoteDetailPage(...)` 调用收口为一个 Composable lambda `detailPage`，参数与回调只维护一份（此前 `onBack` 的 `wasNewNote` 判定、`folders`、导出 / 复制回调各写了两遍）。
- 新增 `FolderOrder.movedFolderToFront()` / `writeFolderOrder()`：置顶与上移、下移共用同一写回逻辑，不再各自拼 sortOrder。
- 新增 `escapeLikePattern()`（SQL 通配符转义）、`NoteFormatOverrideStore.remove()`、`NotePositionStore.clear()`，并把恢复收尾收口到 `resetLocalStateAfterRestore()`，删除清理收口到 `forgetNotePreferences()`。
- `NotesViewModel` / `NotesViewModelFactory` 显式接收 `NotePositionStore` 与 `NoteFormatOverrideStore`，偏好清理不再散落在界面层。
- `NoteDraftSnapshot` 由「已判定好的 `isMarkdown`」改为「格式模式 `formatMode`」，判定时机后移到保存前。
- 清理细节：`NativeNoteTitleEditor` 的焦点请求改用自己的 `lastFocusRequest` 字段（不再借用 `View.tag`）；`NativeNoteEditor.update` 的错位缩进；`Theme.kt` 对两处既有废弃 API 增加 `@Suppress("DEPRECATION")` 说明；`AnJianApplication` 去掉重复的 WebDAV 配置预热。

### 3. 性能

- **输入路径最大的开销已移除**：旧实现 `markEdited()` 在每个按键都对整篇正文（最多 2.4 万字符）重跑 `looksLikeMarkdown` 来填 `isMarkdown`。现在快照只记格式模式（O(1)），Markdown 特征识别只在真正保存前做一次。
- 编辑态「语法提示」的自动识别改为 220ms 防抖：输入停顿后才扫描一次，连续打字期间零全文正则；进入预览时仍按当前正文即时判定，渲染结果不变。
- 原生编辑器的滚动条手势 `pointerInput` 不再以 `scrollRange` 为 key：正文变长不会重启手势识别；可滚动范围与滚动位置改在绘制 / 拖动时现读，既少一次组合期依赖，也修复了长文变长后滑块按旧范围定位的问题。
- 列表卡片与设置项的选中态改为 `animateColorAsState`：只在颜色变化时动画，不触发重新测量。

### 4. 逻辑

- 删除笔记（单条 / 批量 / 随收藏夹级联）与恢复备份两条会重建 id 空间或删行的路径，统一维护本地偏好，避免「同 id 继承旧状态」。
- 恢复备份后的收藏夹回退改为持久化，并清空搜索词。
- 外部文件导入只处理一次，且双栏下走既有保存交接流程。
- 编辑态显示格式切换读取原生最新文本，避免切换瞬间的丢字。

### 5. 操作逻辑

- 专注阅读：轻点正文退出 + 2.6 秒提示；普通预览单击正文仍不做事，双击进编辑、单击链接仍照旧。
- 新建 / 重命名收藏夹：空名称按钮置灰、键盘「完成」提交。
- 双栏下打开外部文件不再绕路导致返回死循环。
- 搜索无结果空态新增「清除搜索」按钮，一键清空关键词（此前只能点开搜索栏手动删字）。

### 6. 界面

- 列表卡片：选中 / 批量选择态的底色与描边由瞬切改为短过渡；卡片形状 `remember` 复用。
- 设置项（主题 / 字体 / 动效档位）：卡片底色、描边、左侧圆形徽标底色平滑过渡。
- 双栏右侧空态补上与列表空态同款的「笺」圆形印记，两处空状态视觉一致。
- 编辑态标题：26sp（原 22sp）与预览 28sp 同一量级，并带「标题」占位。
- 专注阅读底部提示胶囊（反色表面，圆角 50%）。

### 7. 动画

- 列表卡片、设置选项新增颜色过渡动画（`tween(motion.fast)`，来自当前动效档位）。
- 专注阅读提示：淡入 + 0.92 缩放进入，微反馈时长淡出。
- 其余动画保持原设计：只用 alpha / scale / 高度展开等绘制层或既有结构，不新增会触发重排的布局动画。

### 8. 动画速度

- 四档整体再提速：极速 50 / 70 / 100ms（原 60 / 80 / 110），标准 75 / 100 / 140，舒展 105 / 140 / 185，沉浸 135 / 175 / 240；档位仍严格递增，极速档仍满足既有「快速轻量」上限（`MotionLevelTest` / `MotionTokensTest` 契约不变）。
- 进入详情页的整页淡入由 `medium` 改为 `fast`：内容更早达到完全不透明，减少「等页面出现」的感觉。

### 9. 省电

- 每按键一次的全文本 Markdown 识别 → 每次保存一次；编辑提示识别 220ms 防抖（连续输入期间不扫描）。
- 去掉冷启动时对 WebDAV 配置的重复 AndroidKeyStore 解密（`AnJianApplication` 预热不再 `webDavConfigStore.load()`，只保留 ViewModel 的一次异步读取）。
- 原生滚动条不再因正文长度变化重启手势识别；滚动仍只触发 Canvas 重绘，不触发组合。
- 新增的颜色过渡只在选中态变化时运行，静止状态零额外帧。

### 10. 验证与兼容性

- 按约定只做静态验证：全部 52 个 Kotlin 文件（32 主源码 + 20 测试）括号配平、未使用 import、单位纪律（无 px 字面量、无 sp 进尺寸、无 dp 进文字、无全局缩放）检查通过；改动文件逐行 diff 审阅。
- 单元测试新增 4 项：`SearchSupportTest`（LIKE 通配符转义）、`FolderOrderTest`（重复 sortOrder 下置顶）、`MarkdownZipBackupCodecTest`（含反斜杠标题往返）、`PlainTextBackupCodecTest`（结尾换行往返），合计 20 个测试类 / 133 项。**未在本地运行 Gradle 测试**。
- 数据库版本（8）、JSON 备份格式（schemaVersion 1）、Markdown ZIP 格式（schemaVersion 1）、WebDAV 清单（schemaVersion 2）与 SharedPreferences 文件名均未改动；TXT 备份只新增一个可忽略字段，旧文件仍可导入，新文件也可被旧版忽略该字段后按旧规则读取。可从 v2.22.1 直接覆盖安装。

## v2.22.1 — 2027-01-01

操作逻辑一致性修订：修复 v2.22.0 引入「显示格式手动覆盖」后列表与详情判定不同源，以及批量选择、复制副本、导入后定位、双栏切换笔记时残留旧状态等交互问题。基线为 v2.22.0（versionCode 142），版本号升至 v2.22.1（versionCode 143）。本版只做缺陷修复与状态一致性收口，无新功能、无数据库 / 备份 / WebDAV 协议变更，按 SemVer 记为 Patch。

### 1. 操作逻辑修复

| 现象 | 原因 | 修复 |
|---|---|---|
| 详情页切换为「纯文本」后返回列表，卡片仍显示 `MD` 角标，摘要仍按 Markdown 清洗（去掉 `**`、表格管道等） | v2.22.0 让详情页按「手动覆盖 > 存储标记 > 内容特征」判定，但列表摘要 / 角标仍沿用旧规则 `isMarkdown \|\| looksLikeMarkdown(content)`，两处对同一篇笔记得出不同结论 | 抽出与详情页同源的 `noteUsesMarkdownPreview(note, formatOverride)`：手动 `PLAIN` / `MARKDOWN` 优先；`NoteListPreviewCache` 缓存键加入覆盖值；`NoteFormatOverrideStore` 新增进程内 `revision` 流，切换格式后列表立即刷新，无需等自动保存更新 `updatedAt` |
| 列表处于批量选择态时，从抽屉切换收藏夹（选中态仍可边缘滑出抽屉）后，「已选择 N 条」与批量删除 / 星标 / 置顶仍作用到上一个收藏夹的笔记 | 选择集 `selectedNoteIds` 只在手动「取消 / 删除完成」时清空，列表身份变化与内容变化都不会回收 | 列表身份（收藏夹 / 搜索态）变化时退出选择态并关闭待确认删除；列表内容变化时用 `retainVisibleSelection()` 只保留仍可见的 id |
| 把手动设为「纯文本」的笔记「复制到另一个收藏夹」后，副本重新按内容特征显示成 Markdown | 副本只继承了 `isMarkdown`，没有继承本地格式覆盖；`copyNoteToFolder()` 也不返回新 id | `copyNoteToFolder()` 回调新笔记 id，宿主把源笔记的格式覆盖同步写到副本；无手动覆盖时保持原有自动识别 |
| 在搜索过滤状态下导入文件 / 剪切板，提示「已导入 1 条笔记」但列表里看不到新笔记 | 导入只按当前收藏夹落库，没有清理仍在生效的搜索关键词 | 导入成功后清空当前关键词（与新建笔记返回列表同一原则）；不关闭搜索栏，用户可继续搜索 |
| 双栏模式下，在右侧详情打开正文搜索后点左侧另一篇笔记，上一篇的关键词与「1/3」命中计数被带到下一篇且搜索栏仍展开 | 详情搜索状态使用无键 `remember`，切换笔记时只重置了带 `noteId` 键的状态 | 监听 `noteId` 变化并调用 `closeDetailSearch()`，保证搜索只属于当前笔记 |
| 编辑态通过菜单「复制全文」可能少最后一个字；「复制到另一个收藏夹」可能复制到尚未同步的正文 | 原生输入框最后一次输入可能尚未回到 Compose 状态；复制路径没有像导出那样先同步 | 两条路径都先 `syncNativeContentBeforePreview()`，并直接读取原生输入框当前文本；副本的 `isMarkdown` 也按这份最新文本重新解析 |

### 2. 代码与契约

- 新增纯函数 `noteUsesMarkdownPreview(note, formatOverride)` 与 `retainVisibleSelection(selected, visible)`，把「格式判定优先级」与「选中集可见性收敛」变成可单测契约。
- `NoteFormatOverrideStore.save()` 在值未变化时不再重复写入偏好，也不触发列表刷新；`clear()`（恢复备份）照常递增版本以刷新列表。
- 新增 `NoteFormatResolutionTest`（5 项）与 `NoteListSelectionTest`（3 项），覆盖覆盖优先级、未知值回退、摘要缓存按覆盖隔离、选中集收敛；测试规模为 20 个测试类 / 129 项。

### 3. 验证与兼容性

- 本版仅静态验证：全项目 52 个 Kotlin 文件词法清洗后括号配平异常 0、未使用 import 0；改动文件逐行 diff 审阅；新增逻辑均落到可单测纯函数。**按约定未构建 APK/AAB、未在本地运行 Gradle 测试**，Compose 重组与双栏实际观感需本地构建后确认。
- 未改数据库版本（8）、备份 JSON / TXT / Markdown ZIP 格式、WebDAV 清单（2）、SharedPreferences 文件名与既有返回层级；可从 v2.22.0 直接覆盖安装。
- 仍需手动确认的边界：双栏内列表星标 / 置顶与详情菜单状态在极端并发输入下的同步、长文 `LazyColumn`、其余短对话框在手表上的宽度适配（均与上一版相同，未纳入本版）。

## v2.22.0 — 2027-01-01

一次覆盖「修复错误 / 优化代码 / 优化性能 / 优化逻辑 / 优化操作逻辑 / 美化界面 / 优化动画 / 优化动画速度 / 省电」九项的修订版本。基线为上传的 v2.21.3（versionCode 141），版本号升至 v2.22.0（versionCode 142）。本版按 Minor 处理：含可感知的界面与交互修正（圆角、触控区、专注阅读顶栏动效、格式切换行为），数据格式、备份协议、WebDAV 协议与返回层级均未改动。已用 AGP 8.6.1 / Kotlin 2.0.21 实测编译，并跑通全部 18 个测试类、121 项单元测试。

### 1. 修复的错误（逐条可复现）

| 现象 | 原因 | 修复 |
|---|---|---|
| 重新打开长笔记偶尔回到顶部 | 恢复阅读位置只等了一帧；正文（表格 / 代码块 / 公式）尚未测量完时 `maxValue` 仍是 0，`scrollTo` 被钳成 0 且不再重试 | `RememberNoteReadingPosition` 等 `maxValue > 0` 再定位（上限 480ms）；等待期间用户已自己滑动则以用户位置为准 |
| 搜索时列表被莫名拽回原处 | 列表位置恢复的 `LaunchedEffect` 把 `notes.size` 也当作 key：搜索每敲一个字结果数变化就重新 `scrollToItem` | key 只保留「列表身份」（收藏夹 / 搜索态）；结果数变化、删一条、新建一条都不再触发恢复 |
| 删除笔记后又「复活」 | 删除确认时编辑页仍有一次 700ms 防抖保存（或正在飞行的写入）会在删除之后把同 id upsert 回来 | 删除 / 丢弃空草稿时登记墓碑 id，`detailOnSave` 丢弃墓碑 id 的迟到保存；恢复备份（重建 id 空间）后清空墓碑 |
| 「上移 / 下移收藏夹」偶尔没反应 | 同毫秒创建的两个收藏夹 `sortOrder` 相同，交换相邻 `sortOrder` 是空操作 | 新建时 `sortOrder` 取 `max(now, 已有最大值+1)` 保证唯一；移动改为按展示顺序整体重排为 `0..n-1`（新增纯函数与 6 条单测） |
| 「切换为纯文本 / 切换为 Markdown」点了没变化，重新打开又变回 Markdown | 预览是否按 Markdown 渲染取的是「存储标记 **或** 内容识别」，切换写回的标记立刻被内容识别覆盖；数据库只有 `isMarkdown` 一个布尔，无法区分「没选过」与「手动选了纯文本」；菜单还用 `next()` 轮转（自动→Markdown→纯文本→自动），前两次点击常常看不出变化 | 显示格式改由格式模式单独决定（Markdown → 渲染 / 纯文本 → 不渲染 / 自动 → 按内容识别），并把菜单里的显式选择记进本地偏好 `NoteFormatOverrideStore`（优先于 `isMarkdown`，恢复备份时清空）：切换立即生效、重新打开后保持；菜单文案与编辑态语法提示用同一判定。没手动选过的纯文本笔记仍按「自动」识别内容，不会因此退回显示原始星号 |
| 重新导入自定义字体要重启才生效 | 每次导入都覆盖同一路径 `custom_note_font.ttf`，Compose 的 `remember(font, customPath)` 与系统 Typeface 缓存都按路径命中 | 每次导入写入带时间戳的新文件名，成功后清理旧字体文件 |
| 导入字体失败静默无反应 | 整段复制包在 `runCatching` 里，异常被吞掉 | 在「重新导入字体」下方显示失败原因；额外限制字体 ≤ 24MB 并清理写了一半的文件 |
| 设置里「关于 → 安装」点了没反应 | 这一行挂着空 `onClick`，却带「›」箭头 | 打开关于对话框（版本号 + 离线说明） |
| 专注阅读里第一次返回「没反应」 | 从搜索态直接进入专注阅读时搜索态残留，返回先被用于关搜索 | 进入专注阅读前先收起搜索并清空 |
| 星标 / 置顶可能覆盖正在编辑的正文 | 列表卡片的星标 / 置顶是整行 upsert | 改成只 UPDATE 对应一列（`setPinnedById` / `setTopPinnedForNote`），不碰正文与 `updatedAt` |
| 进入 / 退出专注阅读正文会瞬移一条顶栏高度 | 顶栏只有淡入淡出，没有高度变化 | 顶栏改为淡入淡出 + 垂直展开 / 收起 |
| 光标每移动一次就写一次偏好 | `onSelectionChanged` 每键必回调，每个字符一次 SharedPreferences | 改为 400ms 防抖，停止输入后合并写一次 |
| 编辑后回到预览又被拽回搜索命中处 | 「打开即定位到命中」的 `LaunchedEffect` 会随文档变化重跑 | 加一次性闸门（Markdown 与纯文本两路各一处） |
| 搜索栏关闭再打开闪一下上次的「1/3」 | `closeDetailSearch` 没有清 `searchTotal` | 一并归零 |
| 冷启动列表要等 180ms 才出现 | 空关键词也被 180ms 防抖 | 防抖按关键词是否为空分档（空 → 0ms，非空 → 180ms） |
| 主线程做 AndroidKeyStore 解密 | WebDAV 配置在 ViewModel 构造时同步 `load()` | 改为 IO 线程异步加载；用 `compareAndSet` 回填，慢一步的读取不会冲掉刚保存的新配置 |
| 协程取消被当成业务失败 | `runCatching` 吞掉 `CancellationException` | 新增 `runSafely`：取消照常传播；批量操作失败也不再向 `viewModelScope` 抛异常 |
| 小屏 / 大字号的星标、置顶难点中 | 点击区只有字形大小（约 30dp 高、20dp 宽） | 两个按钮都撑到 40dp 触控区，字形与底色保持不变 |
| 应用内搜索图标不一致 | 列表用单色 `⌕`，详情页与搜索栏用彩色 `🔍` | 统一为单色 `⌕` |

### 2. 代码与逻辑收口

- 详情页回调收口：整页导航与双栏 pane 两处逐字重复的 `onSave` / `onDiscardEmptyDraft` / `onCopyToFolder` 只保留一份实现（`detailOnSave` 等本地函数）。
- `readTextFromUri` 收口两处备份读取；`detailFolders` 记忆化，两处详情调用不再每次重组各 `filter` 一遍。
- 删除已被直接切换取代的 `NoteFormatMode.next()`、未使用的 `folderName`、死代码 `pendingScrollRestore`（编辑态没有 `verticalScroll`，那段恢复从未生效）与未使用的 import。
- 新增可单测的纯函数：`FolderDisplayOrder`、`nextFolderSortOrder()`、`reorderedFolders()`；新增 `data/NoteFormatOverrideStore.kt`（单篇笔记的显示格式手动覆盖，本地偏好，不入库不入备份）。
- `WebDAV` 错误响应体读掉并关闭，避免 401/403 时连接不能及时释放。
- 返回层级、搜索 / 专注优先级、空草稿策略等既有契约保持不变（`BackNavigationTest`、`NoteDetailExitPolicyTest` 全绿）。

### 3. 性能

- `looksLikeMarkdown()` 增加「语法触发字符」快速排除：普通叙述不再逐行跑 6 条正则 —— 这是长笔记每次敲键的最大开销。判定结果与旧实现完全等价（全部触发字符逐一对照）。
- 自动模式下 `previewUsesMarkdown` 不再对同一份正文重复扫描第二遍。
- 列表卡片不再每次重组都调用 `looksLikeMarkdown(note.content)`；摘要缓存把「正文摘要 + 是否 Markdown」合并为一条缓存项，格式识别只做一次（旧实现取一次摘要要判定两遍）。
- 原生编辑器滚动条改为在绘制阶段读取版本号：滚动回调只触发 Canvas 重绘，不再带动整页重组。
- 点击卡片直接复用卡片已算好的命中偏移，不再重跑 `findSearchMatch`。
- 表格单元格 / 表头 `TextStyle` 真正用 `remember` 缓存（旧注释写着「只构造一次」，实际每次重组都在 `copy`）。

### 4. 动画与动画速度

- 四档动效整体提速：极速 60 / 80 / 110ms（原 80 / 100 / 140），标准 85 / 115 / 155，舒展 110 / 150 / 200，沉浸 140 / 190 / 260；档位仍严格递增，极速档仍满足既有「快速轻量」契约（`MotionLevelTest` / `MotionTokensTest` 全绿）。
- 专注阅读顶栏进出改为高度 + 透明度联动，正文不再瞬移。

### 5. 界面

- 列表卡片圆角 6dp → 12dp；星标 / 置顶行的触控区统一到 40dp。
- 列表空态增加与抽屉头像同款的「笺」圆形印记（无匹配时显示 `⌕`）。
- 搜索入口统一为单色 `⌕`（列表顶栏、详情顶栏、详情搜索栏三处一致）。

### 6. 省电

- 去掉两个高频唤醒源：「每次光标移动一次偏好落盘」与「滚动时每帧一次整页重组」。
- 长文本输入路径的正则扫描改为线性字符预检，输入与快速滚动阶段更少 CPU 占用。
- WebDAV 配置解密不再占用启动主线程；保留既有的 `WhileSubscribed(5s)` 订阅策略与「仅预览态保持屏幕常亮」。

### 7. 验证与兼容性

- `./gradlew :app:testDebugUnitTest`：18 个测试类、121 项全部通过（新增 `FolderOrderTest` 6 项，`ImportSupportTest` 增 1 项快速排除回归）。
- `./gradlew :app:compileDebugKotlin`：无错误；仅余 2 条既有 API 废弃告警（`statusBarColor` / `navigationBarColor`），无新增告警。
- 数据库版本（8）、备份 JSON / TXT / Markdown ZIP 格式、WebDAV 清单版本（2）与偏好文件名均未改动，可直接覆盖安装。

## v2.18.2 — 2026-11-15

代码结构优化：把四类「同一套逻辑散落在多处各自维护」的重复实现收口为单一实现，并把滚动条几何规则固化为可单元测试的纯函数契约。**行为零变化**——不改任何界面文案、颜色、尺寸、间距、动画、数据格式、备份／WebDAV 协议、返回层级与键盘避让规则。属于 SemVer Patch 修订：纯内部重构 + 契约测试，无新功能、无可感知行为变化（沿用 v2.16.5 优化代码／v2.16.6 优化性能／v2.16.7 优化动画／v2.18.1 操作逻辑一致性优化均记 Patch 的项目惯例）。

### 1. 需求解析与审查边界

| 项 | 结论 |
|---|---|
| 基线 | v2.18.1（versionCode 134），基于上传的 v2.18.0 优化链 |
| 目标 | 优化代码：消除重复实现、统一命名约定、固化可回归契约 |
| 边界 | 只做可静态判定为等价的收口；不触碰任何可感知行为 |
| 版本 | v2.18.2（versionCode 135），Patch |
| 交付 | 仅完整干净源码压缩包，不构建 APK/AAB |

上一版刚把返回状态机逐层适配完成，且沙箱无法运行 Kotlin 编译与真机验证，因此本版不引入任何新的运行时机制、不改签名语义、不改调度时序，只做「同一份代码只写一遍」的结构整理。

### 2. 优化内容（单一实现清单）

| 用户不可见的重复逻辑 | 收口前 | 收口后 |
|---|---|---|
| WebDAV 任务启动守卫（`compareAndSet` + 忙碌提示 + `launch`） | 3 处复制 | `launchWebDavTask()` |
| 滚动条滑块几何与绘制 | 3 处 Canvas 各写一遍 | `scrollbarThumbGeometry()` + `drawScrollbarThumb()` |
| 设置页 `Scaffold`／`TopAppBar` 骨架 | 3 页逐页复制 | `SettingsPageScaffold()` |
| 设置分组卡片外壳与行间分隔线判定 | 2 个 Group 各写一遍 | `SettingsCardFrame()` |
| 主题偏好的 SharedPreferences 文件名 | 3 处裸字面量 | 各自 `PREFERENCES_NAME` 常量 |

- **WebDAV 任务守卫**（`NotesViewModel.kt`）：新增 `private fun launchWebDavTask(task, onFailure, block)`。`testWebDav`／`syncWebDav` 以 `BACKUP`、`previewWebDavRestore` 以 `RESTORE` 进入同一入口；`compareAndSet` 仍在调用线程同步抢占，抢占失败仍同步回报「已有 WebDAV 任务正在执行」，成功后仍在同一 `viewModelScope.launch` 内执行 `block`。三个任务各自的 `try/catch/finally` 与状态复位时机逐字保留（预览态成功时保持 `RESTORE` 直到确认／取消，备份态在 `finally` 复位），状态机语义不变。
- **滚动条几何与绘制**（新增 `ui/ScrollbarSupport.kt`）：把「高度受视口封顶 → 比例钳制 → 线性定位」抽为纯函数 `scrollbarThumbGeometry()`，把三处逐字相同的 `drawRoundRect` 抽为 `DrawScope.drawScrollbarThumb()`。显式规则：① 高度 = `min(thumbHeight, viewportHeight)`；② 比例钳制在 `[0,1]`；③ `top = (viewportHeight - 高度) × 比例`。三处调用方仍各自决定颜色（拖动态 0.72／常态 0.52／列表实色由外层 `graphicsLayer` 淡出）与滚动比例来源，`size.height` 与 `viewportHeight` 的传值逐点对齐。
- **设置页骨架**（`SettingsPages.kt`）：`SettingsPageScaffold(title, onBack, content)` 统一 `containerColor`、`TopAppBar` 的标题字重、返回按钮与背景色；三页只传标题与内容 lambda，原 `{ padding -> ... }` 内容体逐字保留。
- **设置分组卡片**（`SettingsPages.kt`）：`SettingsCardFrame(title, itemCount, row)` 统一分组标题、圆角描边 `Surface`、行容器与分隔线。`SettingsGroup`／`SettingsToggleGroup` 仅保留各自的「行尾控件 + 点击行为」。等价性：原 `items.forEachIndexed` + `index != items.lastIndex` 改为 `repeat(itemCount)` + `index != itemCount - 1`，因 `items.lastIndex == items.size - 1`，且空列表时两者都不产生行；`compact` 由外壳计算后传入各行，取值仍来自 `rememberIsWatchWindow()`。
- **偏好命名统一**：`AppearancePreferences`／`FontPreferences`／`MotionPreferences` 增加 `PREFERENCES_NAME` 常量，与 `data` 层三个偏好文件写法一致；常量值与原字面量完全相同，SharedPreferences 文件名不变，已有用户数据不受影响。

### 3. 新增文件

| 文件 | 作用 |
|---|---|
| `app/src/main/java/com/example/anjiannotes/ui/ScrollbarSupport.kt` | `ScrollbarThumbGeometry` 数据类 + 几何纯函数 + `DrawScope` 绘制扩展 |
| `app/src/test/java/com/example/anjiannotes/ui/ScrollbarGeometryTest.kt` | 6 个用例固化几何契约 |

### 4. 测试

新增 `ScrollbarGeometryTest`：覆盖高度封顶、比例钳制（越界输入）、起点／中点／终点位置、零高度视口。既有 16 个测试文件不受影响；WebDAV 守卫与设置骨架因涉及 `MutableStateFlow`／Compose 组合树，采用逐点 diff 静态核对而非单测。

### 5. 评估后有意保留原状的方向（透明边界）

| 候选 | 保留原因 |
|---|---|
| `Markdown.kt` 14 处回调透传打包为 context 对象 | 会把 8 个独立 lambda 参数变为一个数据类，改变 Compose 稳定性判定与 skip／重组范围；在无法编译验证的前提下可能回退 v2.16.6 的性能优化，风险高于收益 |
| 备份 JSON 键全量常量化 | JSON／TXT `key=value`／YAML Front Matter 三套格式键名并不一致（`isPinned` 对 `pinned` 等），替换面约 60 处且需跨格式分组，本版按零风险边界不做 |
| 长文 `MarkdownPreview` 改 `LazyColumn` | 属结构性重写，会改变阅读位置恢复与搜索命中滚动行为，留待独立版本 |
| 其余短对话框在手表上的 280dp 窄卡片 | 属可感知布局变化，需真机逐设备确认 |

### 6. 验证与兼容性

- **静态验证**：全项目改动文件括号／花括号词法清洗后配平 0 问题；未使用 import 0；基线 vs 新版的字符串字面量集合 **812 个、零增零减**（文案、键名、偏好文件名全部未变）；卡片骨架在 0／1／2／3／5 项下的行数与分隔线数逐项一致；滑块几何公式 8 组采样（含边界）与收口前逐值相等；7 个既有源码文件 + 2 个新增文件 + 版本号／日志逐个 diff 审阅，无计划外改动。
- **行为等价**：三处守卫的目标态、抢占失败路径、异常捕获与复位时机；三处滑块的颜色／宽度／视口高度传值；三个设置页的标题与内容体；两个分组的行内容与点击行为，均逐点核对一致。
- **兼容性**：`versionCode 135 / versionName 2.18.2`；备份格式、WebDAV 清单、SharedPreferences 文件名、动画档位持久化键均未变化，可从 v2.18.1 直接覆盖安装。
- **局限（如实告知）**：沙箱仍无法运行 Kotlin 编译／KSP 与真机测试（历轮同此局限），本版结论基于静态等价验证；Compose 重组范围、真机滚动条观感与 WebDAV 任务的协程时序仍需本地构建后确认。不构建安装包，仅交付完整干净源码压缩包。

## v2.18.1 — 2026-11-14

操作逻辑一致性优化：把「同一个用户动作散落在多条触发路径上各自维护」的状态转移收口到单一决策点，并把系统返回的层级优先级固化为可单元测试的显式契约。**行为零变化**——不改 v2.18.0 刚适配的返回层级顺序、编辑/预览两段式返回、详情页「←」箭头与系统返回的有意差异，也不触碰任何动画、数据、备份与 WebDAV 格式。属于 SemVer Patch 修订：纯内部优化 + 契约测试，无新功能、无可感知行为变化（沿用 v2.16.5 优化代码 / v2.16.6 优化性能 / v2.16.7 优化动画均记 Patch 的项目惯例）。

### 动机与审查边界

v2.18.0 新增的系统返回逐级回退是一套刚逐层声明、经多形态适配的操作状态机（5 处 `BackHandler` + 详情离开令牌 + 预测性返回）。在缺少具体现象、且沙箱无法真机运行验证的前提下，擅自改动任何可感知行为都可能推翻刚适配好的交互习惯。因此本版只做一类客观、等价、可静态判定的优化：**消除同一动作的多入口重复实现**，让「系统返回 / 界面按钮 / 关闭图标」三条入口共用同一状态转移，杜绝将来新增入口时的行为漂移。

### 优化内容

- **正文搜索「关闭」收口**：`NoteDetailPage` 新增 `closeDetailSearch()`（收起 + 清空查询 + 命中序号归零），系统返回、右上角 🔍、搜索栏 × 三处由原先各自手写三行赋值改为共用。🔍 由 toggle 明确拆为「展开仅置位 / 关闭走决策点」。
- **列表搜索「关闭」收口**：`NotesApp` 新增 `closeListSearch()`（收起 + 清空关键词 + 退出全局搜索），系统返回与右上角 × 共用；「×」按钮由 toggle 拆为「展开进全局搜索 / 关闭走决策点」。
- **双栏 pane 清理收口**：新增 `clearDetailPaneSelection()`（选中态 + 离开意图 + 令牌一并归零），批量删除与单条删除确认两处字面重复的三连复位共用。
- **返回优先级显式化（单一事实来源）**：新增顶层纯函数文件 `BackNavigation.kt`——
  - `resolveDetailBackAction(searchVisible, focusMode)` 返回 `DetailBackAction`（`CLOSE_SEARCH / EXIT_FOCUS / LEAVE`），把「搜索 > 专注 > 离开」从内联 `when` 抽成可验证契约，详情页 `BackHandler` 改用它分派；
  - `settingsBackTarget(page)` 统一「外观/动画 → 设置 → 列表」，系统返回 `BackHandler` 与三个设置页自带的返回箭头共用同一决策点，层级定义不再分散在四处。
  这两者与项目既有的 `isNewDraftEmpty` / `shouldForceFinalDraftSave` 退出策略同源。

### 单一决策点清单

| 用户动作 | 收口前入口数 | 收口后 |
|---|---|---|
| 关闭正文搜索栏 | 3（系统返回 / 🔍 / ×） | `closeDetailSearch()` |
| 关闭列表搜索栏 | 2（系统返回 / ×） | `closeListSearch()` |
| 清空双栏选中详情 | 2（批量删除 / 删除确认） | `clearDetailPaneSelection()` |
| 详情页返回层级判定 | 内联 `when`、不可测 | `resolveDetailBackAction()` 纯函数 |
| 设置层级回退目标 | 4（系统返回 + 3 个箭头） | `settingsBackTarget()` 纯函数 |

### 测试

新增 `BackNavigationTest`：覆盖返回优先级全组合（含「搜索态残留 + 专注」时搜索优先）、设置层级逐级回退、非设置页回落到列表——把返回操作逻辑固化为可回归契约。既有 15 个测试文件不受影响。

### 验证与兼容性

- 静态验证：全项目括号/花括号配平 0 问题、未使用 import 0；逐点核对每个决策点与原内联逻辑行为等价（含 🔍/× 的 toggle 语义、设置三页回退目标、纯函数分支穷尽）。
- 沙箱无法运行 Kotlin 编译与真机测试（历轮同此局限）；本版改动为局部函数收口 + 等价纯函数 + 新增测试，不涉及签名、数据结构或导航时序变更。
- 升级直接覆盖安装即可，无数据迁移。

## v2.18.0 — 2026-11-03

系统返回手势全面适配：手机、手表、平板与折叠屏上，任何页面、任何二级状态按系统返回（边缘侧滑或三键返回；手表为侧键）都是**逐级回退**——先关搜索栏、抽屉、多选、菜单、对话框，再退设置层级，最后才回到列表；只有停在根页面（列表、无任何浮层）时按返回才会退出应用。此前有 4 处二级状态没有接管返回事件，按返回会**直接退出应用**：动画设置页、列表顶部搜索栏、平板双栏右栏的选中详情、笔记预览的正文搜索栏。本版全部补齐，并核对每一层的接管顺序，属于 SemVer Minor 修订：新增系统返回手势适配这一行为能力，不触碰笔记数据库、备份与 WebDAV 格式；手机 / 手表 / 平板全形态一致生效。

### 新增

- **系统返回逐级回退（4 处缺口补齐，全形态一致）**：
  - **「动画」设置页**：此前按返回直接退出应用，现在回「设置」页（与「外观」页的返回层级一致）。
  - **列表顶部搜索栏展开时**：此前直接退出应用，现在第一次返回收起搜索栏并清空查询关键词（与「×」按钮行为一致），再按返回才逐级退出。
  - **平板 / 横屏宽屏双栏、右栏有选中笔记时**：此前直接退出应用，现在第一次返回先把右栏笔记未保存的内容冲刷落库并回到空态占位（复用详情页既有的最终保存流程，防抖窗内的编辑不丢失；最终保存失败则不离开、可重试），再按返回才退出应用。
  - **笔记预览模式的正文搜索栏展开时**：此前直接离开笔记，现在第一次返回收起正文搜索栏并清空查询（与「🔍」按钮的关闭行为一致），再按返回才离开笔记。
- **预测性返回（Predictive Back）兼容**：应用已启用 `enableOnBackInvokedCallback`（targetSdk 35），Android 13+ 的侧滑返回预览动画与上述每一层回退一致——侧滑时系统展示返回预览，松手才真正执行该层回退；对话框（备份、WebDAV、文件夹、确认等）在预览中同步播放关闭效果。

### 返回层级总览（自上而下逐层消化）

- **列表页**：创建菜单（弹出层最先）→ 收藏夹抽屉 → 多选模式 → 搜索栏 → 根页面（再按返回才退出应用）。
- **笔记详情页**：正文搜索栏 → 专注阅读 → 最终保存并回列表（自动保存确认不丢字）。
- **设置层级**：动画 / 外观 → 设置 → 列表。
- **各对话框与菜单**（删除确认、文件夹操作、备份菜单、WebDAV、恢复确认、导入错误、反馈等）：返回即关闭，不惊动底层页面。

### 兼容性

- 不触碰笔记数据库、备份与 WebDAV 格式；仅导航行为变化，各页面自带的返回箭头按钮行为与此前完全一致。
- 双栏清空选中复用既有的「详情最终保存」令牌流程，与窗口旋转 / 分屏互转共用同一套冲刷逻辑，无新增状态机。
- 升级直接覆盖安装即可。

## v2.17.4 — 2026-11-02

修复手机上 WebDAV 备份对话框按钮叠字错乱的问题（用户 v2.17.3 手机截图：底部「立即备份」与「取消」两个按钮文字重叠）。原因是「测试连接 / 仅保存 / 从 WebDAV 恢复 / 立即备份」四枚按钮组成的自动换行按钮组被整体塞进了 Material 3 `AlertDialog` 的 `confirmButton` 槽——该槽位内部按「各一枚单行按钮」的约定排版，嵌套按钮组折成两行后，第二行与 `dismissButton` 槽的「取消」重叠绘制。属于 SemVer Patch 修订：纯显示缺陷修复，无新功能、无数据格式变化；手表档布局不受影响。

### 缺陷修复

- **对话框按钮槽位回归 M3 约定用法**：`confirmButton` 槽只放主操作「立即备份」（加粗强调），`dismissButton` 槽只放「取消」，两槽各一枚单行按钮，任何屏宽下不会再重叠。
- **次要操作并入正文尾部**：「测试连接 / 仅保存 / 从 WebDAV 恢复」移到对话框正文表单之后，作为一行自动换行的文字按钮随内容滚动——全库唯一一处多按钮塞槽位的用法清理完毕，其余对话框（确认、恢复提示、备份菜单等）本就是单按钮槽位，不受影响。

### 兼容性

- 不触碰笔记数据库、备份与 WebDAV 格式；四个操作的回调与启用条件（忙时禁用）完全不变，仅布局位置调整。
- 升级直接覆盖安装即可。

## v2.17.3 — 2026-11-02

手表上两个备份对话框的界面优化（用户在 v2.17.2 实测截图反馈：「WebDAV 和备份（界面）下面太大了，上面能滑动的（区域）不多」——常驻的标题行与底部操作按钮占据约 195dp，挤压得滚动区只剩约 130dp，首屏基本只够放一个输入框；「备份与恢复」的紧凑排版仍约摸一屏边缘，底部 TXT 项被压到）。本版把常驻区收紧、菜单改为卡片式，属于 SemVer Patch 修订：纯手表档显示优化，无新功能、无数据格式变化；手机与平板分支渲染零变化。

### 界面优化（仅手表档生效）

- **底部操作按钮收紧**：`DialogActionButtons` 新增紧凑模式——36dp 高的胶囊底色按钮（强调动作用实心主色 `Button`，其余用次级容器色 `FilledTonalButton`，`labelMedium` 小字）。WebDAV 的四个操作在约 274dp 宽内容区从三行约 130dp 收进两行约 78dp，为上方滚动区让出约 50dp；底色也让触控范围更清晰。手机/平板对话框仍用原 TextButton，渲染不变。
- **标题行收紧**：两个手表全屏外壳改用共用紧凑标题行（`titleMedium` 标题 + 32dp 小号「取消 / 关闭」按钮，约 36dp；此前 `titleLarge` + 40dp 按钮加留白约 52dp）。
- **「备份与恢复」改卡片式菜单**：手表档的四个操作由纵向 TextButton 堆叠改为分组卡片（圆角容器 + 符号 + 单行标题 + 对齐分隔线，42dp 行高，视觉语言同设置页分组卡片）——符号沿用应用既有箭头字符集（↥ ↧ ⇈ ⇊，与设置页 ↥ ⇅ 同区块，渲染无风险）。说明压缩为两行短句；整体总高约 285dp，在约 320dp 可用高度内一屏完整显示，内部滚动保留作更小圆屏兜底。手机分支保持原有完整说明与按钮列表，零变化。
- **WebDAV 表单说明收紧**：手表档说明改一行短句（`labelSmall`）、字段间距 6dp、任务状态行同步小字；输入框保持 M3 标准高度（随无障碍字号缩放），表单过长由滚动区处理。
- **净效果**：WebDAV 手表首屏常驻区从约 195dp 收至约 120dp，滚动区多出约 75dp；「备份与恢复」一屏四项不再压底。

### 兼容性

- 不触碰笔记数据库、备份与 WebDAV 格式；不改变任何回调语义与业务逻辑，仅布局与样式。
- 上传源码包中的 `.kotlin/` 构建缓存目录不计入交付包（与代码无关）。
- 升级直接覆盖安装即可。

## v2.17.2 — 2026-10-31

修复手表上「备份与恢复」对话框底部内容被截断的问题（用户截图：设置 → 备份与恢复，底部「导出 / 导入 TXT 明文备份」被截出屏幕、无法触达）。v2.16.3 为手表引入的全屏对话框外壳本身正确（菜单区可滚动），但菜单内容沿用常规字号与间距：在约 298×365dp 的手表屏上，两段说明加四个操作比可用高度多出几十 dp，而滚动手势在手表上并不可靠，底部操作看起来就是被截断且拿不到。属于 SemVer Patch 修订：纯显示缺陷修复，无新功能、无数据格式变化。

### 缺陷修复

- **手表档排版收紧（主修复）**：手表档菜单改为短句说明（`bodySmall`）+ 4dp 间距 + 12/8dp 内边距——全部内容约 250dp 高，在约 320dp 的可用高度内一屏放下，无需滚动即可看到四个操作；更小的圆屏仍由内部滚动兜底。手机与平板分支保持原有完整说明与排版，零变化。
- **方形手表档位漏判加固**：窗口宽度分类此前只看宽度（< 320dp 为手表档）。方形手表整机宽度可达 320dp 及以上（如 480×480px @ hdpi 恰为 320dp），会被漏判为普通手机档，进而使用不适配方形矮屏的常规 `AlertDialog`——内容超高时底部按钮整行丢失且无法滚动。新增形状规则：短边 < 480dp 且宽高差 ≤ 40dp 的近方形窗口（覆盖圆屏带下巴形制）一律按手表档处理。手机竖屏/横屏（长宽差数百 dp）、折叠屏与桌面窗口不受影响；短边 ≥ 480dp 的方形窗口（平板方形分屏）保持原档位。
- **常规对话框分支补上限高滚动**：`BackupMenuDialog` 的 `AlertDialog` 分支此前是唯一没有使用 `DialogContentColumn`（限高 + 内部滚动）的对话框正文，矮窗口（横屏手机等）下说明与操作会被顶出屏幕。现对齐 `WebDavBackupDialog` 的既有范式。

### 测试

- `WindowSizeClassTest` 新增四组用例：方形手表（320×320、298×298、圆屏带下巴 320×340）判为手表档；矩形窗口（竖屏/横屏/旧比例）与短边 ≥ 480dp 的大方形窗口不受影响；`effectiveWidthClass` 在修正与宽度断点两条路径上的边界值全部断言。

### 兼容性

- `WindowWidthClass.of` 的断点语义与既有全部用例不变；手表紧凑样式（12dp 内边距、收小字号等）本就为手表档设计，方形手表进入该档后整体受益。
- 不触碰笔记数据库、备份与 WebDAV 格式；升级直接覆盖安装即可。

## v2.17.1 — 2026-10-19

修复编辑时的键盘遮挡：双击进入编辑、软键盘弹出后，若光标行被键盘盖住，编辑器自动上滚到「光标刚好位于键盘上沿之上」的位置；光标原本就完整可见时不做任何滚动，不打扰用户已调好的阅读位置。属于 SemVer Patch 修订：纯交互缺陷修复，无新功能、无数据格式变化。

### 缺陷修复

- **键盘弹出后的光标可见性核对**：`NativeNoteEditor` 此前只做 `requestFocus` + `setSelection` + `showSoftInput`，没有处理键盘弹出对可视区域的压缩——双击靠下的文字时，`setSelection` 触发的滚动发生在键盘弹出之前，键盘随之盖住光标，用户需要手动上滑。
- **只滚被遮挡的情况**：核对逻辑严格判定「光标行底部 > 可视区底边」才滚动，滚动量为「遮挡高度 + 8dp 空隙」，让光标行恰好落在键盘上沿之上；光标原本可见则直接返回，不产生任何位移。
- **不依赖 API 30+ 的 IME insets**：应用以 `adjustResize` 运行（非 edge-to-edge），键盘弹出会直接压缩编辑器高度——编辑器底边即键盘顶边，高度变化量即键盘高度。因此在 `onSizeChanged` 检测到高度变小后，于下一帧（布局稳定时）核对一次；该方式在 minSdk 26 的全版本一致可靠。核对是幂等的：滚动后光标可见，后续布局回调不会重复滚动。
- **副作用边界**：键盘收起（高度变大）不触发；用户主动滚动不触发；手表无软键盘不触发。分屏/旋转等导致的高度变化也会走同一核对——光标被遮挡时滚到可见属于合理行为。

### 兼容性

- 仅修改编辑器内部的布局回调与滚动，界面结构、字体、保存逻辑与数据格式零变化。

## v2.17.0 — 2026-10-19

新增「动画」档位设置：在原有极速档基础上补齐三个更高档位（标准 / 舒展 / 沉浸），设置页四选一、即时生效、持久化保存。所有档位共用同一批动画（数量与种类不变），仅时长、缓动与列表项位置弹簧的刚度不同。属于 SemVer Minor 修订：向后兼容的功能新增，默认档与 v2.16.7 完全一致，无数据格式变化。

### 四档规格

| 档位 | 微反馈 | 状态反馈 | 页面过渡 | 列表位置弹簧 |
|---|---|---|---|---|
| 极速（默认） | 80ms | 100ms | 140ms | `StiffnessHigh`（约 140ms） |
| 标准 | 100ms | 130ms | 180ms | `StiffnessMedium`（约 300ms） |
| 舒展 | 130ms | 170ms | 230ms | `800`（约 450ms） |
| 沉浸 | 160ms | 210ms | 300ms | `400`（约 650ms） |

全部档位保持无回弹（`DampingRatioNoBouncy`）与同一缓动曲线，动画仍只在 alpha / scale 等绘制层发生，不引入布局动画。

### 设置与持久化

- **设置页新增入口**：设置 → 外观 → 「动画」，副标题显示当前档位；进入后为四选一说明卡片（序号 1–4 即速度梯度，符号用数字避免字形覆盖问题），选中即时生效。
- **持久化**：新增 `MotionPreferences`（SharedPreferences `motion_preferences`），键 `motion_level`；未知或缺失值回落到极速档。
- **冷启动**：`AnJianApplication` 将档位读取加入既有的后台预热列表，主线程首帧直接命中内存缓存；`AnJianTheme` 通过 `LocalMotionLevel` 注入，默认极速档，首帧零额外计算。
- **注入点单一**：`AnJianTheme(motionLevel = …)` → `CompositionLocalProvider`，所有动画调用点已统一经 `motionSpec()` 读取，新增/切换档位不需要逐个修改。

### 测试

- 新增 `MotionLevelTest`：校验四档时长严格递增、极速档与旧 `MotionTokens` 完全一致、未知持久化值回落到极速档。
- 既有 `MotionTokensTest` 继续通过（`MotionTokens` 保持为极速档兼容层）。

### 兼容性

- 默认档（极速）与 v2.16.7 观感完全一致；老用户升级后不会感知到动画变化，除非主动切换档位。
- 新增一个独立的偏好文件，不触碰笔记数据库、备份与 WebDAV 格式。

## v2.16.7 — 2026-10-19

动效系统档位化 + 现有动画优化。**不新增任何动画效果**，动画数量与种类保持 6 处不变。把原有 `MotionTokens` 常量升级为「档位 → 规格」的动效系统：当前版本只实现最低档（`FASTEST`，也是动画速度最快的档位），并为后续三个更高档位预留扩展点。属于 SemVer Patch 修订：无新功能、无数据格式变化，两处速度修正见下。

### 动效档位（为后续三档预留）

- **`MotionLevel` / `MotionSpec`**：档位枚举持有完整规格（`micro` / `fast` / `medium` 三档时长、缓动、列表项位置弹簧）。当前唯一档位 `FASTEST` 的取值与 v2.16.6 完全一致（80 / 100 / 140ms），即「现有观感就是最低档」。
- **`LocalMotionLevel` + `motionSpec()`**：档位经 `staticCompositionLocalOf` 注入（默认最低档），主题入口 `AnJianTheme` 统一 Provider。后续新增三个档位只需在枚举中追加一项、在 Provider 处换成用户选择——6 个调用点已全部改为读档位规格，无需逐个修改。
- **冷启动**：档位默认值由 `staticCompositionLocalOf` 直接给出，`MotionSpec` 在枚举构造时创建一次（零逐帧分配），首帧不产生任何额外计算；主题过渡与页面淡入在首帧直接落在目标值，冷启动不播动画、不增加启动延迟。
- **`MotionTokens` 降级为兼容层**：时长常量改为从 `FASTEST.spec` 读取的 getter（单一事实来源，不再维护第二套数值），既有调用点与 `MotionTokensTest` 断言全部继续成立。

### 动画优化（不新增动画）

- **列表项位置动画提速**：星标/置顶/删除/排序后的滑动就位，弹簧由 `StiffnessMedium`（收敛约 300ms）改为档位规格中的高刚度（`StiffnessHigh`）+ 无回弹，收敛时间降到与页面过渡同量级（约 140ms）——此前它是全套动画里唯一明显慢于「最快档」节奏的项。
- **详情页顶栏退场统一微反馈时长**：专注阅读切换时顶栏收起由 140ms 改为 80ms，与其余退场动画（空状态、保存指示）一致——收起比展开更快。

### 兼容性

- 动画仍为 6 处（主题过渡、列表项位置、列表空状态、详情页淡入、顶栏显隐、保存指示），无任何新增；除上述两处时长/刚度修正外，观感与 v2.16.6 一致；无数据格式变化。

## v2.16.6 — 2026-10-19

性能优化，行为零变化。针对阅读与搜索路径上的重复计算与重复分配做定点优化：长文档搜索导航、大表格测宽、列表选中态派生、标题/代码块样式构造、WebDAV 恢复对话框的日期格式化。属于 SemVer Patch 修订：纯内部实现优化，界面、交互、数据格式均不变。

### 搜索导航（长文档收益最明显）

- **命中区间与当前命中定位拆分为两级记忆**：此前每次点「上一个/下一个」都触发 `computeMarkdownSearchIndexFromTexts` 对全文档所有文本段重新执行字符串匹配——而命中区间只依赖（展示文本，查询词），与当前序号无关。现拆为 `computeSearchRanges`（只在输入变化时重算）+ `buildSearchIndex`（在已有区间上定位当前命中，O(命中数)、不触碰原文）。长文（数万字）连续翻命中时，单次导航从「全量重扫」降为「遍历命中列表」。原函数签名保留并委托新实现，既有单元测试无需改动。

### 渲染路径

- **标题样式记忆化**：`MarkdownHeading` 的字号/行高/字重由标题级别唯一决定，改为 `remember(baseStyle, level)`，避免每次重组新建 `TextStyle`，同时让下游 `Text` 在样式未变时具备跳过重组的条件。
- **代码块样式记忆化**：15sp/25sp 的派生样式同样改为 `remember(baseStyle)`。
- **表格测宽去掉 `AnnotatedString` 分配**：列宽测量改用 `TextMeasurer.measure(text: String, …)` 重载。大表（如 50 行 × 6 列）首次布局从 300+ 次 `AnnotatedString` 包装降为零；测量结果仍按（表内容，样式，密度）记忆化，重组不重算。

### 列表与设置

- **选中态派生值记忆化**：笔记列表的「选中项是否全部置顶」（`notes.filter { it.id in selectedNoteIds }.all { … }`，O(n×m)）改为 `remember(notes, selectedNoteIds)`，不再随每次重组重扫全表。
- **WebDAV 恢复对话框复用 ThreadLocal 日期格式化器**：原先在字符串模板里 `SimpleDateFormat(...)` 每次重组新建实例；改用既有 `NoteDateFormatter`（`MainActivity` 中的 ThreadLocal 缓存，与列表日期同一格式），顺带移除因此失效的两个 import。

### 兼容性

- 全部改动为内部实现优化：搜索命中结果、高亮范围、滚动定位、表格列宽、列表选中逻辑、日期显示文案均与 v2.16.5 完全一致；无数据格式变化。

## v2.16.5 — 2026-10-19

代码质量优化，行为零变化。经过连续多轮功能迭代，源码积累了可观的工程债：9 个业务文件从早期拆分时复制了同一份 212 行的 import 模板，大量 import 已不再被使用；表格渲染路径存在逐格重复构造的不必要分配。本版集中清理，不改变任何用户可见行为。属于 SemVer Patch 修订：纯内部质量改进，无功能增删、无数据格式变化。

### 代码清理

- **清理 884 个未使用 import**：`Dialogs.kt`（212 → 8）、`FolderDialogs.kt`（212 → 31）、`MainActivity.kt`（212 → 59）、`NoteDetailPage.kt`（212 → 121）、`NoteListPage.kt`（212 → 88）、`SettingsPages.kt`（212 → 82）、`WebDavSupport.kt`（20 → 19）。全部为历史拆分文件时整块复制 import 的残留；源码总量 9416 → 8532 行。清理采用保守规则：星号导入、`as` 别名、以及 `getValue`/`setValue`/`componentN`/`iterator` 等**语法级隐式使用**的操作符导入一律保留（`by` 委托、解构、`for` 循环不产生字面量标识符，按名字匹配会误删），逐文件验证「除 import 行外正文逐字节一致」。

### 渲染热路径优化

- **`bodyStyle()` 记忆化**：改为 `remember(LocalMarkdownFontFamily.current)` 缓存，同一字体族下所有调用点共享实例。此前每次调用都新建 `TextStyle`，表格逐格、列表逐项等高频路径在每次重组时重复分配。
- **表格单元格样式表格级复用**：单元格样式（16sp/27sp）原先在 `MarkdownTableRow` 内**逐格**调用 `bodyStyle().copy(...)` 构造，N 格 × 每次重组 = N 次分配；现改为 `MarkdownTable` 内构造一次、随参数传入。同时修正局部变量 `bodyStyle` 与同名函数 `bodyStyle()` 的遮蔽，改名为 `tableCellStyle`/`tableHeaderStyle`。
- **行内不变量上提**：字重、文字颜色、行 TSV 在行级计算一次（`rowCopyText` 用 `remember(cells)` 缓存），不再逐格重复读取 `MaterialTheme` 与拼接字符串。
- **长按菜单懒组合**：`DropdownMenu` 由常驻（`expanded = menuVisible`）改为仅在展开时组合（`if (menuVisible)`），未长按的单元格不再常驻菜单节点；展开动画不受影响（内部 `MutableTransitionState` 首帧从收起态起播）。

### 兼容性

- 全部改动均为内部实现调整，界面、交互、数据格式零变化；`getValue`/`setValue` 等隐式操作符导入经专门规则保护，`by` 委托语义不变。

## v2.16.4 — 2026-10-18

修复表格预览时长按选择的体验缺陷。用户反馈「长按没有弹出手柄左右拖动选择，直接全选一整行了」。根因：表格单元格是固定宽度的短文本，而外层整篇文档被 `SelectionContainer` 包裹后，Compose 的长按选择用 `BreakIterator` 对长按位置分词——「研发部」这类单格中文整体被视为一个词，长按即整格选中，没有可拖动微调的手柄；跨格选择还会与表格的横向滚动手势竞争，且系统「复制」对跨格选择输出无分隔拼接文本、丢失表格结构。这是框架层无解的既定行为，应用侧正确修法是禁用表格的系统选择，改由应用自己的长按上下文菜单承接复制需求。属于 SemVer Patch 修订：纯交互缺陷修复，无数据格式变化。

### 缺陷修复

- **表格禁用系统文本选择**：表格内容区包入 `DisableSelection`（`androidx.compose.foundation.text.selection`，1.0.0 起的稳定 API，官方文档明确的局部禁用通道）。长按表格单元格不再触发系统 ActionMode 上下文菜单与选择手柄——「直接全选一整行」与手柄错位的现象随之消失。`DisableSelection` 仅作用于表格子树，正文其余部分（段落、列表、引用等）的系统选择体验零变化。
- **长按改为应用自己的复制菜单**：长按任意单元格（含表头）弹出锚定该格的上下文菜单——「复制该格 / 复制该行 / 复制整表」三级。长按检测用 `detectTapGestures(onLongPress)` 加在格子 Box 上（Main pass 消费），与单元格 Text 自身的 `nonConsumingTapGestures`（Initial pass，负责短按与双击）互不干扰：短按点击链接、双击进入编辑的行为与原先完全一致。
- **复制结果保持表格结构**：复制该格为纯文本；复制该行/整表为 TSV（制表符分隔），与右上角常驻复制按钮同一格式约定，粘贴回表格类应用不会丢失结构。右上角按钮保留，承担「快速复制整表」的一步操作。

### 兼容性

- 正文非表格部分的选择、复制、长按链接行为零变化；表格的短按/双击行为零变化；备份与 WebDAV 数据格式不变。代码块的系统选择未改（代码行通常较长，分词选择相对可用）——若后续有同类反馈可参照本方案处理。

## v2.16.3 — 2026-10-17

手表端「备份与恢复」对话框显示不完全的修复。用户在手表上打开该对话框，实测（约 298×365dp 的屏幕）出现标题被顶出屏幕顶部、第四个动作按钮「导入 TXT 明文并完整恢复」整行丢失的病灶。根因是 Material3 `AlertDialog` 的两条硬约束在小屏上的叠加：其一，`BasicAlertDialog` 对内容施加 `sizeIn(minWidth = 280.dp, maxWidth = 560.dp)`，手表屏不足 320dp 宽时 280dp 卡片两侧仅剩约 9dp 边距，且该 `sizeIn` 位于调用方 modifier 的内层（`constrain` 语义会把传入约束钳制进目标区间），外层任何 `widthIn(max = …)` 封顶都无法击穿它；其二，`AlertDialog` 的文本槽是 `Modifier.weight(1f, fill = false)` 的 Box——不限高、不滚动，内容超高时实测标题被顶出屏幕、按钮行整行丢失而非可滚动到达。修复沿用本应用 `WebDavBackupDialog` 已确立的手表对话框范式：手表改用全屏 `Dialog(usePlatformDefaultWidth = false)`，标题行（「备份与恢复」+ 右侧「关闭」）常驻，菜单区 `weight(1f).verticalScroll` 内部滚动，`statusBarsPadding` / `navigationBarsPadding` 避让系统栏；手机与平板路径完全不变。属于 SemVer Patch 修订：纯布局缺陷修复，功能行为与数据格式零变化。

### 缺陷修复

- **修复手表「备份与恢复」对话框内容显示不完全**：`BackupMenuDialog` 在 Watch 档（`rememberIsWatchWindow()`）改用全屏对话框——整屏 `Surface(fillMaxSize)` + 常驻标题行 + `weight(1f).verticalScroll` 滚动菜单区。四个动作按钮与两段说明文字在任意高度的手表屏上均可滚动到达，标题不再被顶出屏幕，按钮不再整行丢失。
- **内容外壳共享、双分支零分叉**：菜单内容抽为共享的 `menu: @Composable ColumnScope.() -> Unit`（说明文字 + 四个按钮 + 分隔线），手表全屏分支与手机 `AlertDialog` 分支复用同一内容；两段说明文字显式声明 `bodyMedium` + `onSurfaceVariant`（与 `AlertDialog` 原先通过 `ProvideContentColorTextStyle` 注入的 SupportingText 令牌一致），手机/平板分支视觉零变化。
- **未走「外层修饰符封顶」的死路**：曾评估用外层 `widthIn(max = …)` 收窄对话框规避 280dp 下限，查 `Size.kt` 官方源码证实 `sizeIn` 的 `enforceIncoming` 会把传入 max 抬升到目标 min（160dp 传入 → 280dp 生效），外层封顶在语义上不可能击穿内层下限——故采用整棵替换方案而非在错误方向上叠加修饰符。

### 兼容性

- 手机与平板布局零变化（`AlertDialog` 分支与原实现逐像素一致）；手表仅该对话框的表现变化，备份/恢复功能行为（导出 ZIP、导入 ZIP、导出 TXT、导入 TXT）完全不变；无数据格式变化。

## v2.16.2 — 2026-10-17

v2.16.1 复制图标的事故修复与设计换代。v2.16.1 为规避 Unicode 缺字形问题，将复制按钮图标改为手写的矢量路径，但该 pathData 的后页子路径轨迹损坏（`h2L2,17L2,3` 的病态折返将后页轮廓完全抹掉），实际渲染只剩一个空心方框前页环——用户构建后截图反馈「这样子了」。且经典双页轮廓设计的 2 单位描边缩放到 16dp 仅约 1.3dp 粗，小尺寸下发虚。本版本换用 Material Symbols（Google 官方现行设计系统）实心版 content_copy 路径，实心形状无细描边，小尺寸一眼可辨。属于 SemVer Patch 修订：纯图标缺陷修复，功能行为与数据格式零变化。

### 缺陷修复

- **修复复制图标渲染为空心方框**：`ic_copy.xml` 的 pathData 后页子路径 `M16,1L4,1c-1.1,0 -2,0.9 -2,2L2,17h2L2,17L2,3c...` 中，`h2L2,17L2,3` 是一段零宽锯齿 + 原路回溯的病态轨迹（划到 (4,17) 折回 (2,17) 再返上 (2,3)），后页的顶横带与左竖带被抵消抹掉，只剩前页空心环。换用官方路径后后页 L 形露边恢复，图标恢复「双页复制」语义。
- **图标换代：实心设计**：由经典双页轮廓版（material-design-icons 2014 版）换为 Material Symbols 实心版（Google 官方现行设计，Apache 2.0，经 Iconify 官方镜像获取）。轮廓版 2 单位描边在 16dp 显示尺寸下仅 1.3dp 粗；实心版无细描边，48px（16dp@3x）渲染目检可读性显著更优。路径使用 `q/T` 二次贝塞尔语法，Android VectorDrawable 原生支持。
- **可见度调整**：表格复制按钮图标 14dp → 16dp、常态 tint 透明度 0.55 → 0.65（实心图标配合适度透明度，既有存在感又不抢内容）；代码块复制按钮 15dp → 16dp；点击反馈仍为 1.2 秒对勾 + 主色。

### 工程教训（已固化为源码注释）

- **不再手写 SVG pathData**：按字符级排错极易出错，且错误在渲染前完全不可见——本次事故即手写路径损坏却通过静态检查交付。新规则：UI 图标路径一律从官方镜像（Iconify / material-design-icons）获取，下载后用渲染图目检验证（本次以 192px 与 48px 两档渲染比对三个候选后定选）。该规则已写入 `ic_copy.xml` 头部注释。

### 兼容性

- 手机与手表布局零变化；复制按钮功能行为（写入剪贴板）与 v2.16.1 完全一致，仅图标视觉呈现变更；无数据格式变化，备份与 WebDAV 格式不变。

## v2.16.1 — 2026-10-17

Markdown 渲染器图标缺陷修复：表格与代码块的复制按钮此前使用 Unicode 符号 `⧉`（U+29C9）作图标，该字符在 Roboto / Noto Sans CJK 等安卓设备字体中没有字形，实际渲染为方框乱码（用户构建 v2.16.0 后截图反馈）。现两处图标均改用矢量 drawable（标准路径绘制，任何设备一致渲染且可跟随主题着色），并在点击后切换为对勾图标 1.2 秒作操作反馈，与详情页「✓ 已保存」的反馈节奏一致。属于 SemVer Patch 修订：纯缺陷修复，无新功能，无数据格式变化。

### 缺陷修复

- **修复表格复制按钮方框乱码**：`MarkdownTableRenderer` 右上角复制按钮的图标由 `Text("⧉")` 改为 `Icon(painterResource(R.drawable.ic_copy))`——矢量路径不依赖设备字体字形覆盖，14dp 尺寸在表格 32dp 高的标题行内比例协调；容器由裸 Text 改为带 `clip(RoundedCornerShape(6.dp))` 与点击水波纹约束的 Box，热区与视觉边界一致。
- **修复代码块复制按钮方框乱码**：`CodeBlockContent` 的 IconButton 内 `Text("⧉", 16.sp)` 同样改为矢量 Icon（15dp），IconButton 30dp 宽尺寸不变，语言标签与按钮的间距节奏保持原样。
- **复制成功对勾反馈**：两处按钮点击后 1.2 秒内图标切换为 `ic_copy_done`（对勾）并着主色（`colorScheme.primary`），随后自动恢复；`copyFeedback` / `codeCopyFeedback` 状态由 `LaunchedEffect` + `delay(1_200)` 驱动，组合销毁时协程自动取消，无泄漏。

### 图标资源

- **新增 `res/drawable/ic_copy.xml`**：Material「复制」标准路径（双页叠合轮廓），24dp 视口、fillColor 由 tint 注入——即深色模式下无需第二套资源。
- **新增 `res/drawable/ic_copy_done.xml`**：对勾路径，同为 24dp 视口 tint 注入。
- **不再使用非常用 Unicode 符号作 UI 图标**：此类字符的字形覆盖取决于设备随机附带的字体集，本修复确立的规则是——UI 图标一律使用矢量 drawable，源码注释中已注明 `⧉`(U+29C9) 缺字形的教训，防止回归。

### 兼容性

- 手机与手表布局零变化；复制按钮点击后的功能行为（写入剪贴板）与原实现完全一致，仅视觉呈现与反馈增强；无数据格式变化，备份与 WebDAV 格式不变。

## v2.16.0 — 2026-10-17

平板适配第二阶：Expanded 档（窗口宽度 ≥ 840dp）启用「列表-详情」双栏布局——左侧笔记列表常驻，右侧为当前选中笔记的阅读/编辑 pane，点选即切换，无需整页往返。这是用户明确要求的多设备适配方向（「本来就是想适配安卓多设备的」）的核心一步。双栏不是简单的「并排放两个页面」：详情 pane 的离开必须经过自身的最终保存确认，因此切换选中、窗口尺寸类变化（旋转/分屏/折叠屏）都由「意图 + 令牌」协议接管，保证防抖窗内的最后编辑不丢失。属于 SemVer Minor 修订：向后兼容的布局增强，手机与手表零变化，无数据格式变化。

### 双栏布局（Expanded）

- **左列表右详情**：`twoPaneFor(widthClass)` 仅 Expanded 为 true；列表 pane 宽度按分类固定 400dp（`listPaneWidthFor`），详情 pane 取剩余空间（最窄 840dp 窗口下也有 440dp），中间 1dp 分隔线（outlineVariant 降透明度）。Medium 档（600–839dp）刻意不分栏：400dp 列表会把详情挤压到 200–440dp，不如维持单栏封顶居中。
- **详情 pane 空态 `DetailPaneEmptyState`**：未选中笔记时右侧显示「选择左侧笔记开始阅读」占位，保留新建入口；与列表空态（EmptyNotes）引导语区分。
- **选中高亮**：双栏下 NoteCard 的选中态并入 pane 选中（`selected = note.id in selectedNoteIds || note.id == paneSelectedNoteId`），当前阅读项一目了然；批量选择与 pane 选中视觉可区分且互不干扰。
- **详情行长不受双栏影响**：详情页内部仍按 `contentMaxWidth`（Expanded 720dp）做行长封顶；双栏下 pane 实际宽度（440–1200dp）通常小于封顶值，widthIn 恒等，长文本同样不会横贯。

### 保存协议（切换选中不丢编辑）

- **离开意图 `DetailExitIntent`**：详情 pane 的「切换选中 / 提升为整页 / 降级回双栏」三种流向，先由宿主记录意图（Switch(target) / Promote / Demote）再请求离开，详情自身完成最终保存后于 onBack 统一应用。避免了「组合直接销毁导致 700ms 防抖窗内的最后编辑丢失」——`rememberCoroutineScope` 离开组合即取消，直接切走会丢保存。
- **令牌 `leaveRequest`**：宿主每次自增令牌触发详情的 `finalizeAndLeave(forceLeave = true)`；forceLeave 跳过「已有笔记第一次返回仅切预览」的停留交互，直接冲刷离开（保存失败则停留并提示，意图不应用）。连续快速点选时令牌可能被 `leavingInProgress` 防抖忽略，但意图对象已被覆盖为最新目标，保存完成后应用的是最新意图，不会卡在旧笔记。
- **editorScope 提升到 NotesApp**：详情保存协程不再绑在详情组合上，pane 销毁时未落盘的防抖保存照常完成；`queueSaveNote` 本身在 viewModelScope 执行，写入与组合生命周期双重解耦。
- **窗口尺寸类变化的 Promote/Demote**：`LaunchedEffect(twoPane)` 监听分类切换——窗口缩窄（旋转/分屏/合上折叠屏）时把双栏选中态提升为整页导航（新草稿不提升：草稿已入库，点选即可打开）；窗口展宽时把整页导航降级回双栏选中态。两种流向都走令牌 + 最终保存，与手动切换选中同一套机制。
- **旋转/分屏不再重建 Activity（基础设施修复）**：Manifest 为 MainActivity 补充 `configChanges`（orientation/screenSize/smallestScreenSize/screenLayout/density，原有 uiMode 保留）。此前旋转与分屏调整会销毁重建 Activity，所有 Compose 状态丢失——正在编辑的笔记退回列表且防抖窗内的最后编辑随 `rememberCoroutineScope` 一起取消。补充后配置变化由 Compose 响应式处理：`LocalConfiguration` 驱动 `rememberWindowSizeClass` 重组，双栏/单栏切换、Promote/Demote 与保存冲刷全部按设计执行，编辑状态跨旋转完整保留。字体缩放（fontScale）刻意不纳入：保持系统字体大小变化时的既有行为。
- **批量删除联动**：双栏下被选中的笔记若在删除集合内，同步取消 pane 选中，避免展示已删除笔记；残留竞态（删除前 700ms 内的迟到保存复活）维持 v2.15.1 的既有论证：实际不可达，不引入第二套取消机制。

### 测试

- **双栏契约**（AdaptiveLayoutTest 新增 5 例）：分栏仅 Expanded（Medium 刻意排除并有注释论证）；0–1600dp 全区间扫描 `twoPaneFor` 与 `WindowWidthClass.of` 逐 dp 对齐；列表 pane 宽度仅双栏档为 400dp（其余 Unspecified）；最窄 Expanded（840dp）下列表 + 详情不超窗且详情 ≥ 400dp；双栏详情 pane 宽度小于 720dp 封顶值的既有事实固化（防止将来误调 pane 宽度）。

### 兼容性

- 手机竖屏与手表布局、交互零变化（双栏代码路径在 Watch/Compact/Medium 不激活）；无数据格式变化，备份与 WebDAV 格式不变。
- 构建配置：Gradle 与 Kotlin 编译守护进程堆上限由 2GB 提升至 4GB——MainActivity 已增长到 3700+ 行，Compose 编译器在 2GB 下报「Not enough memory」无法完成编译（开发机内存不足 4GB 的用户可自行调回）。
- 源码结构：MainActivity.kt 按职责拆分为 6 个文件（MainActivity 应用外壳 / NoteListPage 列表与卡片 / NoteDetailPage 详情与保存状态机 / SettingsPages 设置与备份对话框 / FolderDialogs 收藏夹对话框 / Dialogs 通用确认框），单文件从近 4000 行降到 1400 行以内。拆分是纯机械重构，代码内容与行为不变；同包内共享声明由文件私有（private top-level）调整为模块内可见（internal），单元测试访问不受影响。

## v2.15.1 — 2026-10-16

宽屏专项复查修复：导航抽屉（收藏夹侧边栏）此前按屏幕宽度的 76% 拉伸，手机竖屏（约 312dp）与手表（约 182dp）比例合理，但 840dp 的 Medium 屏会拉到 638dp、1280dp 的平板会拉到 973dp，远超 Material3 的 360dp 规范值。现按窗口宽度分类封顶：Medium/Expanded 固定 360dp，Watch/Compact 保持 76% 比例填充不变。属于 SemVer Patch 修订：仅修复宽屏下的一个显示缺陷，手机与手表行为零变化。

### 缺陷修复

- **修复宽屏导航抽屉过宽**：抽屉宽度由 `fillMaxWidth(0.76f)` 改为 `fillMaxWidth(0.76f).contentWidthCap(drawerMaxWidth())`——Medium/Expanded 封顶 360dp（1280dp 平板由 973dp 收为 360dp，840dp 中屏由 638dp 收为 360dp），Watch/Compact 不封顶（手机 312dp、手表 182dp 与原来一致）。分档逻辑 `drawerMaxWidthFor` 为纯函数，有单元测试契约；封顶机制复用 v2.15.0 已验证的 `contentWidthCap`（FillNode 上报子节点实际尺寸，fill 之后封顶如实生效）。

### 兼容性

- 手机竖屏与手表的抽屉宽度、布局与交互零变化；无数据格式变化，备份与 WebDAV 格式不变。

## v2.15.0 — 2026-10-16

本版本把界面适配从「单阈值的紧凑模式」升级为「窗口尺寸分类驱动的多档布局」，并把单位纪律（dp 定义尺寸、sp 定义文字、禁止 px 写死、禁止全局缩放）固化为可执行的源码守护测试。宽度分类参照 Material3 窗口尺寸类断点并保留手表专用档：Watch（< 320dp，手表/分屏小窗）维持最紧凑策略，Compact（320–599dp，手机竖屏）保持原有布局完全不变，Medium（600–839dp，手机横屏/折叠屏展开/分屏主区）与 Expanded（≥ 840dp，平板）启用宽屏布局——页面水平内边距逐档放宽（24/28dp），整页内容宽度封顶（640/720dp）并水平居中，长文本行不再横贯平板。判定只看当前窗口：旋转、分屏调整、折叠屏展开都会实时切换布局。属于 SemVer Minor 修订：向后兼容的适配增强，无新功能入口；手机竖屏用户界面零变化。

### 窗口尺寸分类（WindowSizeClass）

- **新增 `WindowSizeClass`**：宽度四档（Watch / Compact / Medium / Expanded）+ 高度三档（Compact < 480dp / Medium / Expanded ≥ 900dp），断点与 Material3 规范一致（600/840、480/900），Watch 档为应用自有的更细档位；分类为纯函数 `of(widthDp)`，边界与单调性有单元测试契约（0–1600dp 全区间扫描）。
- **响应式切换**：`rememberWindowSizeClass()` 监听当前窗口配置，分屏调整、旋转、折叠屏展开/小窗出入时布局自动切换，无需手动刷新；判定依据是窗口而非设备型号。
- **内边距分档**：页面水平内边距 Watch 12dp / Compact 20dp / Medium 24dp / Expanded 28dp（原 v2.14.0 的紧凑策略收敛到 Watch 档，`rememberIsCompactWidth()` 更名为 `rememberIsWatchWindow()`，语义更准确）。
- **宽屏内容封顶**：列表页、详情页、设置页、外观页在 Medium/Expanded 下内容宽度封顶（640/720dp，约 60–75 个中文字符的阅读行长）并水平居中；Compact/Watch 下不封顶，与原来完全一致。
- **封顶修饰符 `contentWidthCap`**：统一入口，Infinity（不封顶）时恒等返回；规避了直接把 Dp.Infinity 传入 widthIn 会使子约束上限变成 Int.MAX_VALUE（21 亿 px）的陷阱，并依赖 FillNode 上报子节点实际尺寸的源码级行为保证 fillMaxSize() 之后封顶仍能如实生效。

### 单位纪律（守护测试）

- **新增 `UnitDisciplineTest`（源码扫描守护）**：把三条硬规则变成 ./gradlew test 可执行契约——禁止硬编码 px 字面量（只允许 dp 定义 + `with(density){ Dp.toPx() }` 的 Canvas 正规转换）、禁止 sp 流入尺寸类修饰符（size/padding/width/height/offset/sizeIn/spacedBy/PaddingValues）、禁止 dp 流入文字属性（fontSize/lineHeight/letterSpacing）、禁止全局缩放界面（fontScale 写入 / updateConfiguration / 覆盖 LocalDensity）。扫描前剥离注释与字符串，示例代码与文档提及不会误报；规则对违规样本逐条验证可命中。
- **全量审计结论**：现有源码 21 个主源文件全部合规——198 处尺寸均为 dp、61 处文字均为 sp，Canvas 绘制（编辑滑条、代码徽章）均走 dp→toPx 转换，无任何 px 写死；无 fontScale/密度篡改，Manifest 未拦截系统字体缩放，全局缩放在系统设置下照常生效。

### 兼容性

- 手机竖屏（320–599dp）布局与交互零变化；手表档行为与 v2.14.0 一致。
- 新增能力均为内部适配层，无公开 API 变化，无数据格式变化，备份与 WebDAV 格式不变。

## v2.14.0 — 2026-10-14

本版本修复手表等小屏设备上的显示问题，并一并修复四个已定位的缺陷。小屏适配按「当前窗口宽度 < 320dp」判定：手表整机、手机分屏/小窗自动进入紧凑布局，普通手机完全不受影响；WebDAV 备份对话框在小屏上改为全屏页（标题与操作常驻、表单滚动），根治按钮被裁切。另修复 v2.12.0 引入的一个升级崩溃（数据库索引未随实体声明，旧版本用户覆盖升级会直接崩溃）、空状态搜索闪烁、详情页首帧多余计算与搜索摘要极端空白边界。属于 SemVer Minor 修订：向后兼容的体验增强与缺陷修复，无新功能入口。数据库由版本 7 升至 8（仅补齐索引，自动迁移，无列与数据变更），备份与 WebDAV 格式不变。

### 小屏适配（手表 / 分屏小窗）

- **紧凑布局判定**：新增 `AdaptiveLayout`（窗口宽度 < 320dp 即紧凑模式），阈值行为有单元测试契约；判定只看窗口宽度，折叠屏展开、平板不受影响。
- **WebDAV 备份对话框（重点修复）**：
  - 修复操作按钮被裁切：原 confirmButton 内自建单行 Row 使四个操作（测试连接 / 仅保存 / 从 WebDAV 恢复 / 立即备份）在窄屏上超出对话框宽度直接被切掉；现改为 FlowRow 自动换行，任何宽度都不会裁切。
  - 小屏改为全屏对话框：标题栏与操作区常驻、表单区域滚动并自动避让键盘，整表单再高也不会把按钮顶出屏幕。
  - 修复服务器地址占位符断行：占位符与标签改为单行省略，URL 不再被撑成两行显示。
- **列表页**：批量操作栏（全选 / 星标 / 置顶 / 删除）改为可横向滚动；页面水平内边距小屏收紧为 12dp；笔记卡片内边距与最小高度小屏收紧，一屏容纳更多条目。
- **详情页**：正文水平内边距小屏收紧；预览态标题字号 28sp 收为 22sp；正文搜索栏按钮与内边距小屏收紧。
- **设置页 / 外观页**：水平内边距与分组间距小屏收紧；设置项副标题改为单行省略，不再撑高卡片。
- **底部输入栏**：小屏高度 56dp 收为 52dp、两侧内边距 16dp 收为 12dp。
- **收藏夹选择 / 排序对话框**：列表与操作项可内部滚动，收藏夹较多时按钮不会被顶出屏幕。

### 缺陷修复

- **修复 v2.12.0 引入的升级崩溃（严重）**：v2.12.0 的 6→7 迁移创建了三个数据库索引，但实体未同步声明索引，Room 升级校验（实体索引 vs 库内索引）不匹配会导致 `IllegalStateException` 直接崩溃——从 v2.11.1 及更早版本覆盖升级到 v2.12.0 / v2.13.0 的用户必然触发。现已在 `@Entity` 声明同名索引（idx_notes_folderId / idx_notes_isPinned / idx_folders_sortOrder），数据库升至版本 8 并新增 7→8 迁移（IF NOT EXISTS 幂等补齐）：v6 升级 6→7 已建过则空转，v7 全新安装库（无索引）由本条补齐，全新安装由建表语句直接创建。**已发布版本受影响用户需升级到本版本修复。**
- **空状态搜索闪烁**：空列表时每敲一个搜索字符，空状态淡入动画都会重播一次；改为仅在「无笔记 / 无匹配」两种状态切换时重播。
- **详情页首帧多余计算**：正文搜索的展示文本此前随文档 eager 计算，不搜索的详情页首帧也要全量做行内解析（长文首帧卡顿）；改为 lazy 包裹，空搜索词完全不触达。
- **搜索摘要极端空白边界**：正文以超过 256 字符的连续空白开头时，标题命中的摘要窗口 trim 后为空、卡片摘要区域空白；现回退到全量归一化保证摘要非空，正文为空时显示「标题匹配」。

### 兼容性

- 数据库由版本 7 升至 8（仅索引，自动迁移）；本地 ZIP / TXT 备份与 WebDAV 远端格式与 v2.13.0 完全一致，覆盖安装无需额外操作。
- 普通手机（窗口宽度 ≥ 320dp）的所有布局与交互与 v2.13.0 一致；仅小屏走紧凑布局。
- 所有既有行为（自动保存队列、返回策略、空草稿清理、表格预览、搜索、收藏夹操作、动效规范）不变。

## v2.13.0 — 2026-10-13

本版本统一并新增轻量动效，同时优化冷启动路径。动画全部收敛为 80–140ms 的短时长 alpha/scale 绘制层变换（无回弹、无布局动画、无共享元素），保证跟手不拖沓；冷启动将偏好文件的磁盘读取移出主线程，并让启动窗口背景与应用首帧同色，消除白闪。属于 SemVer Minor 修订：向后兼容的体验增强，无新功能入口；数据库与备份格式仍为 v2.12.0 的版本 7，无任何变化。

### 动效

- **全局动效规范**：新增 `MotionTokens`（微反馈 80ms / 状态指示 100ms / 页面与主题过渡 140ms，统一 FastOutSlowIn 缓动、无回弹），所有动画时长集中管理，新增契约测试防止回退到长动画。
- **主题切换**：深浅色渐变由 240ms 缩短为 140ms。
- **专注阅读**：顶栏淡入淡出由 160ms 缩短为 140ms。
- **保存指示**：右上角「✓ 已保存」新增 100ms 缩放入场（0.85→1.0）与 80ms 淡出，保存成功反馈更明确。
- **详情页进入**：打开笔记时整页 140ms 淡入；使用 graphicsLayer alpha 实现，只触发重绘、不触发重组与重新测量，离开时无退场成本。
- **列表就位**：星标 / 置顶 / 删除 / 排序导致列表顺序变化时，卡片平滑滑动到新位置（spring 阻尼比 1.0 无回弹，Medium 刚度快速收敛）。
- **空状态**：「从一条笔记开始」等空状态出现时 140ms 淡入。
- **明确不做**（保持轻量）：不使用触发重新测量的布局动画（expand/shrink）、不做页面交叉淡入与共享元素、不加弹跳曲线；抽屉、对话框、下拉菜单继续沿用 Material 3 自带动效。

### 冷启动

- **偏好读取移出主线程**：Application.onCreate 在后台线程预热全部 SharedPreferences 文件（外观、字体、收藏夹选择、排序、WebDAV 配置、阅读位置），主线程首帧访问时直接命中内存缓存。
- **启动窗口同色**：启动窗口背景由默认白色改为与应用背景同色的 #F6F3F1（深色主题为 #1A181B，API 29+ 系统深色自动生效），消除冷启动白闪。
- Room 数据库维持懒构建（构建不打开连接，首次查询时才打开），ViewModel 组装本就在后台线程执行，均保持不变。

### 兼容性

- 数据库仍为版本 7、备份与 WebDAV 格式与 v2.12.0 完全一致，从任意旧版本覆盖安装无需迁移。
- 所有既有交互行为（自动保存队列、返回策略、表格预览、搜索、收藏夹操作）不变。

## v2.12.0 — 2026-10-12

本版本为纯性能优化：不新增任何功能入口、不改变交互与数据结构语义。搜索输入、列表滚动与详情页正文搜索的重复计算被消除，列表查询新增数据库索引。属于 SemVer Minor 修订：向后兼容、用户可感知的流畅度提升，非缺陷修复。数据库升级到版本 7（仅新增索引，自动迁移，无列与数据变更），备份与 WebDAV 格式与 v2.11.3 完全一致。

### 性能

- **搜索关键词只解析一次**：列表页按查询串解析一次关键词，全部笔记卡片共享同一份结果；此前每敲一个字符都会对每张可见卡片重复执行一次 split。
- **搜索摘要窗口化**：标题命中的正文摘要只取样正文开头 256 字符做空白归一化，不再对整篇正文执行一次全量替换；长笔记（数千字）在搜索输入时的单次开销从 O(正文长度) 降为 O(256)。
- **预编译热点正则**：搜索拆分、空白归一化、导出文件名清洗等正则全部提为预编译常量，消除每次调用的重复编译开销。
- **详情页搜索展示文本缓存**：正文搜索的命中区间此前按搜索词重新对全文档做行内解析；现在展示文本按文档缓存，搜索词每次变化只执行 indexOf 匹配。
- **数据库查询索引**：notes 表新增 `folderId` 与 `isPinned` 索引、folders 表新增 `(sortOrder, createdAt)` 联合索引；收藏夹筛选、星标筛选与收藏夹排序从全表扫描走索引。

### 兼容性

- 数据库由版本 6 升级到版本 7：`MIGRATION_6_7` 仅执行三条 `CREATE INDEX IF NOT EXISTS`，无新增列、无表结构变更、不动任何数据；从 v2.11.3 或更早版本覆盖安装均自动迁移。
- 备份格式、WebDAV 同步格式与 v2.11.3 完全一致，旧备份文件可正常导入。
- 所有既有交互（自动保存队列、返回策略、表格预览、收藏夹长按菜单等）行为不变。

## v2.11.3 — 2026-10-12

本版本修复笔记列表预览对 Markdown 表格展示不完整的问题：表格的管道符与分隔行此前会以源码字面形式混进摘要，导致列表卡片里出现「｜游戏｜平台｜…｜|------|------|」这类难读内容。属于 SemVer Patch 修订：仅修正预览转换遗漏的语法，不新增能力，数据库与备份格式与 v2.11.2 完全一致。

### 修复

- **列表预览正确转换表格行**：`| 游戏 | 平台 | 实测状态 |` 这类表格行在摘要中读作「游戏 平台 实测状态」，不再散落半角竖线。
- **表格分隔行整行剔除**：`| --- | --- |`、`|---|---|`、`| :--- | ---: |`、`|-|-|` 等分隔行只是语法标记，不再出现在摘要里。
- **兼容全角竖线**：中文输入法打出的全角竖线（｜）表格行按同样的方式拆分，半角/全角混用也能得到干净摘要。
- **字面转义竖线保留**：单元格内的 `\|` 转义竖线仍作为竖线本身显示（如 `A \| B` → `A | B`），不会被误当分隔符。
- 表格单元格内的 Markdown 行内语法（粗体、斜体、删除线、行内代码、`[链接](url)`）继续沿用原有转换规则，展示为纯文字。
- 详情页的表格渲染本就完整（真实表格 + 对齐 + 复制按钮），本版本不改动详情页任何行为。

### 兼容性

- 数据库结构、备份格式与 v2.11.2 完全一致（数据库仍为版本 6）：从 v2.11.2 直接覆盖安装，无需任何迁移。
- 非 Markdown 笔记、纯文本笔记的列表预览行为不变；不含竖线的普通文本行不做任何改写。

## v2.11.2 — 2026-10-06

本版本修复新建笔记未输入任何内容就返回时，列表仍会出现一条「未命名笔记」空记录的问题。属于 SemVer Patch 修订：仅修正缺陷行为，不新增能力，数据库与备份格式与 v2.11.1 完全一致。

### 修复

- **空草稿不再产生空笔记**：新建笔记后未输入任何有效内容（标题与正文均为空或纯空白）就返回时，不再向数据库写入记录，列表保持干净。
- **输入后又清空的草稿同样不留空记录**：若草稿曾写入过数据库（输入过内容），返回时检测到标题与正文均为空，会自动删除这条空记录，列表不会残留「未命名笔记」。
- 输入了任意有效字符（标题或正文其一非空）的新建笔记，行为与 v2.11.1 完全一致：返回前仍经由原有单一保存队列写入一次。

### 兼容性

- 数据库结构、备份格式与 v2.11.1 完全一致（数据库仍为版本 6）：从 v2.11.1 直接覆盖安装，无需任何迁移。
- 已有笔记的编辑、自动保存与返回交互不受影响；本修复仅作用于「新建草稿」的离开策略。

## v2.11.1 — 2026-10-06

本版本按使用反馈收敛收藏夹排序方式：移除「收藏夹按最近使用置顶」开关，收藏夹列表恢复为固定的手动基准顺序；调整顺序统一通过长按菜单的「排序」完成。设置页仅保留「笔记按最近打开置顶」开关，行为不变。属于 SemVer Patch 修订：收藏夹排序能力经长按菜单完整保留，仅移除一个冗余开关及其自动排序行为，数据库与备份格式与 v2.11.0 完全一致。

### 调整

- 移除设置页「收藏夹按最近使用置顶」开关：收藏夹列表固定按手动基准顺序（sortOrder 升序）显示，最近点击不会打乱顺序；星标入口固定在最前。
- 需要调整收藏夹顺序时，长按收藏夹 → 「排序」，提供「↑ 上移一位 / ↓ 下移一位 / ⇧ 移到最前」，改动立即生效，无需重启。
- 设置页「列表排序」分组仅保留「笔记按最近打开置顶」开关（默认关闭）：开启后最近点开过的笔记自动浮到列表最前，其余按最近修改排列，置顶（顶置）笔记始终最前；与 v2.11.0 行为一致。

### 保护不变

- 星标入口与默认收藏夹依旧不可删除：长按菜单对默认收藏夹不显示「删除」项（星标入口不支持长按），数据层同样拒绝删除请求；重命名与手动排序对默认收藏夹仍然可用。

### 兼容性

- 数据库结构、备份格式与 v2.11.0 完全一致（数据库仍为版本 6）：从 v2.11.0 直接覆盖安装，无需任何迁移；从 v2.10.1 或更早版本升级会自动执行 v2.11.0 引入的数据库升级（版本 5 → 6，notes/folders 表新增 `lastOpenedAt` 字段）。
- folders 表的 `lastOpenedAt` 字段保留但暂不参与排序，旧备份文件可正常导入。
- 详情页正文搜索（v2.10.0）、顶部全局搜索入口与所有既有交互不受影响。

## v2.11.0 — 2026-10-06

本版本为列表与收藏夹带来向后兼容的新能力：设置页新增「笔记按最近打开置顶」与「收藏夹按最近使用置顶」两个开关（关闭时保持原有默认排序），抽屉收藏夹支持长按呼出「重命名 / 排序 / 删除」操作菜单，并移除收藏夹行内删除按钮。属于 SemVer Minor 升级：新增数据字段（旧数据可读，自动迁移）、新增界面功能。

### 新功能

- 设置页新增「列表排序」分组，提供两个开关（均默认关闭，关闭时与原有排序一致）：
  - **笔记按最近打开置顶**：开启后，最近点开过的笔记自动浮到列表最前，其余笔记按最近修改排列在其后；置顶（顶置）笔记始终最前。
  - **收藏夹按最近使用置顶**：开启后，最近点开的收藏夹在抽屉中置顶。
- 收藏夹支持**长按呼出操作菜单**（星标入口不支持长按）：**重命名**、**排序**、**删除** 三个选项；菜单对默认收藏夹隐藏「删除」项。
- **重命名收藏夹**：对话框与新建收藏夹同风格，保存后立即生效。
- **手动排序收藏夹**：排序对话框实时显示「当前位置：第 N 个 / 共 M 个」，提供「↑ 上移一位 / ↓ 下移一位 / ⇧ 移到最前」，点击即时生效，无需重启。
- 收藏夹行内原来的「删除」按钮已移除，删除操作统一收进长按菜单，抽屉更简洁。

### 删除保护

- **星标入口与默认收藏夹不可删除**：界面不提供删除入口（星标入口不支持长按、菜单对默认收藏夹隐藏删除项），数据层同样拒绝删除请求，双重保护避免误删。

### 兼容性

- 数据库自动升级（版本 5 → 6）：notes 与 folders 表各新增 `lastOpenedAt` 字段（旧数据默认 0，即「从未打开」，无需回填），升级直接覆盖安装即可。
- 备份格式不变：Markdown ZIP / TXT 明文备份的编码与解析完全兼容旧版本。
- 详情页正文搜索（v2.10.0）、顶部全局搜索入口与所有既有交互不受影响。

## v2.10.1 — 2026-10-05

本版本按反馈精简侧栏：移除抽屉「我的收藏夹」标题右侧的 ⌕ 全局搜索入口。全局搜索能力本身保留，仍可随时通过列表页顶栏的 🔍 搜索开关使用（搜索范围依旧面向全部笔记，不受当前收藏夹限制）。属于向后兼容的界面小幅调整（SemVer Patch），不涉及数据与功能删除。

### 调整

- 移除侧栏抽屉头部（「我的收藏夹 / 安笺 · 离线笔记」右侧）的 ⌕ 全局搜索按钮；抽屉头部回归纯收藏夹导航，布局更简洁。
- 顶部搜索行为保持不变：点击顶栏 🔍 依旧进入全局搜索（页面标题显示「全局搜索」，列表统计显示「全局匹配 N 条」），关闭搜索后自动回到之前的收藏夹。
- 详情页正文搜索（v2.10.0 新增）不受影响，入口与交互完全一致。

### 兼容性

- 不修改数据库、备份格式、笔记数据与搜索能力；仅删除一个冗余界面入口。升级无需数据迁移，直接覆盖安装即可。
- `NotesViewModel.openGlobalSearch / closeGlobalSearch` 保留供顶栏搜索使用；仅 `NotesListPage` 移除只为该按钮服务的私有参数 `onOpenGlobalSearch`。

## v2.10.0 — 2026-10-05

本版本为笔记详情页新增「正文搜索」：阅读长笔记时可以快速定位关键词，并直接跳到命中位置。属于向后兼容的新功能（SemVer Minor），不改变任何既有数据、交互与排版。

### 新功能

- 详情页顶栏新增 🔍 搜索入口（仅预览模式显示），点开后搜索栏自动获得焦点，可直接输入。
- 搜索范围为笔记正文，大小写不敏感；Markdown 笔记按渲染后的显示文本匹配，语法标记（如 `**`、`#`）不参与匹配，命中的就是看到的内容。
- 全部命中实时高亮（浅黄底），当前命中使用更醒目的橙色强调；深色模式自动切换为暗黄/琥珀配色。
- 搜索栏实时显示「当前/总数」，无命中时显示「无结果」；↑/↓ 按钮或键盘搜索键在所有命中间循环跳转，页面自动滚动到当前命中的所在行。
- Markdown 笔记的标题、正文、引用、列表、代码块、表格单元格均可命中并滚动定位；纯文本（TXT）笔记同样支持搜索、高亮与跳转。
- 再次点击 🔍 或 ✕ 关闭搜索并清空关键字；进入编辑后搜索栏自动隐藏，返回预览时恢复并按最新内容重新计算命中。

### 兼容性

- 不修改数据库、备份格式与 Markdown 解析行为；`MarkdownPreview` 新增参数均带默认值，既有调用与单元测试不受影响。
- 新增纯逻辑匹配函数 `findSearchMatchRanges` 与索引计算 `computeMarkdownSearchIndex`，配套单元测试 `NoteSearchSupportTest`。
- 升级无需数据迁移，直接覆盖安装即可。

## v2.7.0 — 2026-10-03

本版本 focus 在一件事：把 Markdown 预览页的排版彻底重做，向现代阅读器风格看齐——更大的字号、更松弛的行距、更清晰的层级与材质区分。解析逻辑、编辑器、数据存储均未改动，旧笔记的显示内容不受影响，双击回编辑、文本选择、链接点击等交互全部保留。

### 预览排版

- 正文由 15sp/24sp 提升为 **16sp / 1.75 倍行高（28sp）**，段落间距 8dp → 12dp，长文阅读不再压迫。
- 标题层级重排：H1 24sp Bold、H2 21sp Bold、H3 18sp SemiBold，H4–H6 依次收敛；标题上间距随层级递减，滚动阅读中章节自然“浮起”，不再与正文挤作一团。
- 行内 `**加粗**` 升级为 SemiBold 真字重（加载内置 Noto Sans SC SemiBold 字体文件，而非系统合成粗体），`***粗斜体***` 为 Bold + Italic，强调效果在所有 ROM 上表现一致。

### 区块样式

- 引用块：由“一条细线 + 缩进”升级为**浅灰圆角卡片**（12dp 圆角），版本信息、补充说明一类内容更醒目、更好扫读。
- 行内代码：改为**圆角灰色代码片**（4dp 圆角胶囊背景）；跨行代码会按行拆分绘制，不再出现一整块直角色斑。
- 代码块：升级为浅灰圆角卡片，保留语言标签与横向滚动。
- 表格：升级为**灰色表头 + 圆角卡片**样式，行间细分隔线；单元格文字 13sp、内边距加大，列宽上限放宽至 264dp，宽表横向滚动查看。
- 分隔线上下增加留白，与段落节奏一致。

### 其他

- 纯文本（TXT）笔记预览字号同步提升为 16sp/28sp，与 Markdown 预览保持一致。
- 笔记详情页标题调整为 25sp Bold，与加大后的正文层级更协调。
- 深色模式同步适配：卡片底色与代码片颜色均取自主题色板，深浅色下均可清晰阅读。

### 兼容性

- 不修改数据库结构、备份格式与 Markdown 解析器；相关单元测试接口保持不变。
- 升级无需任何数据迁移，直接覆盖安装即可。
