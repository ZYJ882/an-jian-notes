package com.example.anjiannotes

import com.example.anjiannotes.data.NoteEntity
import com.example.anjiannotes.data.NoteFormatOverrideStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 列表摘要 / MD 角标的格式判定必须与详情页同源：
 * - 没有手动覆盖时，沿用「存储标记或正文特征」；
 * - 手动选择「纯文本 / Markdown」后，覆盖优先于存储标记与内容识别；
 * - 列表摘要缓存把覆盖值纳入缓存键，同一篇笔记切换格式后不会命中旧摘要。
 */
class NoteFormatResolutionTest {
    private fun note(content: String, isMarkdown: Boolean) = NoteEntity(
        id = 1L,
        content = content,
        isMarkdown = isMarkdown
    )

    @Test
    fun autoWithoutOverride_usesStoredFlagOrContentDetection() {
        assertTrue(noteUsesMarkdownPreview(note("# 标题", false)))
        assertFalse(noteUsesMarkdownPreview(note("普通文本", false)))
        assertTrue(noteUsesMarkdownPreview(note("普通文本", true)))
    }

    @Test
    fun plainOverride_winsOverStoredFlagAndMarkdownLookingContent() {
        assertFalse(
            noteUsesMarkdownPreview(
                note("# 标题\n**粗体**", isMarkdown = true),
                NoteFormatOverrideStore.PLAIN
            )
        )
    }

    @Test
    fun markdownOverride_winsOverPlainContent() {
        assertTrue(
            noteUsesMarkdownPreview(
                note("普通文本", isMarkdown = false),
                NoteFormatOverrideStore.MARKDOWN
            )
        )
    }

    @Test
    fun unknownOverride_fallsBackToAutomaticResolution() {
        assertTrue(noteUsesMarkdownPreview(note("# 标题", false), "unknown"))
        assertTrue(noteUsesMarkdownPreview(note("普通文本", true), "unknown"))
    }

    @Test
    fun previewCache_separatesEntriesByOverride() {
        val entity = NoteEntity(id = 9001L, content = "**重点**", updatedAt = 123L)
        val plain = NoteListPreviewCache.get(entity, NoteFormatOverrideStore.PLAIN)
        val markdown = NoteListPreviewCache.get(entity, NoteFormatOverrideStore.MARKDOWN)
        assertEquals("**重点**", plain)
        assertFalse(markdown.orEmpty().contains("**"))
        assertFalse(NoteListPreviewCache.usesMarkdown(entity, NoteFormatOverrideStore.PLAIN))
        assertTrue(NoteListPreviewCache.usesMarkdown(entity, NoteFormatOverrideStore.MARKDOWN))
        assertTrue(NoteListPreviewCache.usesMarkdown(entity, formatOverride = null))
    }
}
