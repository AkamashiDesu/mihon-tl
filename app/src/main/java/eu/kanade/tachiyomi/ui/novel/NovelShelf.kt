package eu.kanade.tachiyomi.ui.novel

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.AtomicFile
import androidx.core.content.edit
import androidx.core.util.writeBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest

internal class NovelShelf(private val context: Context) {
    private val root = File(context.noBackupFilesDir, "novels")
    private val position = context.getSharedPreferences("novel-location", Context.MODE_PRIVATE)
    private val lock = Mutex()

    suspend fun restoreMissing(staged: File, relative: String) = lock.withLock {
        val target = File(root, relative)
        if (target.parentFile?.isDirectory != true || target.exists() || File("$target.bak").exists()) {
            return@withLock false
        }
        check(staged.renameTo(target))
        true
    }

    private fun folder(book: Novel) = File(root, book.id)

    suspend fun typeface(book: Novel) = withContext(Dispatchers.IO) {
        val file = File(folder(book), "embedded.font")
        if (!file.isFile) null else runCatching { android.graphics.Typeface.Builder(file).build() }.getOrNull()
    }

    fun chapter(book: Novel) = position.getInt(book.id, 0).coerceIn(book.sections.indices)

    fun paragraph(book: Novel) = position.getInt("${book.id}-line", 0)

    fun remember(book: Novel, section: Int, line: Int) {
        position.edit {
            putInt(book.id, section)
            putInt("${book.id}-line", line)
        }
    }

    suspend fun find(id: String) = withContext(Dispatchers.IO) {
        require(id.length == 64 && id.all { it in '0'..'9' || it in 'a'..'f' })
        Json.decodeFromString<Novel>(File(root, "$id/book.json").readText()).also { check(it.id == id) }
    }

    suspend fun books() = withContext(Dispatchers.IO) {
        root.listFiles().orEmpty().filter { it.name.length == 64 }.sortedByDescending { it.lastModified() }
            .mapNotNull { dir ->
                try {
                    Json.decodeFromString<Novel>(File(dir, "book.json").readText()).takeIf { it.id == dir.name }
                } catch (_: Exception) {
                    null
                }
            }
    }

    suspend fun importBook(uri: Uri): Novel = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0)?.substringBeforeLast('.') else null
        } ?: uri.lastPathSegment.orEmpty()
        root.mkdirs()
        val temp = File.createTempFile("import", ".tmp", context.cacheDir)
        val stage = File(root, "staging")
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            requireNotNull(resolver.openInputStream(uri)).use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_UPLOAD)
                        hash.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                }
            }
            val id = hash.digest().toHexString()
            val target = File(root, id)
            val archive = temp.inputStream().use { it.read() == 80 && it.read() == 75 }
            if (target.isDirectory && (!archive || File(target, "embedded.font").exists())) {
                return@withContext Json.decodeFromString<Novel>(File(target, "book.json").readText())
            }
            check(stage.deleteRecursively() && stage.mkdirs())
            val book = importNovel(temp, name.take(300), id, stage)
            if (target.isDirectory) {
                val font = File(stage, "embedded.font")
                if (font.isFile) check(font.renameTo(File(target, "embedded.font")))
                return@withContext Json.decodeFromString<Novel>(File(target, "book.json").readText())
            }
            File(stage, "book.json").writeText(Json.encodeToString(book))
            currentCoroutineContext().ensureActive()
            check(stage.renameTo(target))
            book
        } finally {
            temp.delete()
            stage.deleteRecursively()
        }
    }

    suspend fun remove(book: Novel) = withContext(Dispatchers.IO) {
        lock.withLock {
            check(folder(book).deleteRecursively())
            position.edit {
                remove(book.id)
                remove("${book.id}-line")
            }
        }
    }

    suspend fun lines(book: Novel, section: Int) = withContext(Dispatchers.IO) {
        File(folder(book), "$section.txt").readLines()
    }

    private fun glossaryFile(book: Novel, language: String): AtomicFile {
        require(language.isNotBlank() && language.all { it.isLetterOrDigit() || it == '-' })
        return AtomicFile(File(folder(book), "terms-$language.json"))
    }

    suspend fun glossary(book: Novel, language: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                Json.decodeFromString<NovelGlossary>(glossaryFile(book, language).readFully().decodeToString())
            } catch (_: FileNotFoundException) {
                NovelGlossary()
            }
        }
    }

    suspend fun saveGlossary(book: Novel, language: String, glossary: NovelGlossary) = withContext(Dispatchers.IO) {
        lock.withLock {
            if (folder(book).exists()) {
                glossaryFile(book, language).writeBytes(Json.encodeToString(glossary).encodeToByteArray())
            }
        }
    }

    private fun cache(book: Novel, section: Int, profile: String) =
        AtomicFile(File(folder(book), "$section-$profile.json"))

    suspend fun cached(book: Novel, section: Int, profile: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                Json.decodeFromString<Map<Int, String>>(cache(book, section, profile).readFully().decodeToString())
            } catch (_: Exception) {
                emptyMap()
            }
        }
    }

    suspend fun save(book: Novel, section: Int, profile: String, values: Map<Int, String>) =
        withContext(Dispatchers.IO) {
            lock.withLock {
                if (folder(book).exists()) {
                    cache(book, section, profile).writeBytes(Json.encodeToString(values).encodeToByteArray())
                }
            }
        }
}
