package eu.kanade.tachiyomi.ui.novel

import android.content.Context
import android.os.ParcelFileDescriptor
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
import mihon.core.archive.ArchiveReader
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
    val piper get() = name.startsWith("en_")
    val multiple get() = name == "en_US-libritts_r-medium"
    val title get() = when {
        multiple -> "Piper · English (US) · LibriTTS-R · 82 MB"
        piper -> "Piper · English (UK) · Alba · 67 MB"
        else -> "MMS · " + Locale.forLanguageTag(language).displayLanguage
    }
    val card get() = if (piper) {
        val locale = name.substringBefore('-')
        val speaker = name.substringAfter('-').substringBefore('-')
        "https://huggingface.co/rhasspy/piper-voices/blob/main/en/$locale/$speaker/medium/MODEL_CARD"
    } else {
        "https://huggingface.co/facebook/mms-tts-$name"
    }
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
                catalog = catalog.sortedWith(compareByDescending<NeuralVoice> { it.piper }.thenBy { it.title }),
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
                    if (voice.piper) {
                        val archive = File(staging, "pack")
                        download(voice, archive, voice.digest, voice.bytes)
                        voice.unpack(archive, staging, currentCoroutineContext()[Job]!!)
                        check(archive.delete())
                    } else {
                        download(voice, File(staging, "tokens.txt"), voice.tokens, 16_384)
                        download(voice, File(staging, "model.onnx"), voice.digest, voice.bytes)
                    }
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
        val url = if (voice.piper) {
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-${voice.name}.tar.bz2"
        } else {
            "${voice.repository}/resolve/${voice.revision}/${file.name}"
        }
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

internal fun NeuralVoice.unpack(archive: File, staging: File, job: Job) {
    val prefix = "vits-piper-$name/"
    var remaining = 125_000_000L
    val buffer = ByteArray(65536)
    ParcelFileDescriptor.open(archive, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
        ArchiveReader(descriptor).use { reader ->
            reader.forEachFile { path, stream ->
                require(path.startsWith(prefix))
                val relative = path.removePrefix(prefix)
                val file = when {
                    relative == "$name.onnx" -> File(staging, "model.onnx")
                    relative in listOf("tokens.txt", "MODEL_CARD") || relative.startsWith("espeak-ng-data/") ->
                        File(staging, relative)
                    else -> return@forEachFile
                }
                require(file.canonicalPath.startsWith(staging.canonicalPath + "/") && !file.exists())
                file.parentFile?.mkdirs()
                file.outputStream().use { output ->
                    while (true) {
                        job.ensureActive()
                        val count = stream.read(buffer)
                        if (count < 0) break
                        remaining -= count
                        check(remaining >= 0)
                        output.write(buffer, 0, count)
                    }
                }
            }
        }
    }
    check(listOf("model.onnx", "tokens.txt", "espeak-ng-data/en_dict").all { File(staging, it).length() > 0 })
}
