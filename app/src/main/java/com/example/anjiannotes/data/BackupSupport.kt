package com.example.anjiannotes.data

import org.json.JSONArray
import org.json.JSONObject

private const val BACKUP_SCHEMA_VERSION = 1

data class BackupSnapshot(
    val folders: List<FolderEntity>,
    val notes: List<NoteEntity>
)

private fun FolderEntity.toBackupJson(): JSONObject = JSONObject().apply {
    put("id", id)
    put("name", name)
    put("createdAt", createdAt)
    put("sortOrder", sortOrder)
}

private fun decodeBackupFolders(values: JSONArray): List<FolderEntity> = buildList {
    for (index in 0 until values.length()) {
        val item = values.getJSONObject(index)
        add(
            FolderEntity(
                id = item.getLong("id"),
                name = item.getString("name"),
                createdAt = item.optLong("createdAt", 0L),
                sortOrder = item.optLong("sortOrder", index.toLong())
            )
        )
    }
}

private fun normalizeNoteFolders(
    notes: List<NoteEntity>,
    folders: List<FolderEntity>
): List<NoteEntity> {
    val validFolderIds = folders.mapTo(mutableSetOf()) { it.id }.apply { add(DEFAULT_FOLDER_ID) }
    return notes.map { note ->
        if (note.folderId in validFolderIds) note else note.copy(folderId = DEFAULT_FOLDER_ID)
    }
}

object BackupCodec {
    fun encode(snapshot: BackupSnapshot): String {
        val root = JSONObject().apply {
            put("schemaVersion", BACKUP_SCHEMA_VERSION)
            put("exportedAt", System.currentTimeMillis())
            put("folders", JSONArray().apply {
                snapshot.folders.forEach { folder -> put(folder.toBackupJson()) }
            })
            put("notes", JSONArray().apply {
                snapshot.notes.forEach { note ->
                    put(JSONObject().apply {
                        put("id", note.id)
                        put("title", note.title)
                        put("content", note.content)
                        put("color", note.color)
                        put("createdAt", note.createdAt)
                        put("updatedAt", note.updatedAt)
                        put("isPinned", note.isPinned)
                        put("isTopPinned", note.isTopPinned)
                        put("isMarkdown", note.isMarkdown)
                        put("folderId", note.folderId)
                    })
                }
            })
        }
        return root.toString(2)
    }

    fun decode(raw: String): BackupSnapshot {
        val root = JSONObject(raw)
        require(root.optInt("schemaVersion") == BACKUP_SCHEMA_VERSION) { "不支持的备份版本" }
        val foldersJson = root.optJSONArray("folders") ?: throw IllegalArgumentException("备份中缺少收藏夹数据")
        val notesJson = root.optJSONArray("notes") ?: throw IllegalArgumentException("备份中缺少笔记数据")
        val folders = decodeBackupFolders(foldersJson)
        val notes = buildList {
            for (index in 0 until notesJson.length()) {
                val item = notesJson.getJSONObject(index)
                add(
                    NoteEntity(
                        id = item.getLong("id"),
                        title = item.optString("title"),
                        content = item.optString("content"),
                        color = item.optLong("color", 0xFFF5F0E8),
                        createdAt = item.optLong("createdAt", System.currentTimeMillis()),
                        updatedAt = item.optLong("updatedAt", System.currentTimeMillis()),
                        isPinned = item.optBoolean("isPinned", false),
                        isTopPinned = item.optBoolean("isTopPinned", false),
                        isMarkdown = item.optBoolean("isMarkdown", false),
                        folderId = item.optLong("folderId", DEFAULT_FOLDER_ID)
                    )
                )
            }
        }
        return BackupSnapshot(folders = folders, notes = normalizeNoteFolders(notes, folders))
    }
}

object PlainTextBackupCodec {
    private const val HEADER = "[[ANJIAN_TEXT_BACKUP_V1]]"

    fun encode(snapshot: BackupSnapshot): String = buildString {
        appendLine(HEADER)
        appendLine("# 安笺明文备份；请勿删除结构标记，文件可直接导入恢复。")
        appendLine()
        snapshot.folders.forEach { folder ->
            appendLine("[[FOLDER]]")
            appendLine("id=${folder.id}")
            appendLine("name=${folder.name}")
            appendLine("createdAt=${folder.createdAt}")
            appendLine("sortOrder=${folder.sortOrder}")
            appendLine("[[/FOLDER]]")
            appendLine()
        }
        snapshot.notes.forEach { note ->
            appendLine("[[NOTE]]")
            appendLine("id=${note.id}")
            appendLine("folderId=${note.folderId}")
            appendLine("title=${note.title}")
            appendLine("color=${note.color}")
            appendLine("createdAt=${note.createdAt}")
            appendLine("updatedAt=${note.updatedAt}")
            appendLine("isPinned=${note.isPinned}")
            appendLine("isTopPinned=${note.isTopPinned}")
            appendLine("isMarkdown=${note.isMarkdown}")
            // 正文是否以换行结尾单独记一行：旧格式用「末尾没有换行就补一个」再在解码时无条件
            // 去掉一个换行，正文自带结尾换行时会被吃掉（"第一行\n" 往返后变成 "第一行"）。
            // 新键对旧解码器是未知字段（被忽略），旧文件缺这个键时按旧规则处理，向后兼容。
            appendLine("trailingNewline=${note.content.endsWith('\n')}")
            appendLine("[[CONTENT]]")
            append(note.content)
            appendLine()
            appendLine("[[/CONTENT]]")
            appendLine("[[/NOTE]]")
            appendLine()
        }
    }

    fun decode(raw: String): BackupSnapshot {
        val lines = raw.replace("\r\n", "\n").lines()
        require(lines.firstOrNull()?.trim() == HEADER) { "不是安笺 TXT 明文备份文件" }
        val folders = mutableListOf<FolderEntity>()
        val notes = mutableListOf<NoteEntity>()
        var index = 1
        while (index < lines.size) {
            when (lines[index].trim()) {
                "[[FOLDER]]" -> {
                    val values = mutableMapOf<String, String>()
                    index++
                    while (index < lines.size && lines[index].trim() != "[[/FOLDER]]") {
                        putValue(values, lines[index])
                        index++
                    }
                    require(index < lines.size) { "收藏夹备份区块不完整" }
                    folders += FolderEntity(
                        id = values.requiredLong("id"),
                        name = values.required("name"),
                        createdAt = values.longOr("createdAt", 0L),
                        sortOrder = values.longOr("sortOrder", 0L)
                    )
                }
                "[[NOTE]]" -> {
                    val values = mutableMapOf<String, String>()
                    index++
                    while (index < lines.size && lines[index].trim() != "[[CONTENT]]") {
                        putValue(values, lines[index])
                        index++
                    }
                    require(index < lines.size) { "笔记备份缺少正文起始标记" }
                    index++
                    val contentLines = mutableListOf<String>()
                    while (index < lines.size && lines[index].trim() != "[[/CONTENT]]") {
                        contentLines += lines[index]
                        index++
                    }
                    require(index < lines.size) { "笔记备份正文不完整" }
                    index++
                    require(index < lines.size && lines[index].trim() == "[[/NOTE]]") { "笔记备份结束标记不完整" }
                    // 新版写入的 trailingNewline 决定是否保留正文末尾的换行；旧文件没有该键，沿用旧规则去掉补出的换行。
                    val joinedContent = contentLines.joinToString("\n")
                    val content = if (values["trailingNewline"] == "true") joinedContent else joinedContent.removeSuffix("\n")
                    notes += NoteEntity(
                        id = values.requiredLong("id"),
                        title = values["title"].orEmpty(),
                        content = content,
                        color = values.longOr("color", 0xFFF5F0E8),
                        createdAt = values.longOr("createdAt", System.currentTimeMillis()),
                        updatedAt = values.longOr("updatedAt", System.currentTimeMillis()),
                        isPinned = values["isPinned"].toBoolean(),
                        isTopPinned = values["isTopPinned"].toBoolean(),
                        isMarkdown = values["isMarkdown"].toBoolean(),
                        folderId = values.longOr("folderId", DEFAULT_FOLDER_ID)
                    )
                }
            }
            index++
        }
        return BackupSnapshot(folders = folders, notes = notes)
    }

    private fun putValue(values: MutableMap<String, String>, line: String) {
        val separator = line.indexOf('=')
        if (separator > 0) values[line.substring(0, separator)] = line.substring(separator + 1)
    }

    private fun Map<String, String>.required(key: String): String = this[key] ?: throw IllegalArgumentException("备份缺少 $key")
    private fun Map<String, String>.requiredLong(key: String): Long = required(key).toLongOrNull()
        ?: throw IllegalArgumentException("备份中的 $key 格式错误")
    private fun Map<String, String>.longOr(key: String, fallback: Long): Long = this[key]?.toLongOrNull() ?: fallback
}


/**
 * 面向跨平台使用的 Markdown ZIP 备份格式。
 *
 * ZIP 内包含：metadata.json、folders.json 以及 notes/{id}.md。每个 Markdown
 * 文件均带 YAML Front Matter，因此无需安装安笺也能直接阅读与迁移文本内容。
 */
object MarkdownZipBackupCodec {
    private const val FORMAT = "an-jian-markdown-zip"
    private const val MAX_ENTRY_BYTES = 8 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 64 * 1024 * 1024
    private const val MAX_NOTE_COUNT = 10_000
    private const val MAX_FOLDER_COUNT = 1_000
    private const val SCHEMA_VERSION = 1
    private const val METADATA_FILE = "metadata.json"
    private const val FOLDERS_FILE = "folders.json"
    private const val NOTES_PREFIX = "notes/"

    fun encode(snapshot: BackupSnapshot, appVersion: String): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(output).use { zip ->
            writeEntry(zip, METADATA_FILE, metadataJson(snapshot, appVersion).toByteArray(Charsets.UTF_8))
            writeEntry(zip, FOLDERS_FILE, foldersJson(snapshot.folders).toByteArray(Charsets.UTF_8))
            snapshot.notes.forEach { note ->
                writeEntry(zip, noteFileName(note), encodeNote(note).toByteArray(Charsets.UTF_8))
            }
        }
        return output.toByteArray()
    }

    fun decode(payload: ByteArray): BackupSnapshot {
        var metadata: JSONObject? = null
        var foldersRaw: String? = null
        val noteFiles = mutableListOf<String>()
        val entryNames = mutableSetOf<String>()
        var totalBytes = 0
        java.util.zip.ZipInputStream(payload.inputStream()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                val name = entry.name
                require(!entry.isDirectory && !name.contains("..") && !name.startsWith("/")) { "备份 ZIP 包含无效路径" }
                require(entryNames.add(name)) { "备份 ZIP 包含重复文件" }
                val content = readLimited(zip, MAX_ENTRY_BYTES) { bytes ->
                    totalBytes += bytes
                    require(totalBytes <= MAX_TOTAL_BYTES) { "备份 ZIP 解压总大小超过限制" }
                }.toString(Charsets.UTF_8)
                when {
                    name == METADATA_FILE -> metadata = JSONObject(content)
                    name == FOLDERS_FILE -> foldersRaw = content
                    name.startsWith(NOTES_PREFIX) && name.endsWith(".md") -> {
                        require(noteFiles.size < MAX_NOTE_COUNT) { "备份 ZIP 笔记数量超过限制" }
                        noteFiles += content
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        val backupMetadata = metadata ?: throw IllegalArgumentException("备份中缺少 metadata.json")
        require(backupMetadata.optString("format") == FORMAT) { "不是安笺 Markdown ZIP 备份" }
        require(backupMetadata.optInt("schemaVersion") == SCHEMA_VERSION) { "不支持的 Markdown ZIP 备份版本" }
        val folders = decodeFolders(foldersRaw ?: throw IllegalArgumentException("备份中缺少 folders.json"))
        require(folders.size <= MAX_FOLDER_COUNT) { "备份 ZIP 收藏夹数量超过限制" }
        val notes = normalizeNoteFolders(noteFiles.map(::decodeNote), folders)
        return BackupSnapshot(folders = folders, notes = notes)
    }

    fun metadataJson(snapshot: BackupSnapshot, appVersion: String): String = JSONObject().apply {
        put("format", FORMAT)
        put("schemaVersion", SCHEMA_VERSION)
        put("appVersion", appVersion)
        put("exportedAt", System.currentTimeMillis())
        put("noteCount", snapshot.notes.size)
        put("folderCount", snapshot.folders.size)
    }.toString(2)

    fun foldersJson(folders: List<FolderEntity>): String = JSONObject().apply {
        put("schemaVersion", SCHEMA_VERSION)
        put("folders", JSONArray().apply {
            folders.forEach { folder -> put(folder.toBackupJson()) }
        })
    }.toString(2)

    fun noteFileName(note: NoteEntity): String = "$NOTES_PREFIX${note.id}.md"

    fun encodeNote(note: NoteEntity): String = buildString {
        appendLine("---")
        appendLine("id: ${note.id}")
        appendLine("title: ${yamlQuote(note.title)}")
        appendLine("createdAt: ${note.createdAt}")
        appendLine("updatedAt: ${note.updatedAt}")
        appendLine("pinned: ${note.isPinned}")
        appendLine("topPinned: ${note.isTopPinned}")
        appendLine("markdown: ${note.isMarkdown}")
        appendLine("folderId: ${note.folderId}")
        appendLine("color: ${note.color}")
        appendLine("---")
        append(note.content)
    }

    private fun decodeFolders(raw: String): List<FolderEntity> = decodeBackupFolders(
        JSONObject(raw).optJSONArray("folders")
            ?: throw IllegalArgumentException("folders.json 缺少收藏夹列表")
    )

    private fun decodeNote(raw: String): NoteEntity {
        val normalized = raw.replace("\r\n", "\n")
        require(normalized.startsWith("---\n")) { "笔记缺少 YAML Front Matter" }
        val end = normalized.indexOf("\n---\n", startIndex = 4)
        require(end >= 0) { "笔记 YAML Front Matter 不完整" }
        val values = normalized.substring(4, end)
            .lineSequence()
            .mapNotNull { line ->
                val delimiter = line.indexOf(": ")
                if (delimiter > 0) line.substring(0, delimiter) to line.substring(delimiter + 2) else null
            }
            .toMap()
        val content = normalized.substring(end + 5)
        return NoteEntity(
            id = values.requiredLong("id"),
            title = yamlUnquote(values["title"].orEmpty()),
            content = content,
            color = values.longOr("color", 0xFFF5F0E8),
            createdAt = values.longOr("createdAt", System.currentTimeMillis()),
            updatedAt = values.longOr("updatedAt", System.currentTimeMillis()),
            isPinned = values["pinned"].toBoolean(),
            isTopPinned = values["topPinned"].toBoolean(),
            isMarkdown = values["markdown"].toBoolean(),
            folderId = values.longOr("folderId", DEFAULT_FOLDER_ID)
        )
    }

    private fun readLimited(input: java.io.InputStream, limit: Int, onBytes: (Int) -> Unit): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var size = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            size += count
            require(size <= limit) { "备份 ZIP 单文件大小超过限制" }
            onBytes(count)
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun writeEntry(zip: java.util.zip.ZipOutputStream, name: String, content: ByteArray) {
        zip.putNextEntry(java.util.zip.ZipEntry(name))
        zip.write(content)
        zip.closeEntry()
    }

    private fun yamlQuote(value: String): String = "\"" + value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n") + "\""

    /**
     * [yamlQuote] 的逆操作：逐字符单遍扫描。
     * 旧实现按固定顺序做三次 replace：`\\n` 先被当成「转义换行」替换，标题里真正的
     * 「反斜杠 + n」（写入时为 `\\n`，三个字符）就会被错误地变成一个反斜杠加换行。
     * 单遍扫描遇到反斜杠只看紧跟的一个字符，既不会二次转义，也保证任意标题原样往返。
     */
    private fun yamlUnquote(value: String): String {
        if (value.length < 2 || !value.startsWith("\"") || !value.endsWith("\"")) return value
        val body = value.substring(1, value.length - 1)
        val builder = StringBuilder(body.length)
        var index = 0
        while (index < body.length) {
            val character = body[index]
            if (character == '\\' && index + 1 < body.length) {
                when (val escaped = body[index + 1]) {
                    'n' -> builder.append('\n')
                    '"' -> builder.append('"')
                    '\\' -> builder.append('\\')
                    else -> {
                        builder.append('\\')
                        builder.append(escaped)
                    }
                }
                index += 2
            } else {
                builder.append(character)
                index++
            }
        }
        return builder.toString()
    }

    private fun Map<String, String>.requiredLong(key: String): Long = this[key]?.toLongOrNull()
        ?: throw IllegalArgumentException("笔记元数据缺少或包含无效 $key")

    private fun Map<String, String>.longOr(key: String, fallback: Long): Long = this[key]?.toLongOrNull() ?: fallback
}
