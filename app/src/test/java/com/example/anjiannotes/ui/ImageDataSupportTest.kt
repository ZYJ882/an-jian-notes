package com.example.anjiannotes.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * 内嵌位图（PNG / JPEG / WebP / GIF / BMP data URI）与 HTML `<img>` 标签支持层的纯函数契约（v2.27.0）：
 * data URI 解析与校验（MIME 白名单、大小上限、魔数识别）、整行图片语法识别、属性解析、
 * 摘要线性化与自动识别。BitmapFactory 解码在 UI 层，不在 JVM 单测内。
 */
class ImageDataSupportTest {

    private val pngBytes: ByteArray = Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
    )
    private val pngBase64: String = Base64.getEncoder().encodeToString(pngBytes)
    private val jpegHeader: ByteArray = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10)
    private val jpegBase64: String = Base64.getEncoder().encodeToString(jpegHeader)

    private fun percentEncode(bytes: ByteArray): String = buildString {
        for (b in bytes) append("%%%02X".format(b.toInt() and 0xFF))
    }

    private fun success(parsed: ImageDataSupport.ParsedImage): ImageDataSupport.ParsedImage.Raster =
        parsed as ImageDataSupport.ParsedImage.Raster

    // ---------- data URI 解析 ----------

    @Test
    fun pngBase64DataUri_decodesBytesAndDetectsMime() {
        val parsed = ImageDataSupport.parseImageBlockLine("![图示](data:image/png;base64,$pngBase64)")
        val raster = success(parsed)
        assertEquals("image/png", raster.mimeType)
        assertEquals("图示", raster.alt)
        assertTrue(raster.bytes.contentEquals(pngBytes))
    }

    @Test
    fun percentEncodedRasterDataUri_decodesBinaryBytes() {
        val uri = "data:image/png," + percentEncode(pngBytes)
        val raster = success(ImageDataSupport.parseImageBlockLine("![]($uri)"))
        assertEquals("image/png", raster.mimeType)
        assertTrue(raster.bytes.contentEquals(pngBytes))
    }

    @Test
    fun declaredMimeIsCorrectedByMagicBytes() {
        // 声明成 jpeg 实际是 png：以文件头为准仍能正常渲染
        val raster = success(ImageDataSupport.parseImageBlockLine("![x](data:image/jpeg;base64,$pngBase64)"))
        assertEquals("image/png", raster.mimeType)
    }

    @Test
    fun invalidPayloads_areRejected() {
        assertTrue(ImageDataSupport.parseImageBlockLine("![x](data:image/png;base64,@@@)") is ImageDataSupport.ParsedImage.Invalid)
        assertTrue(ImageDataSupport.parseImageBlockLine("![x](data:image/tiff;base64,$pngBase64)") is ImageDataSupport.ParsedImage.Invalid)
        // SVG data URI 走 SvgSupport 校验：内容不是合法 SVG → Invalid（不会落到位图解码）
        assertTrue(ImageDataSupport.parseImageBlockLine("![x](data:image/svg+xml;base64,AAAA)") is ImageDataSupport.ParsedImage.Invalid)
        assertTrue(ImageDataSupport.parseImageBlockLine("![x](data:image/png;base64,AAAA)") is ImageDataSupport.ParsedImage.Invalid)
        // 纯文本 / 相对路径不是图片行
        assertTrue(ImageDataSupport.parseImageBlockLine("![x](photo.png)") is ImageDataSupport.ParsedImage.None)
        assertTrue(ImageDataSupport.parseImageBlockLine("普通文本") is ImageDataSupport.ParsedImage.None)
    }

    @Test
    fun oversizedRasterUri_isRejectedBeforeDecoding() {
        val huge = "data:image/png;base64," + "A".repeat(ImageDataSupport.MAX_RASTER_DATA_URI_LENGTH + 16)
        val parsed = ImageDataSupport.parseImageBlockLine("![x]($huge)")
        assertTrue(parsed is ImageDataSupport.ParsedImage.Invalid)
    }

    @Test
    fun magicBytes_recognizeAllSupportedFormats() {
        assertEquals("image/png", ImageDataSupport.detectImageMime(pngBytes))
        assertEquals("image/jpeg", ImageDataSupport.detectImageMime(jpegHeader))
        assertEquals("image/gif", ImageDataSupport.detectImageMime("GIF89a".toByteArray()))
        assertEquals("image/webp", ImageDataSupport.detectImageMime("RIFF\u0000\u0000\u0000\u0000WEBP".toByteArray()))
        assertEquals("image/bmp", ImageDataSupport.detectImageMime("BM....".toByteArray()))
        assertNull(ImageDataSupport.detectImageMime("not an image".toByteArray()))
        assertNull(ImageDataSupport.detectImageMime(ByteArray(0)))
    }

    // ---------- HTML <img> 标签 ----------

    @Test
    fun htmlImgTag_withDataSources_isRecognized() {
        val raster = success(ImageDataSupport.parseImageBlockLine("<img src=\"data:image/png;base64,$pngBase64\" alt=\"架构图\">"))
        assertEquals("架构图", raster.alt)
        assertEquals("image/png", raster.mimeType)

        val singleQuoted = success(
            ImageDataSupport.parseImageBlockLine("<IMG SRC='data:image/jpeg;base64,$jpegBase64' ALT=照片 />")
        )
        assertEquals("image/jpeg", singleQuoted.mimeType)
        assertEquals("照片", singleQuoted.alt)

        val remote = ImageDataSupport.parseImageBlockLine("<img src=\"https://example.com/a.png\" alt=\"远程\">")
        assertTrue(remote is ImageDataSupport.ParsedImage.Remote)
        assertEquals("https://example.com/a.png", (remote as ImageDataSupport.ParsedImage.Remote).url)
        assertEquals("远程", remote.alt)

        val svg = ImageDataSupport.parseImageBlockLine(
            "<img src=\"data:image/svg+xml,%3Csvg%20xmlns%3D%22http%3A%2F%2Fwww.w3.org%2F2000%2Fsvg%22%3E%3C%2Fsvg%3E\" alt=\"矢量\">"
        )
        assertTrue(svg is ImageDataSupport.ParsedImage.Svg)
        assertEquals("矢量", (svg as ImageDataSupport.ParsedImage.Svg).alt)

        assertTrue(ImageDataSupport.parseImageBlockLine("<img src=\"a.png\">") is ImageDataSupport.ParsedImage.None)
        assertTrue(ImageDataSupport.parseImageBlockLine("前文 <img src=\"a.png\"> 后文") is ImageDataSupport.ParsedImage.None)
    }

    @Test
    fun htmlAttributes_supportQuoteStylesAndUnquotedValues() {
        val attributes = ImageDataSupport.parseHtmlAttributes(
            " src=\"a b.png\" alt='带 空格 的说明' width=120 data-x=1 SRCSET=\"x 1x\" "
        )
        assertEquals("a b.png", attributes["src"])
        assertEquals("带 空格 的说明", attributes["alt"])
        assertEquals("120", attributes["width"])
        assertEquals("1", attributes["data-x"])
        assertEquals("x 1x", attributes["srcset"])
    }

    // ---------- 预览 / 自动识别 ----------

    @Test
    fun previewLinearization_replacesDataImagesWithAlt() {
        val rasterLine = "![位图说明](data:image/png;base64,$pngBase64)"
        assertEquals("位图说明", ImageDataSupport.linearizeDataImageLinesForPreview(rasterLine))
        assertEquals(
            "图片",
            ImageDataSupport.linearizeDataImageLinesForPreview("<img src=\"data:image/png;base64,$pngBase64\">")
        )
        assertEquals(
            "前文\n架构图\n后文",
            ImageDataSupport.linearizeDataImageLinesForPreview("前文\n<img src=\"data:image/png;base64,$pngBase64\" alt=\"架构图\">\n后文")
        )
        // 普通文本与行内图片不动
        assertEquals("普通文本", ImageDataSupport.linearizeDataImageLinesForPreview("普通文本"))
        assertEquals("看 ![x](https://a.com/b.png) 这里", ImageDataSupport.linearizeDataImageLinesForPreview("看 ![x](https://a.com/b.png) 这里"))
    }

    @Test
    fun containsEmbeddedRasterImage_detectsMarkdownAndHtmlForms() {
        assertTrue(ImageDataSupport.containsEmbeddedRasterImage("前文\n![图](data:image/png;base64,$pngBase64)\n后文"))
        assertTrue(ImageDataSupport.containsEmbeddedRasterImage("前文\n<img src=\"data:image/jpeg;base64,$jpegBase64\">\n后文"))
        assertFalse(ImageDataSupport.containsEmbeddedRasterImage("普通笔记，没有图片"))
        assertFalse(ImageDataSupport.containsEmbeddedRasterImage("![矢量](data:image/svg+xml,%3Csvg/%3E)"))
        assertFalse(ImageDataSupport.containsEmbeddedRasterImage("![远程](https://example.com/a.png)"))
    }

    // —— v2.28.0：title / 尺寸属性 / 动图标记 ——

    @Test
    fun markdownImageTitle_isCapturedAsCaption() {
        val remote = ImageDataSupport.parseImageBlockLine("![架构图](https://example.com/a.png \"系统架构\")")
        assertTrue(remote is ImageDataSupport.ParsedImage.Remote)
        remote as ImageDataSupport.ParsedImage.Remote
        assertEquals("架构图", remote.alt)
        assertEquals("系统架构", remote.title)

        val raster = success(ImageDataSupport.parseImageBlockLine("![位图](data:image/png;base64,$pngBase64 '图注')"))
        assertEquals("位图", raster.alt)
        assertEquals("图注", raster.title)

        // 无 title 时为空串
        assertEquals("", success(ImageDataSupport.parseImageBlockLine("![无标题](data:image/png;base64,$pngBase64)")).title)
    }

    @Test
    fun htmlImgTitleAndDimensions_areParsed() {
        val parsed = ImageDataSupport.parseImageBlockLine(
            "<img src=\"https://example.com/a.png\" alt=\"图\" title=\"说明文字\" width=\"240\" height=\"120px\">"
        )
        assertTrue(parsed is ImageDataSupport.ParsedImage.Remote)
        parsed as ImageDataSupport.ParsedImage.Remote
        assertEquals("说明文字", parsed.title)
        assertEquals(240, parsed.widthDp)
        assertEquals(120, parsed.heightDp)

        val withPercent = ImageDataSupport.parseImageBlockLine(
            "<img src=\"data:image/png;base64,$pngBase64\" width=\"50%\" height=\"abc\">"
        )
        val raster = success(withPercent)
        assertNull(raster.widthDp)
        assertNull(raster.heightDp)
    }

    @Test
    fun parseDimension_acceptsPixelsClampsAndRejectsInvalid() {
        assertEquals(320, ImageDataSupport.parseDimension("320"))
        assertEquals(320, ImageDataSupport.parseDimension(" 320px "))
        assertEquals(200, ImageDataSupport.parseDimension("200.0"))
        assertNull(ImageDataSupport.parseDimension("50%"))
        assertNull(ImageDataSupport.parseDimension("auto"))
        assertNull(ImageDataSupport.parseDimension("-5"))
        assertNull(ImageDataSupport.parseDimension(""))
        // 过小 / 过大钳制到 [16, 4096]
        assertEquals(16, ImageDataSupport.parseDimension("4"))
        assertEquals(4096, ImageDataSupport.parseDimension("99999"))
    }

    @Test
    fun animatedCandidate_onlyGifAndWebp() {
        assertTrue(ImageDataSupport.isAnimatedCandidate("image/gif"))
        assertTrue(ImageDataSupport.isAnimatedCandidate("image/webp"))
        assertFalse(ImageDataSupport.isAnimatedCandidate("image/png"))
        assertFalse(ImageDataSupport.isAnimatedCandidate("image/jpeg"))
        assertFalse(ImageDataSupport.isAnimatedCandidate(null))
    }
}
