package eu.kanade.tachiyomi.ui.novel

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import androidx.test.platform.app.InstrumentationRegistry
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.reader.translation.matchesDigest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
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
            val start = android.os.SystemClock.elapsedRealtime()
            val model = OfflineTtsModelConfig(vits = config, numThreads = 2)
            val engine = OfflineTts(null, OfflineTtsConfig(model = model))
            try {
                val loaded = android.os.SystemClock.elapsedRealtime()
                val audio = engine.generate("Hello.", 0, 1f)
                val ready = android.os.SystemClock.elapsedRealtime()
                File(context.cacheDir, "alba-timing.txt").writeText(
                    "load_ms=${loaded - start} synthesis_ms=${ready - loaded} samples=${audio.samples.size}",
                )
                assertTrue(audio.samples.size > 1000 && audio.samples.any { it > 0.01f })
                val testVoice = voice.copy(digest = UUID.randomUUID().toString())
                val clips = ChapterAudio(File(context.noBackupFilesDir, "speech-clips"))
                clips.inspect()
                val file = clips.file(testVoice.digest, 0, "Hello.")
                try {
                    assertTrue(audio.save(file.path))
                    playCached(context, testVoice)
                } finally {
                    file.delete()
                }
            } finally {
                engine.release()
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private suspend fun playCached(context: Context, voice: NeuralVoice) = withContext(Dispatchers.Main) {
        val bound = CompletableDeferred<NovelSpeechService>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                bound.complete((service as NovelSpeechService.LocalBinder).service)
            }

            override fun onServiceDisconnected(name: ComponentName) = Unit
        }
        val intent = Intent(context, NovelSpeechService::class.java)
        check(context.bindService(intent, connection, Context.BIND_AUTO_CREATE))
        try {
            withTimeout(3.minutes) {
                val service = bound.await()
                try {
                    val settings = SpeechOptions(saveAudio = true, translated = true)
                    service.start(listOf("Original"), 0, "en", settings, voice, from = 6) { "Skip. Hello." }
                    check(service.playing)
                    service.pause()
                    service.changeRate(1.2f)
                    service.resume()
                    while (service.playing) delay(100)
                    check(service.problem == null && service.line == null && service.rate == 1.2f)
                } finally {
                    service.stop()
                }
            }
        } finally {
            context.unbindService(connection)
        }
    }
}
