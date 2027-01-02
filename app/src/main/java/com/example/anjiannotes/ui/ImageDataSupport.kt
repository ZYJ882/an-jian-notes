package com.example.anjiannotes.ui

import java.util.Base64
import kotlin.math.roundToInt

/**
 * 内嵌位图图片（data URI：PNG / JPEG / WebP / GIF / BMP）与 HTML `<img>` 标签的支持层（纯 Kotlin，可 JVM 单测）。
 *
 * 与 [SvgSupport] 分工：SVG 走矢量渲染（AndroidSVG），这里只处理位图型 data URI：
 * - `![alt](data:image/png;base64,…)` 独占整行的图片语法；
 * - `<img src="data:image/jpeg;base64,…" alt="…">` 独占整行的 HTML 图片标签；
 * - `<img src="data:image/svg+xml,…">` 交给 SVG 渲染，`<img src="https://…">` 显示为图片链接卡片。
 *
 * 全部离线解码，不发起网络请求。校验在解析层完成（MIME 白名单、编码后 / 解码后大小上限、文件头魔数），
 * 位图解码（BitmapFactory）与 LRU 缓存在 Markdown.kt 的 UI 层。
 */
internal object ImageDataSupport {

    /** 支持的位图 MIME（声明值；实际以文件头魔数为准）。 */
    private val RasterMimeTypes = setOf("image/png", "image/jpeg", "image/jpg", "image/webp", "image/gif", "image/bmp", "image/x-ms-bmp")

    /** 位图 data URI 编码后长度上限（8 MB 文本 ≈ 6 MB 二进制）。 */
    const val MAX_RASTER_DATA_URI_LENGTH: Int = 8 * 1024 * 1024 + 256

    /** 单个位图的二进制上限（6 MB）；超出按普通文本展示。 */
    const val MAX_RASTER_BYTES: Int = 6 * 1024 * 1024

    /** 解码后位图的单边像素上限：超出时按 2 的幂降采样（BitmapFactory.inSampleSize）。 */
    const val MAX_RASTER_RENDER_SIDE: Int = 2048

    // alt、url 与可选的 title（"标题" / '标题'，常见写法 `![图注](url "说明")`）；url 不支持空格与括号
    private val MarkdownImageLinePattern = Regex("""^\s{0,3}!\[([^\]]*)]\(([^)\s]+)(?:\s+["']([^"']*)["'])?\)\s*$""")
    private val HtmlImageLinePattern = Regex("""^\s{0,3}<img\b([^>]*?)/?>\s*$""", RegexOption.IGNORE_CASE)
    private val HtmlAttributePattern = Regex(
        """([a-zA-Z_:][-a-zA-Z0-9_:.]*)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+))"""
    )

    /** 该行（原文）是否在语法上像独占一行的图片（Markdown `![…](…)` 或 `<img …>`），只做正则判断。 */
    fun looksLikeImageBlockLine(line: String): Boolean =
        MarkdownImageLinePattern.matches(line) || HtmlImageLinePattern.matches(line)

    /**
     * 解析结果。`title` 是 Markdown 图片的 title 或 HTML `title` 属性（用作图注优先文案，空则回退 alt）；
     * `widthDp` / `heightDp` 来自 HTML `width` / `height` 属性（按 CSS px 即 dp 处理，45% 等百分比忽略）。
     */
    sealed interface ParsedImage {
        data class Svg(
            val svg: String,
            val alt: String,
            val title: String = "",
            val widthDp: Int? = null,
            val heightDp: Int? = null
        ) : ParsedImage

        data class Raster(
            val mimeType: String,
            val bytes: ByteArray,
            val alt: String,
            val title: String = "",
            val widthDp: Int? = null,
            val heightDp: Int? = null
        ) : ParsedImage

        data class Remote(
            val alt: String,
            val url: String,
            val title: String = "",
            val widthDp: Int? = null,
            val heightDp: Int? = null
        ) : ParsedImage

        data object None : ParsedImage

        /** 是图片语法但校验失败（超限 / 编码损坏 / 不支持的格式）：调用方按普通文本展示原文。 */
        data class Invalid(val reason: String) : ParsedImage
    }

    /** GIF / WebP 可能是多帧动画：UI 层可在 API 28+ 用 AnimatedImageDrawable 播放，失败回退首帧位图。 */
    fun isAnimatedCandidate(mimeType: String?): Boolean = mimeType == "image/gif" || mimeType == "image/webp"

    /** 解析 HTML `width` / `height` 属性为 dp 值：接受 "200"、"200px"、"200.0"；百分比与非法值返回 null。 */
    fun parseDimension(raw: String?): Int? {
        var text = raw?.trim()?.lowercase() ?: return null
        if (text.endsWith("px")) text = text.removeSuffix("px").trim()
        if (text.isEmpty() || text.endsWith("%")) return null
        val value = text.toIntOrNull() ?: text.toFloatOrNull()?.roundToInt() ?: return null
        if (value <= 0) return null
        return value.coerceIn(16, 4096)
    }

    private sealed interface RasterUriResult {
        data class Success(val mimeType: String, val bytes: ByteArray) : RasterUriResult
        data class Invalid(val reason: String) : RasterUriResult
    }

    // —— 整行图片语法识别 ——

    /**
     * 识别独占一行的图片：Markdown 图片语法 `![alt](url)` 或 HTML `<img …>` 标签。
     * url / src 支持：`data:image/svg+xml`（→ Svg）、位图 data URI（→ Raster）、`http(s)://`（→ Remote）。
     * 不是图片行返回 [ParsedImage.None]；是图片但校验失败返回 [ParsedImage.Invalid]。
     */
    fun parseImageBlockLine(line: String): ParsedImage {
        MarkdownImageLinePattern.matchEntire(line)?.let { match ->
            return parseImageSource(match.groupValues[2], match.groupValues[1], match.groupValues[3])
        }
        HtmlImageLinePattern.matchEntire(line)?.let { match ->
            val attributes = parseHtmlAttributes(match.groupValues[1])
            val src = attributes["src"]?.trim().orEmpty()
            if (src.isEmpty()) return ParsedImage.None
            return parseImageSource(
                source = src,
                alt = attributes["alt"].orEmpty(),
                title = attributes["title"].orEmpty(),
                widthDp = parseDimension(attributes["width"]),
                heightDp = parseDimension(attributes["height"])
            )
        }
        return ParsedImage.None
    }

    private fun parseImageSource(
        source: String,
        alt: String,
        title: String,
        widthDp: Int? = null,
        heightDp: Int? = null
    ): ParsedImage {
        val lower = source.lowercase()
        return when {
            lower.startsWith("data:image/svg+xml") -> when (val result = SvgSupport.parseSvgImageUri(source, alt)) {
                is SvgParseResult.Success -> ParsedImage.Svg(result.svg, alt, title, widthDp, heightDp)
                is SvgParseResult.Invalid -> ParsedImage.Invalid(result.reason)
            }
            lower.startsWith("data:image/") -> when (val result = parseRasterDataUri(source)) {
                is RasterUriResult.Success -> ParsedImage.Raster(result.mimeType, result.bytes, alt, title, widthDp, heightDp)
                is RasterUriResult.Invalid -> ParsedImage.Invalid(result.reason)
            }
            lower.startsWith("http://") || lower.startsWith("https://") ->
                ParsedImage.Remote(alt, source, title, widthDp, heightDp)
            else -> ParsedImage.None
        }
    }

    /** 解析 HTML 标签属性（大小写不敏感，支持双引号 / 单引号 / 无引号值）。 */
    fun parseHtmlAttributes(raw: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        for (match in HtmlAttributePattern.findAll(raw)) {
            val name = match.groupValues[1].lowercase()
            val value = when {
                match.groups[2] != null -> match.groupValues[2]
                match.groups[3] != null -> match.groupValues[3]
                else -> match.groupValues[4]
            }
            result.putIfAbsent(name, value)
        }
        return result
    }

    // —— 位图 data URI 解析 ——

    private fun parseRasterDataUri(uri: String): RasterUriResult {
        if (!uri.startsWith("data:", ignoreCase = true)) return RasterUriResult.Invalid("不是 data URI")
        if (uri.length > MAX_RASTER_DATA_URI_LENGTH) return RasterUriResult.Invalid("图片 data URI 超出大小上限")
        val comma = uri.indexOf(',')
        if (comma < 0) return RasterUriResult.Invalid("data URI 缺少载荷分隔符")
        val header = uri.substring(0, comma).lowercase()
        if (!header.startsWith("data:image/")) return RasterUriResult.Invalid("不是图片 data URI")
        val mime = header.removePrefix("data:").substringBefore(';').trim()
        if (mime !in RasterMimeTypes) return RasterUriResult.Invalid("不支持的图片类型：$mime")
        val payload = uri.substring(comma + 1)
        val bytes: ByteArray = if (header.contains(";base64")) {
            val cleaned = payload.filterNot { it.isWhitespace() }
            // base64 膨胀约 4/3：解码前先按 2 倍上限准入，避免超长载荷先分配内存
            if (cleaned.length > MAX_RASTER_BYTES * 2) return RasterUriResult.Invalid("图片超出大小上限")
            try {
                Base64.getDecoder().decode(cleaned)
            } catch (_: IllegalArgumentException) {
                return RasterUriResult.Invalid("Base64 解码失败")
            }
        } else {
            decodePercentBytes(payload) ?: return RasterUriResult.Invalid("百分号编码不完整")
        }
        if (bytes.isEmpty()) return RasterUriResult.Invalid("图片内容为空")
        if (bytes.size > MAX_RASTER_BYTES) return RasterUriResult.Invalid("图片超出大小上限")
        // 以文件头魔数为准识别真实格式：声明 MIME 写错（如把 PNG 标成 jpeg）也能正常解码，
        // 不是 PNG / JPEG / WebP / GIF / BMP 的数据直接拒绝（不把任意二进制交给 BitmapFactory）。
        val detected = detectImageMime(bytes) ?: return RasterUriResult.Invalid("不是受支持的位图格式")
        return RasterUriResult.Success(detected, bytes)
    }

    /** 按文件头识别位图格式；不是受支持格式返回 null。 */
    internal fun detectImageMime(bytes: ByteArray): String? {
        fun byte(index: Int): Int = if (index in bytes.indices) bytes[index].toInt() and 0xFF else -1
        if (bytes.size >= 8 && byte(0) == 0x89 && byte(1) == 0x50 && byte(2) == 0x4E && byte(3) == 0x47 &&
            byte(4) == 0x0D && byte(5) == 0x0A && byte(6) == 0x1A && byte(7) == 0x0A
        ) return "image/png"
        if (bytes.size >= 3 && byte(0) == 0xFF && byte(1) == 0xD8 && byte(2) == 0xFF) return "image/jpeg"
        if (bytes.size >= 6 && byte(0) == 0x47 && byte(1) == 0x49 && byte(2) == 0x46 && byte(3) == 0x38 &&
            (byte(4) == 0x37 || byte(4) == 0x39) && byte(5) == 0x61
        ) return "image/gif"
        if (bytes.size >= 12 && byte(0) == 0x52 && byte(1) == 0x49 && byte(2) == 0x46 && byte(3) == 0x46 &&
            byte(8) == 0x57 && byte(9) == 0x45 && byte(10) == 0x42 && byte(11) == 0x50
        ) return "image/webp"
        if (bytes.size >= 2 && byte(0) == 0x42 && byte(1) == 0x4D) return "image/bmp"
        return null
    }

    /** 字节级百分号解码（data URI 的位图载荷可能不是合法 UTF-8，不能先解成 String）。 */
    internal fun decodePercentBytes(payload: String): ByteArray? {
        val output = java.io.ByteArrayOutputStream(payload.length)
        var index = 0
        while (index < payload.length) {
            val c = payload[index]
            when {
                c == '%' -> {
                    if (index + 2 >= payload.length) return null
                    val high = hexDigit(payload[index + 1])
                    val low = hexDigit(payload[index + 2])
                    if (high < 0 || low < 0) return null
                    output.write((high shl 4) or low)
                    index += 3
                }
                c.code in 0..127 -> {
                    output.write(c.code)
                    index++
                }
                else -> return null
            }
        }
        return output.toByteArray()
    }

    private fun hexDigit(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }

    // —— 辅助：是否包含内嵌位图 / 预览线性化 ——

    private val EmbeddedRasterPattern = Regex("""(?i)data:image/(?:png|jpe?g|webp|gif|bmp)[;,]""")
    private val AnyTagImagePattern = Regex("""(?i)<img\b""")
    private val AnyMarkdownImagePattern = Regex("""!\[[^\]]*]\(""")

    /** 文本里是否有可渲染的内嵌位图（`![…](data:image/png…)` 或 `<img src="data:image/…">`）。 */
    fun containsEmbeddedRasterImage(text: String): Boolean {
        if (!EmbeddedRasterPattern.containsMatchIn(text)) return false
        return AnyTagImagePattern.containsMatchIn(text) || AnyMarkdownImagePattern.containsMatchIn(text)
    }

    private val HtmlImageBlockLinePattern = Regex("""(?im)^\s{0,3}<img\b[^>]*>""")

    /** 文本里是否有独占一行的 HTML `<img …>` 标签（含 data URI 或 http(s) 图片）。 */
    fun containsHtmlImageTag(text: String): Boolean = HtmlImageBlockLinePattern.containsMatchIn(text)

    private val DataImageLinePattern = Regex("""^\s{0,3}!\[([^\]]*)]\((data:image/[^)]*)\)\s*$""")

    /**
     * 列表摘要 / 纯文本导出：把整行的图片 data URI（Markdown 语法与 `<img>` 标签）替换成 alt 文字
     * （空 alt 显示「图片」），避免摘要里露出长串 base64。SVG 与位图都处理。
     */
    fun linearizeDataImageLinesForPreview(text: String): String {
        if (!text.contains("data:image/", ignoreCase = true)) return text
        return text.lineSequence().joinToString("\n") { line ->
            DataImageLinePattern.matchEntire(line)?.let { match ->
                return@joinToString match.groupValues[1].ifBlank { "图片" }
            }
            val parsed = parseImageBlockLine(line)
            when (parsed) {
                is ParsedImage.Svg, is ParsedImage.Raster -> parsedAlt(parsed).ifBlank { "图片" }
                else -> line
            }
        }
    }

    private fun parsedAlt(image: ParsedImage): String = when (image) {
        is ParsedImage.Svg -> image.alt
        is ParsedImage.Raster -> image.alt
        is ParsedImage.Remote -> image.alt
        else -> ""
    }
}
