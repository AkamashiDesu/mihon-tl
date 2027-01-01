package eu.kanade.tachiyomi.ui.reader.translation

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.os.StatFs
import android.os.storage.StorageManager
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import eu.kanade.tachiyomi.network.awaitSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

internal data class ModelStorage(
    val supported: Boolean = false,
    val ram: Long = 0,
    val available: Long = 0,
    val installed: Set<LocalModel> = emptySet(),
    val partial: Map<LocalModel, Long> = emptyMap(),
    val active: LocalModel? = null,
    val failed: LocalModel? = null,
) {
    fun compatible(model: LocalModel) = supported && ram >= model.ramGb * 900_000_000L

    fun fits(model: LocalModel) = model in installed ||
        available >= model.bytes - partial.getOrDefault(model, 0L) + 512_000_000L

    val recommended get() = LocalModel.featured
        .filter { it.repo.startsWith("litert-community/") && compatible(it) && fits(it) }
        .maxByOrNull { it.ramGb }
}

internal class LocalModels(context: Context, private val scope: CoroutineScope) {
    private val app = context.applicationContext
    private val folder by lazy { File(app.noBackupFilesDir, "translation-models").apply { mkdirs() } }
    private val mutable = MutableStateFlow(ModelStorage())
    val storage = mutable.asStateFlow()
    private var job: Job? = null
    private val inference = Mutex()
    private var loaded: Pair<LocalModel, Engine>? = null
    private var idle: Job? = null
    private val client by lazy {
        OkHttpClient.Builder().followSslRedirects(false).readTimeout(60, TimeUnit.SECONDS).build()
    }

    private fun file(model: LocalModel) = File(folder, "${model.sha256}.litertlm")
    private fun cache(model: LocalModel) = File(app.cacheDir, "litert-${model.sha256}")
    private fun part(model: LocalModel) = File(folder, "${model.sha256}.part")

    private fun descriptor(model: LocalModel) = File(folder, "${model.sha256}.json")

    private val initialScan = scope.launch(Dispatchers.IO) { mutable.value = inspect() }

    private fun catalog(): List<LocalModel> {
        val saved = folder.listFiles().orEmpty().filter { it.extension == "json" }.mapNotNull { entry ->
            try {
                Json.decodeFromString<LocalModel>(entry.readText()).takeIf { it.sha256 == entry.nameWithoutExtension }
            } catch (_: Exception) {
                null
            }
        }
        return (LocalModel.featured + saved).distinctBy { it.sha256 }
    }

    private fun inspect(): ModelStorage {
        val info = ActivityManager.MemoryInfo()
        checkNotNull(app.getSystemService(ActivityManager::class.java)).getMemoryInfo(info)
        val storageManager = checkNotNull(app.getSystemService(StorageManager::class.java))
        val free = StatFs(folder.path).availableBytes
        val available = try {
            // Respect Android's reserve without counting space reclaimed from other apps' caches.
            minOf(free, storageManager.getAllocatableBytes(storageManager.getUuidForPath(folder)))
        } catch (_: IOException) {
            free
        }
        val models = catalog()
        return ModelStorage(
            supported = Process.is64Bit() && Build.SUPPORTED_64_BIT_ABIS.any { it == "arm64-v8a" || it == "x86_64" },
            ram = info.totalMem,
            available = available,
            installed = models.filterTo(mutableSetOf()) { file(it).length() == it.bytes },
            partial = models.associateWith { part(it).length() }.filterValues { it > 0 },
        )
    }

    fun refresh() {
        if (!initialScan.isCompleted || job?.isCompleted == false) return
        job = scope.launch(Dispatchers.IO) { mutable.value = inspect() }
    }

    fun fetch(model: LocalModel) = change(model) {
        val device = inspect()
        check(device.compatible(model) && device.fits(model))
        if (model in device.installed) return@change
        if (model !in LocalModel.featured) descriptor(model).writeText(Json.encodeToString(model))
        val temp = part(model)
        val offset = temp.length()
        if (offset < model.bytes) {
            val request = Request.Builder().url(model.url).apply {
                if (offset > 0) header("Range", "bytes=$offset-")
            }.build()
            client.newCall(request).awaitSuccess().use { response ->
                val resume = response.code == 206
                if (resume) check(response.header("Content-Range")?.startsWith("bytes $offset-") == true)
                val input = response.body.byteStream()
                FileOutputStream(temp, resume).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    var written = if (resume) offset else 0L
                    var last = written
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count == -1) break
                        written += count
                        check(written <= model.bytes)
                        output.write(buffer, 0, count)
                        if (written - last >= 2_000_000) {
                            last = written
                            mutable.update { it.copy(partial = it.partial + (model to written)) }
                        }
                    }
                }
            }
        }
        check(temp.length() == model.bytes)
        mutable.update { it.copy(partial = it.partial + (model to model.bytes)) }
        if (!temp.matchesDigest(model.sha256)) {
            check(temp.delete())
            error("Invalid model download")
        }
        check(temp.renameTo(file(model)))
    }

    fun cancel() {
        job?.cancel()
    }

    fun remove(model: LocalModel) = change(model) {
        inference.withLock {
            if (loaded?.first == model) unload()
            check(cache(model).deleteRecursively())
            for (item in listOf(part(model), file(model), descriptor(model))) {
                if (item.exists()) check(item.delete())
            }
        }
    }

    private fun change(model: LocalModel, action: suspend () -> Unit) {
        if (job?.isCompleted == false) return
        job = scope.launch(Dispatchers.IO) {
            initialScan.join()
            mutable.update { it.copy(active = model, failed = null) }
            var failed: LocalModel? = null
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = model
            } finally {
                mutable.value = inspect().copy(failed = failed)
            }
        }
    }

    private fun unload() {
        val engine = loaded?.second ?: return
        loaded = null
        engine.close()
    }

    private fun load(model: LocalModel): Engine {
        loaded?.let { if (it.first == model) return it.second }
        unload()
        val config = EngineConfig(
            modelPath = file(model).absolutePath,
            backend = Backend.CPU(),
            maxNumTokens = 2048,
            cacheDir = cache(model).apply { mkdirs() }.absolutePath,
        )
        val engine = Engine(config)
        engine.initialize()
        loaded = model to engine
        return engine
    }

    suspend fun translate(
        id: String,
        style: LocalStyle,
        prompts: List<String>,
        instruction: String = "",
        tokenLimit: Int = 1024,
    ): String {
        initialScan.join()
        return inference.withLock {
            val model = storage.value.installed.first { it.name == id }
            check(storage.value.compatible(model) && file(model).length() == model.bytes)
            idle?.cancel()
            try {
                val engine = load(model)
                // SmolLM3 needs its own system flag to return dialogue promptly on LiteRT-LM.
                val system = if (model.filename.startsWith("SmolLM3-", ignoreCase = true)) {
                    "/no_think\n$instruction".trim()
                } else {
                    instruction
                }
                val config = ConversationConfig(
                    systemInstruction = system.takeIf(String::isNotBlank)?.let { Contents.of(it) },
                    samplerConfig = when (style) {
                        LocalStyle.DEFAULT -> null
                        LocalStyle.PRECISE -> SamplerConfig(topK = 1, topP = 1.0, temperature = 0.1)
                        LocalStyle.EXPRESSIVE -> SamplerConfig(topK = 32, topP = 0.9, temperature = 0.7)
                    },
                    thinkingConfig = ThinkingConfig(enableThinking = false),
                    maxOutputToken = tokenLimit,
                )
                prompts.map { prompt ->
                    currentCoroutineContext().ensureActive()
                    engine.createConversation(config).use { chat ->
                        val answer = StringBuilder()
                        chat.sendMessageStream(prompt).collect { message ->
                            message.contents.contents.filterIsInstance<Content.Text>().forEach {
                                answer.append(it.text)
                            }
                        }
                        answer.toString().trim().also { check(it.isNotBlank()) }
                    }
                }.joinToString("\n\n")
            } catch (e: LinkageError) {
                throw IllegalStateException("Local runtime unavailable", e)
            } finally {
                // Reuse weights across page turns, but never retain a conversation or its text.
                idle = scope.launch(Dispatchers.IO) {
                    delay(45_000)
                    inference.withLock { unload() }
                }
            }
        }
    }
}

internal suspend fun File.matchesDigest(expected: String): Boolean {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(256 * 1024)
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count == -1) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().toHexString() == expected
}
