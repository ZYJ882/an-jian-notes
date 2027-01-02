# 安笺（AnJian Notes）

**安笺**是一款使用 Kotlin、Jetpack Compose 与 Room 构建的安卓原生离线笔记应用。笔记数据保存在设备本地；网络权限仅用于用户主动配置的 WebDAV 增量备份，不依赖账户登录或云端同步服务。

## 主要功能

| 功能 | 说明 |
|---|---|
| 笔记编辑 | 支持标题、正文、星标、收藏夹与纯文本/Markdown 格式。已有笔记默认以预览方式打开，可双击内容或使用编辑按钮进入编辑状态。 |
| 专注阅读 | 隐藏顶栏与搜索栏、只留正文；进入后底部短暂提示「轻点正文退出专注阅读」，轻点正文或系统返回均可退出，避免出现「找不到出口」的死胡同。 |
| 自动保存 | 每次编辑都会标记为待保存；停止输入约 700ms 后自动写入。新建笔记首次编辑立即创建草稿，返回前会等待最后一次写入完成。 |
| 两级返回 | 编辑状态第一次返回会保存并停留在同一篇笔记的预览页；预览状态再次返回才回到笔记列表。页面返回、物理返回键、三键导航和系统手势使用同一返回逻辑。 |
| 本地数据 | 使用 Room/SQLite 保存笔记和收藏夹；首次运行自动创建“默认收藏夹”。 |
| Markdown | 自动识别常见 Markdown 语法，也可手动切换格式；预览支持标题、强调、列表、引用、代码、分隔线、链接和表格。 |
| 文本格式 | 标题支持 ATX（`#`，尾部闭合 `#` 自动去除）与 Setext（`===` / `---`）；引用支持嵌套（`>>`）逐级缩进、左侧主题色引用条与 `>` 空行分段；无序列表支持任务清单 `- [ ]` / `- [x]`（只读复选框）；行内支持 `==高亮==`、`<u>下划线</u>`、`<https://…>` 自动链接与图片 `![alt](url)`（独占一行显示为「图片链接卡片」，离线不加载网络图片，点击用浏览器打开）；有序列表序号宽度随位数自适应。 |
| 内联 SVG | `![描述](data:image/svg+xml,...)`（base64 与 UTF-8 百分号编码）或直接粘贴的 `<svg>…</svg>` 原文块在预览中离线渲染为位图（AndroidSVG 1.4，Apache-2.0，纯静态渲染、不执行 SVG 内嵌脚本）；支持 SVG `<style>` 里的 CSS 变量（`--x` / `var()`，含 fallback 与嵌套；SVG 内未定义的宿主主题变量如 `--card` / `--foreground` / `--border` / `--viz-series-N` 按变量名语义套用内置深浅色主题）、`@media (prefers-color-scheme)`（跟随应用深浅色）、现代 `rgb()/hsl()` 斜杠语法、只引用颜色类名（`c-blue` / `c-teal` 等）而未写定义的图示；渲染前会做 AndroidSVG CSS 兼容预处理（移除不支持的 at-rule / 伪类、展开变量、颜色归一与语义兜底，避免整图变黑或整图同色）；单边位图 ≤ 2048px、原文 ≤ 512KB、含 `<script` 拒绝；渲染结果 LRU 缓存；渲染失败回退提示文本；列表摘要只显示 alt；纯文本笔记含自包含 SVG 时自动按 Markdown 预览。 |
| 内嵌图片 | 支持位图 data URI（PNG / JPEG / WebP / GIF / BMP，base64 或百分号编码）与 HTML `<img src="…">` 独占一行渲染：`![alt](data:image/png;…)`、`<img src="data:image/jpeg;…" alt="…">`；`<img src="https://…">` 仍显示为图片链接卡片。解析层做 MIME 白名单、编码后 8MB / 二进制 6MB 上限与文件头魔数校验（以魔数为准，不接受任意二进制）；UI 层 `BitmapFactory` 按 2 的幂降采样（单边 ≤ 2048px）并做 LRU 缓存；GIF / 动画 WebP 在 Android 9+ 用 `AnimatedImageDrawable` 循环播放（失败回退首帧）；展示支持 HTML `width` / `height` 属性（dp，百分比忽略）：宽图铺满、小图原尺寸、超高图按屏高 70% 收窄；图注取 Markdown title `![alt](url "标题")` 或 HTML `title`（空则回退 alt，居中两行省略）；点击图片（SVG 与位图）进入全屏查看：Fit 基准下的精确边界钳制、双指缩放 1×–6× + 拖动平移、双击以点击点为锚点 1×↔2.5×（220ms 过渡）；行内 data 图片与行内 `<img>` 标签只显示 alt（http 图片可点击）；列表摘要线性化为 alt；纯文本笔记含内嵌位图或 `<img>` 标签时自动按 Markdown 预览。 |
| 数学公式 | 识别 `$…$` / `\(…\)` 行内公式与 `$$…$$` / `\[…\]` / ```` ```math ```` 围栏独立公式；独立公式按 TeX 盒模型离线排版（分式上下堆叠、根式与根指数、上下标、求和/积分上下限、矩阵与分段函数、自适应定界符、重音与上下划线、\text 中文），行内公式线性化为 Unicode 数学文本（`a/b`、`√x`、`x²`、`∑ᵢ₌₁ⁿ`），单个 `$` 收紧边界避免把价格写法当公式。全部离线、无第三方渲染库。 |
| 搜索与收藏夹 | 支持按标题和正文搜索，可创建、切换、移动和删除自定义收藏夹。删除时笔记会安全迁回默认收藏夹；默认收藏夹与“星标笔记”系统入口受保护。星标不会改变笔记原有收藏夹归属。 |
| 列表多选 | 长按任意笔记可进入多选模式；随后可点击增减选择，并批量加入星标或批量删除。 |
| 导入与导出 | 支持 TXT、Markdown、剪切板导入；支持 JSON、TXT 与 Markdown ZIP 本地备份和恢复。 |
| WebDAV | 支持 HTTPS WebDAV 增量备份，笔记以可直接阅读的 Markdown 文件保存，并附带 JSON 元数据。 |
| 外观主题 | 提供浅色、深色与跟随系统三种模式，切换后即时生效。 |
| 窗口尺寸适配 | 按当前窗口尺寸分类切换布局（Material3 断点 + 手表专用档）：Watch（< 320dp）手表/分屏小窗最紧凑策略，Compact（320–599dp）手机竖屏布局不变，Medium（600–839dp）横屏/折叠屏内边距放宽且内容限宽居中，Expanded（≥ 840dp，平板）在 Medium 策略基础上追加「列表-详情」双栏。控件尺寸一律 dp、文字一律 sp，禁止 px 写死与全局缩放（有源码守护测试）。 |

## 源码结构

| 路径 | 职责 |
|---|---|
| `app/src/main/java/com/example/anjiannotes/MainActivity.kt` | Activity 入口、应用外壳（NotesApp 导航与对话框编排）、窗口尺寸类状态与双栏保存协议（离开意图与令牌）。 |
| `app/src/main/java/com/example/anjiannotes/NoteListPage.kt` | 列表页（单栏/双栏共用主体）、笔记卡片、列表空态与双栏详情空态。 |
| `app/src/main/java/com/example/anjiannotes/NoteDetailPage.kt` | 详情页与自动保存状态机（防抖、最终保存、预览/编辑切换）。 |
| `app/src/main/java/com/example/anjiannotes/SettingsPages.kt` | 设置页、外观页、WebDAV 与备份对话框、底部快速输入栏。 |
| `app/src/main/java/com/example/anjiannotes/FolderDialogs.kt` | 收藏夹相关对话框与抽屉项。 |
| `app/src/main/java/com/example/anjiannotes/Dialogs.kt` | 通用确认对话框。 |
| `app/src/main/java/com/example/anjiannotes/NotesViewModel.kt` | 笔记、搜索、收藏夹、备份与 WebDAV 的界面业务逻辑。 |
| `app/src/main/java/com/example/anjiannotes/data/NoteData.kt` | Room 实体、DAO、数据库迁移与仓库。 |
| `app/src/main/java/com/example/anjiannotes/data/BackupSupport.kt` | JSON、TXT 与 Markdown ZIP 的备份编解码。 |
| `app/src/main/java/com/example/anjiannotes/data/WebDavSupport.kt` | WebDAV 配置存储、加密与增量上传。 |
| `app/src/main/java/com/example/anjiannotes/ui/` | Markdown 渲染、文本导入及格式识别；`MarkdownTextSupport.kt` 为文本格式识别的纯函数（任务清单、Setext、闭合 `#`、高亮 / 下划线 / 自动链接、图片行、摘要清洗）。 |
| `app/src/main/java/com/example/anjiannotes/ui/SvgSupport.kt` | 内联 SVG 的识别、data URI 解码、安全校验与摘要清洗（纯函数）；位图渲染与 LRU 缓存在 `Markdown.kt` 的 UI 层，渲染依赖 AndroidSVG 1.4。 |
| `app/src/main/java/com/example/anjiannotes/ui/ImageDataSupport.kt` | 内嵌位图（PNG / JPEG / WebP / GIF / BMP data URI）与 HTML `<img>` 标签的识别、解码校验（MIME 白名单、大小上限、魔数）、title / 尺寸属性解析、摘要线性化与自动识别（纯函数）；`BitmapFactory` / `AnimatedImageDrawable` 解码与 LRU 缓存在 `Markdown.kt`。 |
| `app/src/main/java/com/example/anjiannotes/ui/ImageZoomMath.kt` | 全屏图片查看的缩放 / 平移几何（纯函数）：Fit 基准可拖范围 `zoomPanLimit`、边界钳制 `clampZoomOffset`、锚点缩放 `focalZoomOffset` 与 transformable 增量近似 `panZoomOffset`。 |
| `app/src/main/java/com/example/anjiannotes/ui/SvgCssSupport.kt` | AndroidSVG 的 CSS 兼容预处理（纯函数）：解析 / 移除 CSS 自定义属性并展开 `var()`、按应用主题取舍 `@media (prefers-color-scheme)`、丢弃不支持的 at-rule 与伪类、规范化 `rgb()/hsl()` 语法并为无法解析的颜色兜底。 |
| `app/src/main/java/com/example/anjiannotes/ui/math/` | 离线公式支持：定界符识别（`MathNotation`）、LaTeX 子集解析（`MathLatexParser` / `MathSymbols` / `MathModel`）、行内线性化（`MathLinearizer`）、纯 Kotlin 盒模型排版引擎（`MathLayout`）与 Compose 绘制（`MathFormula`）。 |
| `app/src/main/java/com/example/anjiannotes/ui/WindowSizeClass.kt` | 窗口尺寸分类（宽度四档 + 高度三档，Material3 断点）与响应式判定。 |
| `app/src/main/java/com/example/anjiannotes/ui/AdaptiveLayout.kt` | 分类驱动的布局分档（内边距、内容限宽、抽屉限宽、双栏开关与列表 pane 宽度）与对话框自适应组件。 |
| `app/src/main/java/com/example/anjiannotes/ui/theme/` | Material 3 主题、配色与外观偏好持久化。 |
| `app/src/test/` | 备份、Markdown、导入、数据模型、收藏夹排序（`FolderOrderTest`）、窗口尺寸分类、格式判定（`NoteFormatResolutionTest`）、批量选择收敛（`NoteListSelectionTest`）、公式解析 / 线性化 / 定界符识别 / 盒模型排版（`ui/math/` 三个测试类）、文本格式识别纯函数（`MarkdownTextSupportTest`）、内联 SVG（`SvgSupportTest`）、SVG 的 CSS 兼容预处理（`SvgCssSupportTest`）、内嵌位图与 `<img>` 标签（`ImageDataSupportTest`）、图片查看缩放几何（`ImageZoomMathTest`）与单位纪律守护的单元测试（共 28 个测试类 / 242 项）。 |

## 构建要求

项目使用 **JDK 17**、Android SDK Platform 35、Gradle 8.7、Android Gradle Plugin 8.6.1 和 Kotlin 2.0.21。仓库包含 Gradle Wrapper；首次构建会下载依赖。编译堆上限（`gradle.properties`）为 4GB，内存紧张的开发机可调低。

```bash
# 进入源码目录
cd android-notes

# 指向 JDK 17 与 Android SDK
export JAVA_HOME=/path/to/jdk-17
export ANDROID_HOME=/path/to/Android/Sdk
export PATH="$JAVA_HOME/bin:$PATH"

# 完整单元测试与调试构建
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Windows PowerShell：

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

调试 APK 默认输出至：

```text
app/build/outputs/apk/debug/app-debug.apk
```

## 验证建议

完成安装后，建议验证下列关键流程：

1. 新建笔记，输入文字后立即使用系统侧滑返回；应先进入预览页且正文完整。
2. 在预览页再次返回列表，重新打开笔记；正文应保持一致。
3. 连续输入多次后立即返回；最终内容应为最后一次输入结果。
4. 输入内容后删除为空白再返回；已编辑笔记应保存最终空白状态，不应保留旧内容。
5. 分别验证 Markdown ZIP、TXT 和 JSON 的备份恢复，以及 WebDAV 增量备份。
6. 适配验证：在开发者选项里强制设定最小宽度（或使用模拟器/折叠屏/平板）为 320dp 以下、600dp、840dp 三档，确认页面内边距、内容限宽与对话框形态随窗口切换；手机竖屏（360–412dp）应与日常使用完全一致。
7. 双栏验证（≥ 840dp）：左侧点选笔记右侧即时显示；在右侧输入后立即点选另一篇，切回前者内容应已保存；从双栏旋转/分屏到单栏再回来，正在读的笔记不丢编辑。

单元测试覆盖上述保存语义、备份编解码、窗口尺寸分类边界、双栏分档契约与单位纪律守护（`./gradlew test`，守护测试会扫描主源码，任何 px 写死、sp/dp 混用或全局缩放都会直接失败；双栏契约测试会逐 dp 校验分栏开关与宽度分类对齐、以及最窄平板下双栏不超窗）。

## 源码包说明

发布的源码压缩包不包含 Android SDK 路径、构建缓存、APK、IDE 文件或签名材料。解压后按上述步骤创建本机 `local.properties` 或设置 `ANDROID_HOME`，即可直接构建。

## 许可证

本仓库当前未附带单独的开源许可证文件。使用、分发或二次开发前，请由仓库所有者确定适用的授权条款。
