package eu.kanade.tachiyomi.ui.novel

import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ChapterAudioTest {
    @Test
    fun maintainOffsetThroughPunctuationAndRepeatedWords() {
        val text = "🎵 First sentence. “Mùa xuân!” " + "Wind and rain. ".repeat(30)
        val offset = text.indexOf("xuân")
        val parts = spokenParts(5, text, offset)
        parts.first().start shouldBe offset
        parts.first().text.startsWith("xuân") shouldBe true
        parts.all {
            it.line == 5 && text.startsWith(it.text, it.start) && it.text.toByteArray().size <= 120
        } shouldBe true
        parts.map { it.start }.distinct().size shouldBe parts.size
    }

    @Test
    fun separateModelSpeakerAndTextAcrossRestarts(@TempDir folder: File) {
        val cache = ChapterAudio(File(folder, "audio"))
        cache.inspect()
        val clip = cache.file("model", 0, "Private")
        clip.name.contains("Private") shouldBe false
        val temp = File(folder, "new.wav").apply { writeBytes(ByteArray(80)) }
        cache.store(temp, clip, 1L) shouldBe false
        cache.store(temp, clip, 300_000_000L) shouldBe true
        val reopened = ChapterAudio(File(folder, "audio"))
        reopened.inspect()
        reopened.file("model", 0, "Private").length() shouldBe 80L
        reopened.file("other", 0, "Private") shouldNotBe clip
        reopened.file("model", 1, "Private") shouldNotBe clip
        reopened.file("model", 0, "Edited") shouldNotBe clip
        reopened.clear() shouldBe true
        clip.exists() shouldBe false
    }
}
