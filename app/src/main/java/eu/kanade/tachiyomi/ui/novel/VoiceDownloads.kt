package eu.kanade.tachiyomi.ui.novel

import android.content.Context
import android.os.StatFs
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.ui.reader.translation.matchesDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

@Serializable
internal data class NeuralVoice(
    val name: String,
    val language: String,
    val revision: String,
    val bytes: Long,
    val digest: String,
    val tokens: String,
) {
    val title get() = Locale.forLanguageTag(language).displayLanguage
    val repository get() = "https://huggingface.co/csukuangfj/vits-mms-$name"

    fun directory(context: Context) = File(context.noBackupFilesDir, "voices/$name")
}

internal data class VoiceState(
    val catalog: List<NeuralVoice> = emptyList(),
    val installed: Set<NeuralVoice> = emptySet(),
    val active: NeuralVoice? = null,
    val progress: Float = 0f,
    val failed: Boolean = false,
)

internal class VoiceDownloads(private val context: Context, private val scope: CoroutineScope) {
    private val mutable = MutableStateFlow(VoiceState())
    val state = mutable.asStateFlow()
    private var job: Job? = null
    private val client by lazy {
        OkHttpClient.Builder().followSslRedirects(false).readTimeout(60, TimeUnit.SECONDS).build()
    }

    init {
        scope.launch(Dispatchers.IO) {
            val catalog = context.resources.openRawResource(R.raw.novel_voices).bufferedReader().use {
                Json.decodeFromString<List<NeuralVoice>>(it.readText())
            }
            mutable.value = VoiceState(
                catalog = catalog.sortedBy { it.title },
                installed = catalog.filterTo(mutableSetOf()) { it.directory(context).isDirectory },
            )
        }
    }

    fun cancel() {
        job?.cancel()
    }

    fun update(voice: NeuralVoice, remove: Boolean = false) {
        if (job?.isActive == true) return
        mutable.update { it.copy(active = voice, progress = 0f, failed = false) }
        job = scope.launch(Dispatchers.IO) {
            val destination = voice.directory(context)
            val staging = File(destination.parentFile, "download")
            try {
                if (remove) {
                    check(destination.deleteRecursively())
                    mutable.update { it.copy(installed = it.installed - voice) }
                } else {
                    check(staging.deleteRecursively() && staging.mkdirs())
                    check(StatFs(staging.path).availableBytes > voice.bytes + 128_000_000)
                    download(voice, File(staging, "tokens.txt"), voice.tokens, 16_384)
                    download(voice, File(staging, "model.onnx"), voice.digest, voice.bytes)
                    check(staging.renameTo(destination))
                    mutable.update { it.copy(installed = it.installed + voice) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutable.update { it.copy(failed = true) }
            } finally {
                staging.deleteRecursively()
                mutable.update { it.copy(active = null) }
            }
        }
    }

    private suspend fun download(voice: NeuralVoice, file: File, expected: String, limit: Long) {
        val url = "${voice.repository}/resolve/${voice.revision}/${file.name}"
        client.newCall(Request.Builder().url(url).build()).awaitSuccess().use { response ->
            val input = response.body.byteStream()
            file.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var written = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    written += count
                    check(written <= limit)
                    output.write(buffer, 0, count)
                    if (limit == voice.bytes && written % 1_000_000 < count) {
                        mutable.update { it.copy(progress = written.toFloat() / limit) }
                    }
                }
            }
        }
        check(file.matchesDigest(expected))
    }
}
