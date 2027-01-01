package eu.kanade.tachiyomi.ui.novel

import androidx.test.platform.app.InstrumentationRegistry
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.reader.translation.matchesDigest
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.UUID
import kotlin.time.Duration.Companion.minutes

class NarratorTest {
    @Test
    fun optionalAlbaFixture() = runTest(timeout = 20.minutes) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val archive = File(context.cacheDir, "p9alba")
        assumeTrue(archive.isFile)
        val catalog = context.resources.openRawResource(R.raw.novel_voices).bufferedReader().use {
            Json.decodeFromString<List<NeuralVoice>>(it.readText())
        }
        val voice = catalog.single { it.name == "en_GB-alba-medium" }
        assertTrue(archive.matchesDigest(voice.digest))
        val dir = File(context.cacheDir, UUID.randomUUID().toString())
        try {
            voice.unpack(archive, dir, checkNotNull(coroutineContext[Job]))
            val config = OfflineTtsVitsModelConfig(
                model = File(dir, "model.onnx").path,
                tokens = File(dir, "tokens.txt").path,
                dataDir = File(dir, "espeak-ng-data").path,
            )
            val engine = OfflineTts(null, OfflineTtsConfig(model = OfflineTtsModelConfig(vits = config)))
            try {
                val audio = engine.generate("Hello.", 0, 1f)
                assertTrue(audio.samples.size > 1000 && audio.samples.any { it > 0.01f })
            } finally {
                engine.release()
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
