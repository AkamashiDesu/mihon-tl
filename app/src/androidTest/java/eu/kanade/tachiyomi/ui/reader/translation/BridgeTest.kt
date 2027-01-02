package eu.kanade.tachiyomi.ui.reader.translation

import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import eu.kanade.tachiyomi.ui.reader.loader.ArchivePageLoader
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import mihon.core.archive.ArchiveReader
import org.junit.Test
import tachiyomi.domain.chapter.model.Chapter
import tachiyomi.domain.manga.model.Manga
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.time.Duration.Companion.minutes

private class FakeTree(val dir: File) : BridgeTree {
    override fun entries() = checkNotNull(dir.listFiles()).associate { it.name to Uri.fromFile(it) }
    override fun read(file: Uri) = File(checkNotNull(file.path)).inputStream()
    override fun folder(name: String, create: Boolean): BridgeTree {
        val target = File(dir, name)
        if (create) target.mkdirs()
        check(target.isDirectory)
        return FakeTree(target)
    }
    override fun write(name: String, type: String, open: () -> InputStream, expected: BridgePage) {
        val file = File(dir, name)
        check(file.createNewFile())
        file.outputStream().use { check(open().hashCopy(it).first == expected.hash) }
    }
}

class BridgeTest {
    @Test
    fun downloadedArchiveAndFolderRoundTrip() = runTest(timeout = 4.minutes) {
        withContext(Dispatchers.IO) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val home = File(context.cacheDir, UUID.randomUUID().toString()).apply { mkdirs() }
            val book = Manga.create().copy(id = 3, url = "/book", title = "Sample")
            val chapter = Chapter.create().copy(mangaId = 3, id = 9, url = "/chapter", name = "Nine")
            fun picture(file: File, width: Int, color: Int) {
                val bitmap = Bitmap.createBitmap(width, 120, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(color)
                file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                bitmap.recycle()
            }
            try {
                val files = (1..3).map { number ->
                    File(home, "$number.png").apply { picture(this, 100 + number, 0xff112233.toInt()) }
                }
                val cbz = File(home, "comic.cbz")
                ZipOutputStream(cbz.outputStream()).use { zip ->
                    for (file in files.reversed()) {
                        zip.putNextEntry(ZipEntry(file.name))
                        zip.write(file.readBytes())
                        zip.closeEntry()
                    }
                }
                val originals = files.mapIndexed { i, f -> ReaderPage(i) { f.inputStream() } }
                var revoked = false
                fun instance() = FolderBridge(context, this, { job, action ->
                    if (job.item.chapterId == 9L) {
                        val archive = ParcelFileDescriptor.open(cbz, ParcelFileDescriptor.MODE_READ_ONLY).use {
                            ArchiveReader(it)
                        }
                        val loader = ArchivePageLoader(archive)
                        try {
                            action(loader.getPages())
                        } finally {
                            loader.recycle()
                        }
                    } else {
                        action(originals)
                    }
                }, File(home, "private"), false, {
                    check(!revoked)
                    FakeTree(File(home, "shared"))
                })
                var bridge = instance()
                bridge.configure("test", false)
                bridge.afterDownload(book, chapter)
                check(bridge.state.value.jobs.isEmpty())
                bridge.configure("test", true)
                repeat(2) { bridge.afterDownload(book, chapter) }
                bridge.drain()
                fun job() = bridge.state.value.jobs.first()
                check(bridge.state.value.jobs.single().ready)
                val shared = File(home, "shared/" + job().folder)
                val results = File(shared, "Results")
                files.forEachIndexed { i, f ->
                    check(f.readBytes().contentEquals(File(shared, "Source/" + pageStem(i) + ".png").readBytes()))
                }
                bridge.pause(job())
                picture(File(results, "0001.png"), 101, 0xffabcdef.toInt())
                bridge.drain()
                check(job().paused && job().found == 0)
                bridge.pause(job())
                bridge = instance()
                bridge.drain()
                check(job().found == 1 && !job().complete)
                revoked = true
                bridge.drain()
                check(job().issue)
                revoked = false
                picture(File(results, "0002.png"), 102, 0xffabcdef.toInt())
                val last = File(results, "0003.png")
                picture(last, 300, 0xffabcdef.toInt())
                bridge.drain()
                check(job().issue && !job().complete)
                last.writeBytes(last.readBytes().copyOf(42))
                bridge.drain()
                check(!job().complete)
                picture(last, 103, 0xffabcdef.toInt())
                val duplicate = File(results, "0003.jpg")
                last.copyTo(duplicate)
                bridge.drain()
                check(job().issue && !job().complete)
                duplicate.delete()
                bridge.drain()
                check(job().complete)
                val rendered = bridge.rendered(job(), originals)
                val page = originals.first()
                val loaded = ReaderChapter(chapter)
                loaded.state = ReaderChapter.State.Loaded(originals)
                originals.forEach { it.chapter = loaded }
                val editions = ReaderEditions(ReaderTranslation(this) { error("unexpected translation") })
                editions.select(page)
                editions.resolve(loaded, originals, rendered)
                check(editions.showing.value == true)
                check(checkNotNull(page.displayStream)().hashCopy().first == job().hashes.first())
                editions.switch()
                check(editions.showing.value == false)
                check(checkNotNull(page.displayStream)().hashCopy().first == job().pages.first().hash)
                bridge.enqueue(book, chapter.copy(id = 10, url = "/other"))
                bridge.drain()
                check(bridge.state.value.jobs.last().ready && !bridge.state.value.jobs.last().complete)
                picture(files.first(), 101, 0xffabcdef.toInt())
                check(runCatching { bridge.rendered(job(), originals) }.isFailure)
                bridge.remove(job())
                check(!rendered.first().exists() && cbz.exists() && last.exists())
            } finally {
                home.deleteRecursively()
            }
        }
    }
}
