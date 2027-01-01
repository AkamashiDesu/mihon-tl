package eu.kanade.tachiyomi.ui.reader.translation

import android.content.ContentResolver
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.core.net.toUri
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.CRC32

@Serializable
internal data class BridgePage(val hash: String, val width: Int, val height: Int, val bytes: Long, val format: String)

internal interface BridgeTree {
    fun entries(): Map<String, Uri>
    fun folder(name: String, create: Boolean): BridgeTree
    fun read(file: Uri): InputStream
    fun write(name: String, type: String, open: () -> InputStream, expected: BridgePage)
}

internal class BridgeFolder(private val resolver: ContentResolver, private val uri: Uri) : BridgeTree {
    companion object {
        fun root(resolver: ContentResolver, tree: String): BridgeFolder {
            val root = tree.toUri()
            return BridgeFolder(
                resolver,
                DocumentsContract.buildDocumentUriUsingTree(root, DocumentsContract.getTreeDocumentId(root)),
            )
        }
    }

    override fun entries(): Map<String, Uri> {
        val list = DocumentsContract.buildChildDocumentsUriUsingTree(uri, DocumentsContract.getDocumentId(uri))
        val files = mutableMapOf<String, Uri>()
        checkNotNull(
            resolver.query(list, arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_DOCUMENT_ID), null, null, null),
        ).use {
            while (it.moveToNext()) {
                val name = it.getString(0)
                check(files.size < 5000 && name !in files)
                files[name] = DocumentsContract.buildDocumentUriUsingTree(uri, it.getString(1))
            }
        }
        return files
    }

    override fun folder(name: String, create: Boolean): BridgeFolder {
        val child = entries()[name] ?: run {
            check(create)
            val created = checkNotNull(DocumentsContract.createDocument(resolver, uri, Document.MIME_TYPE_DIR, name))
            check(entries()[name] == created)
            created
        }
        return BridgeFolder(resolver, child)
    }

    override fun read(file: Uri) = checkNotNull(resolver.openInputStream(file))

    override fun write(name: String, type: String, open: () -> InputStream, expected: BridgePage) {
        val created = checkNotNull(DocumentsContract.createDocument(resolver, uri, "image/" + type, name))
        checkNotNull(resolver.query(created, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)).use {
            check(it.moveToFirst() && it.getString(0) == name)
        }
        checkNotNull(resolver.openOutputStream(created)).use { out ->
            check(open().hashCopy(out).first == expected.hash)
        }
        check(read(created).hashCopy().first == expected.hash)
    }
}

internal fun InputStream.hashCopy(out: OutputStream? = null): Pair<String, Long> = use {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(65536)
    var size = 0L
    while (true) {
        val count = it.read(buffer)
        if (count < 0) break
        size += count
        check(size <= 48L * 1024 * 1024)
        digest.update(buffer, 0, count)
        out?.write(buffer, 0, count)
    }
    digest.digest().toHexString() to size
}

internal fun describePage(open: () -> InputStream): BridgePage {
    val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open().use { BitmapFactory.decodeStream(it, null, info) }
    val type = info.outMimeType?.removePrefix("image/") ?: error("format")
    check(type in setOf("jpeg", "png", "webp"))
    check(info.outWidth > 0 && info.outHeight > 0 && info.outWidth.toLong() * info.outHeight <= 48000000)
    val (hash, size) = open().hashCopy()
    return BridgePage(hash, info.outWidth, info.outHeight, size, type)
}

internal fun verifiedOutput(file: File, original: BridgePage): String {
    val actual = describePage(file::inputStream)
    check(actual.width == original.width && actual.height == original.height)
    file.inputStream().buffered().use { input ->
        when (actual.format) {
            "png" -> {
                val data = java.io.DataInputStream(input)
                data.readLong()
                val buffer = ByteArray(16384)
                while (true) {
                    val length = data.readInt()
                    check(length in 0..file.length().toInt())
                    val crc = CRC32()
                    val tag = ByteArray(4)
                    data.readFully(tag)
                    crc.update(tag)
                    var remaining = length
                    while (remaining > 0) {
                        val chunk = minOf(buffer.size, remaining)
                        data.readFully(buffer, 0, chunk)
                        crc.update(buffer, 0, chunk)
                        remaining -= chunk
                    }
                    check(crc.value.toInt() == data.readInt())
                    if (tag.decodeToString() == "IEND") break
                }
                check(input.read() == -1)
            }
            "jpeg" -> java.io.RandomAccessFile(file, "r").use {
                it.seek(file.length() - 2)
                check(it.readUnsignedShort() == 0xffd9)
            }
            "webp" -> {
                val data = java.io.DataInputStream(input)
                data.readInt()
                check(Integer.reverseBytes(data.readInt()) + 8L == actual.bytes)
            }
        }
    }
    val options = BitmapFactory.Options().apply {
        while (actual.width.toLong() * actual.height / inSampleSize.coerceAtLeast(
                1,
            ) / inSampleSize.coerceAtLeast(1) > 4000000
        ) {
            inSampleSize = inSampleSize.coerceAtLeast(1) * 2
        }
    }
    checkNotNull(BitmapFactory.decodeFile(file.path, options)).recycle()
    return actual.hash
}

internal fun pageStem(index: Int) = (index + 1).toString().padStart(4, '0')

internal fun outputMap(names: Set<String>, count: Int): Map<Int, String> {
    val mapped = mutableMapOf<Int, String>()
    for (name in names) {
        if (name == ".nomedia") continue
        check(name.substringAfterLast('.').lowercase() in setOf("png", "jpg", "jpeg", "webp"))
        val stem = name.substringBeforeLast('.')
        val index = stem.toInt() - 1
        check(index in 0 until count && stem == pageStem(index) && index !in mapped)
        mapped[index] = name
    }
    return mapped
}

internal suspend fun verifySources(pages: List<ReaderPage>, expected: List<BridgePage>) {
    check(pages.isNotEmpty() && pages.size == expected.size)
    pages.forEachIndexed { index, page ->
        currentCoroutineContext().ensureActive()
        check(page.index == index && checkNotNull(page.stream)().hashCopy().first == expected[index].hash)
    }
}
