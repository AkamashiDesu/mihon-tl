package eu.kanade.tachiyomi.ui.novel

import eu.kanade.tachiyomi.ui.reader.translation.ComicLayout
import eu.kanade.tachiyomi.ui.reader.translation.LocalStyle
import eu.kanade.tachiyomi.ui.reader.translation.OcrEngine
import eu.kanade.tachiyomi.ui.reader.translation.Provider
import eu.kanade.tachiyomi.ui.reader.translation.TranslationMode
import eu.kanade.tachiyomi.ui.reader.translation.TranslationOptions
import eu.kanade.tachiyomi.ui.reader.translation.instructions
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class NovelImportTest {
    @TempDir
    lateinit var root: File

    private fun epub() = File(root, "book.epub").also { file ->
        ZipOutputStream(file.outputStream()).use { archive ->
            fun entry(path: String, data: String) {
                archive.putNextEntry(ZipEntry(path))
                archive.write(data.encodeToByteArray())
                archive.closeEntry()
            }
            entry("META-INF/container.xml", """<container><rootfile full-path="OPS/pkg/book.opf"/></container>""")
            entry(
                "OPS/pkg/book.opf",
                """
                <package>
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>A &amp; B</dc:title><dc:creator>Lee</dc:creator><dc:language>fr</dc:language>
                  </metadata>
                  <manifest>
                    <item id="last" media-type="text/html" href="../end.html"/>
                    <item id="first" media-type="application/xhtml+xml" href="A+B%20one.xhtml#start"/>
                    <item id="toc" media-type="application/xhtml+xml" properties="nav" href="nav.xhtml"/>
                  </manifest>
                  <spine><itemref idref="toc"/><itemref idref="first"/><itemref idref="last"/></spine>
                </package>
                """.trimIndent(),
            )
            entry("OPS/end.html", "<div>Fin.</div>")
            entry(
                "OPS/pkg/A+B one.xhtml",
                "<h1>Opening</h1><script>ignore()</script><p>Hello <em>world</em>.<br/>Again</p><p>海<rt>umi</rt></p>",
            )
        }
    }

    @Test
    fun preservesSpineOrderMetadataRelativePathsAndVisibleProse() {
        val book = importNovel(epub(), "fallback", "id", root)
        book.title shouldBe "A & B"
        book.author shouldBe "Lee"
        book.language shouldBe "fr"
        book.sections shouldBe listOf("Opening", "Fin.")
        File(root, "0.txt").readLines() shouldBe listOf("Opening", "Hello world.", "Again", "海")
        File(root, "1.txt").readLines() shouldBe listOf("Fin.")
        Json.decodeFromString<Novel>(Json.encodeToString(book)) shouldBe book
    }

    @Test
    fun recognizesMultilingualHeadingsAndByteOrderMarks() {
        val input = File(root, "text.txt")
        for (charset in listOf(Charsets.UTF_8, Charsets.UTF_16BE, Charsets.UTF_16LE)) {
            val content = "\uFEFFChapter 1\r\nHello!\r\n\r\n第二章\nこんにちは\nChương 3\nXin chào"
            input.writeText(content, charset)
            val book = importNovel(input, "text", "id", root)
            book.sections shouldBe listOf("Chapter 1", "第二章", "Chương 3")
            File(root, "1.txt").readLines() shouldBe listOf("第二章", "こんにちは")
        }
    }

    @Test
    fun rejectsEmptyAndBinaryFiles() {
        val file = File(root, "data")
        for (value in listOf("  \n", "binary\u0000data")) {
            file.writeText(value)
            shouldThrow<IllegalArgumentException> { importNovel(file, "title", "id", root) }
        }
    }

    @Test
    fun preservesUnicodeAndBoundsLocalModelInput() {
        val text = "👋春が来た。".repeat(6500)
        val chunks = passages(text)
        chunks.joinToString("") shouldBe text
        chunks.all { it.encodeToByteArray().size <= 900 && it.endsWith("。") } shouldBe true
        val file = File(root, "text.txt").also { it.writeText(text.repeat(2)) }
        val book = importNovel(file, "name", "id", root)
        (book.sections.size > 1) shouldBe true
        book.sections.indices.flatMap { File(root, "$it.txt").readLines() }.joinToString("") shouldBe text.repeat(2)
    }

    @Test
    fun prioritizesVisiblePassagesAndBoundsReadAhead() {
        val mode = TranslationMode.READING
        nextPassage(100, 30, mode, emptySet()) shouldBe 30
        val done = (30..37).toSet()
        nextPassage(100, 30, mode, done) shouldBe null
        nextPassage(100, 31, mode, done) shouldBe 38
        nextPassage(100, 20, mode, done) shouldBe 20
        nextPassage(38, 30, TranslationMode.CHAPTER, done) shouldBe 0
        nextPassage(5, 4, TranslationMode.CHAPTER, (0..4).toSet()) shouldBe null
    }

    @Test
    fun ignoresImageOptionsButInvalidatesTranslationsAfterModelChanges() {
        val options = TranslationOptions(primary = Provider.LOCAL, localModel = "SMALL")
        val other = options.copy(ocr = OcrEngine.TESSERACT, layout = ComicLayout.VERTICAL, highDetail = true)
        other.novelProfile() shouldBe options.novelProfile()
        options.copy(localStyle = LocalStyle.PRECISE).novelProfile() shouldNotBe options.novelProfile()
        options.copy(target = "de").novelProfile() shouldNotBe options.novelProfile()
        val prompt = instructions("ja", "en", "", novel = true)
        prompt.contains("novel") shouldBe true
        prompt.contains("manga") shouldBe false
    }
}
