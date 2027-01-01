package eu.kanade.tachiyomi.ui.novel

import android.content.Context
import android.net.Uri
import android.system.Os
import eu.kanade.tachiyomi.ui.reader.translation.SavedPages
import eu.kanade.tachiyomi.ui.reader.translation.cacheId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import mihon.app.di.appGraph
import tachiyomi.domain.chapter.model.Chapter
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.UUID

private const val HASH = "[0-9a-f]{64}"
private const val LIMIT = 2_000_000
private val comicFile = Regex("translated-pages/$HASH-$HASH[.]json")
private val comic = Regex("comic/($HASH)/([1-9][0-9]{0,5})-($HASH)[.]json")

internal fun comicTarget(path: String, chapters: Map<String, Chapter>): String? {
    val (id, count, profile) = comic.matchEntire(path)?.destructured ?: return null
    val chapter = chapters[id] ?: return null
    return "translated-pages/${chapter.cacheId(count.toInt())}-$profile.json"
}

private val novel = Regex("novels/$HASH/(terms-[a-zA-Z0-9-]{1,40}|[0-9]{1,7}-$HASH)[.]json")
private val location = Regex("novels/$HASH/location")

internal fun archiveRecord(path: String, content: String): String {
    if (comic.matches(path)) {
        val pages = Json.decodeFromString<SavedPages>(content)
        val count = path.substringAfterLast('/').substringBefore('-').toInt()
        require(pages.size == count && pages.keys.all { it in 0 until count })
        return Json.encodeToString(
            pages.mapValues { (_, page) ->
                page.overlay?.let { overlay ->
                    require(overlay.width in 1..65535 && overlay.height in 1..1000000)
                    require(overlay.regions.size <= 512)
                    for (block in overlay.regions) {
                        require(block.text.length in 1..8192)
                        for (box in listOfNotNull(block.box, block.lettering)) {
                            require(box.clipped(overlay.width, overlay.height) == box)
                            require(box.width in 1..16384 && box.height in 1..16384)
                        }
                    }
                }
                if (page.text == page.original && page.overlay == null) {
                    page.copy(text = "", original = "")
                } else {
                    page.copy(original = "", overlay = page.overlay?.copy(imported = true))
                }
            },
        )
    }
    if (location.matches(path)) {
        val coordinates = Json.decodeFromString<List<Int>>(content)
        require(coordinates.size == 2 && coordinates.all { it >= 0 })
        return Json.encodeToString(coordinates)
    }
    require(novel.matches(path))
    if ("/terms-" in path) {
        val glossary = Json.decodeFromString<NovelGlossary>(content)
        require(glossary.terms.keys.all { it.isNotBlank() })
        require(glossary.terms.values.all { it.translation.isNotBlank() })
        return Json.encodeToString(glossary)
    }
    val lines = Json.decodeFromString<Map<Int, String>>(content)
    require(lines.keys.all { it >= 0 })
    return Json.encodeToString(lines)
}

internal class ReadingArchive(private val context: Context, private val shelf: NovelShelf) {
    var skipped = 0
        private set

    private val root = context.noBackupFilesDir
    private val resolver = context.contentResolver

    suspend fun export(uri: Uri) = withContext(Dispatchers.IO) {
        DataOutputStream(checkNotNull(resolver.openOutputStream(uri, "wt")).buffered()).use { output ->
            output.writeUTF("InkLingo/1")
            var total = 0L
            var count = 0
            fun record(path: String, value: String) {
                val bytes = archiveRecord(path, value).encodeToByteArray()
                total += bytes.size
                count++
                require(bytes.size <= LIMIT && total <= 128_000_000 && count <= 20000)
                output.writeUTF(path)
                output.writeInt(bytes.size)
                output.write(bytes)
            }
            for (book in shelf.books()) {
                val path = "novels/${book.id}"
                record("$path/location", Json.encodeToString(listOf(shelf.chapter(book), shelf.paragraph(book))))
                for (file in File(root, path).listFiles().orEmpty()) {
                    val key = "$path/${file.name}"
                    if (novel.matches(key)) {
                        require(file.length() <= LIMIT)
                        val section = file.name.substringBefore('-').toIntOrNull()
                        if (section == null) {
                            record(key, file.readText())
                        } else {
                            val source = shelf.lines(book, section)
                            val stored = Json.decodeFromString<Map<Int, String>>(file.readText())
                            val translated = stored.filter { (index, text) -> source.getOrNull(index) != text }
                            if (translated.isNotEmpty()) record(key, Json.encodeToString(translated))
                        }
                    }
                }
            }
            val files = File(root, "translated-pages").listFiles().orEmpty()
                .filter { comicFile.matches("translated-pages/${it.name}") }
            val chapters = if (files.isEmpty()) emptyMap() else context.appGraph.translationQueue.archiveChapters()
            val pending = files.groupBy { it.name.substringBefore('-') }.toMutableMap()
            // Preview 7 hashed the page count into the filename. Infer it only for complete, contiguous chapters.
            val counts = pending.values.mapNotNull { group ->
                group.maxOfOrNull { file ->
                    require(file.length() <= LIMIT)
                    Json.decodeFromString<SavedPages>(file.readText()).size
                }
            }.filter { it > 0 }.distinct()
            for (count in counts) {
                if (pending.isEmpty()) break
                for ((id, chapter) in chapters) {
                    val matches = pending.remove(chapter.cacheId(count)) ?: continue
                    for (file in matches) {
                        val content = file.readText()
                        val pages = Json.decodeFromString<SavedPages>(content)
                        if (pages.size != count) {
                            skipped++
                            continue
                        }
                        record("comic/$id/$count-${file.name.substringAfter('-')}", content)
                    }
                }
            }
            skipped += pending.values.sumOf { it.size }
            output.writeUTF("")
            count
        }
    }

    suspend fun restore(uri: Uri) = withContext(Dispatchers.IO) {
        val stage = File(root, "restore-${UUID.randomUUID()}")
        check(stage.mkdir())
        try {
            val paths = linkedSetOf<String>()
            DataInputStream(checkNotNull(resolver.openInputStream(uri)).buffered()).use { input ->
                require(input.readUTF() == "InkLingo/1")
                var total = 0L
                while (true) {
                    val key = input.readUTF()
                    if (key.isEmpty()) break
                    require(key.length <= 180 && paths.add(key) && paths.size <= 20000)
                    val size = input.readInt()
                    total += size
                    require(size in 1..LIMIT && total <= 128_000_000)
                    val bytes = ByteArray(size).also { input.readFully(it) }
                    val value = bytes.decodeToString(throwOnInvalidSequence = true)
                    val checked = archiveRecord(key, value)
                    File(stage, paths.size.toString()).writeText(checked)
                }
                require(input.read() == -1)
            }
            val books = shelf.books().associateBy { it.id }
            val chapters = if (paths.any { comic.matches(it) }) {
                context.appGraph.translationQueue.archiveChapters()
            } else {
                emptyMap()
            }
            var added = 0
            for ((index, key) in paths.withIndex()) {
                val file = File(stage, (index + 1).toString())
                if (!comic.matches(key)) {
                    val book = books[key.split('/')[1]] ?: continue
                    if (location.matches(key)) {
                        val (section, line) = Json.decodeFromString<List<Int>>(file.readText())
                        if (section in book.sections.indices && shelf.chapter(book) == 0 &&
                            shelf.paragraph(book) == 0
                        ) {
                            shelf.remember(book, section, line.coerceIn(shelf.lines(book, section).indices))
                            added++
                        }
                        continue
                    }
                }
                val destination = if (comic.matches(key)) comicTarget(key, chapters) ?: continue else key
                val target = File(root, destination)
                if (target.exists() || File("$target.bak").exists()) continue
                target.parentFile?.mkdirs()
                // A concurrent reader save must win even after the existence check.
                Os.link(file.path, target.path)
                added++
            }
            skipped = paths.size - added
            added
        } finally {
            stage.deleteRecursively()
        }
    }
}
