package eu.kanade.tachiyomi.ui.reader.translation

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.google.mlkit.nl.translate.TranslateLanguage
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import mihon.core.metro.AppCoroutineScope
import java.io.File
import java.security.KeyStore
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal enum class LocalStyle { DEFAULT, PRECISE, EXPRESSIVE }

@Serializable
internal enum class TranslationMode { PAGE, READING, CHAPTER }

internal enum class OcrEngine { ML_KIT, TESSERACT, CLOUD_VISION, HYBRID, OCR_SPACE }

internal enum class ComicLayout(val language: String?) {
    AUTO(null),
    VERTICAL("ja"),
    MANHUA("zh"),
    MANHWA("ko"),
    HORIZONTAL("en"),
}

internal enum class Provider {
    ML_KIT,
    LOCAL,
    GOOGLE,
    MY_MEMORY,
    DEEPL,
    LIBRE,
    GEMINI,
    AZURE,
    OPEN_AI,
    ;

    val online get() = this != ML_KIT && this != LOCAL
    val needsKey get() = this in setOf(DEEPL, AZURE, GEMINI)
    val customUrl get() = this == LIBRE || this == OPEN_AI
    val hasModel get() = this == GEMINI || this == OPEN_AI
    val configurable get() = needsKey || customUrl
}

@Serializable
internal data class TranslationServer(
    val endpoint: String = "",
    val model: String = "",
    val token: String = "",
    val region: String = "",
)

@Serializable
internal data class TranslationOptions(
    val source: String = "auto",
    val target: String = "en",
    val mode: TranslationMode = TranslationMode.READING,
    val ahead: Int = 0,
    val primary: Provider = Provider.ML_KIT,
    val fallback: Provider? = null,
    val localModel: String = "",
    val localStyle: LocalStyle = LocalStyle.DEFAULT,
    val servers: Map<Provider, TranslationServer> = emptyMap(),
    val prompt: String = "",
    val ocr: OcrEngine = OcrEngine.ML_KIT,
    val layout: ComicLayout = ComicLayout.AUTO,
    val highDetail: Boolean = false,
    val checkOcr: Boolean = false,
    val spaceKey: String = "",
    val visionKey: String = "",
    val paragraphs: Int = 1,
    val wifiOnly: Boolean = false,
    val chargingOnly: Boolean = false,
    val comicFont: ComicFont = ComicFont.AUTO,
) {
    val ocrLanguage get() = source.takeUnless { it == "auto" } ?: layout.language
    val tesseractModel get() = tessLanguage(ocrLanguage.orEmpty(), layout == ComicLayout.VERTICAL)
    val hasVisionKey get() = visionKey.isNotBlank() && visionKey.all { it.code in 33..126 }

    fun config(engine: Provider): TranslationServer = servers[engine] ?: when (engine) {
        Provider.OPEN_AI -> TranslationServer(endpoint = "http://127.0.0.1:8080/v1/chat/completions")
        Provider.GEMINI -> TranslationServer(model = "gemini-2.5-flash")
        Provider.LIBRE -> TranslationServer(endpoint = "http://127.0.0.1:5000/translate")
        else -> TranslationServer()
    }

    fun configured(engine: Provider): Boolean {
        val server = config(engine)
        return when {
            engine == Provider.LOCAL -> LocalModel.validId(localModel)
            engine.customUrl -> server.isValid(requireModel = engine.hasModel)
            engine.needsKey -> server.token.isNotBlank() && server.token.all { it.code in 33..126 } &&
                (!engine.hasModel || server.model.isNotBlank()) &&
                (engine != Provider.AZURE || server.region.isNotBlank())
            else -> true
        }
    }
}

@Inject
@SingleIn(AppScope::class)
class TranslationSettings(context: Context, @AppCoroutineScope scope: CoroutineScope) {
    private val settingsFile by lazy { AtomicFile(File(context.noBackupFilesDir, "reader-translation")) }
    private val mutableOptions = MutableStateFlow<TranslationOptions?>(null)
    private val lock = Mutex()
    internal val options = mutableOptions.asStateFlow()
    internal val ocrDirectory = File(context.noBackupFilesDir, "reader-ocr")
    internal val models by lazy { LocalModels(context, scope) }

    private val novelFile by lazy { AtomicFile(File(context.noBackupFilesDir, "novel-translation")) }
    private val mutableNovel = MutableStateFlow<TranslationOptions?>(null)
    internal val novel = mutableNovel.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            val language = TranslateLanguage.fromLanguageTag(Locale.getDefault().language) ?: "en"
            mutableNovel.value = read(novelFile)
            mutableOptions.value = read(settingsFile) ?: TranslationOptions(target = language)
        }
    }

    private fun read(file: AtomicFile): TranslationOptions? = try {
        val bytes = file.readFully()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        val data = cipher.doFinal(bytes, 12, bytes.size - 12)
        Json.decodeFromString<TranslationOptions>(data.decodeToString())
    } catch (_: Exception) {
        null
    }

    internal suspend fun save(options: TranslationOptions, forNovel: Boolean = false) = withContext(Dispatchers.IO) {
        val file = if (forNovel) novelFile else settingsFile
        lock.withLock {
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.ENCRYPT_MODE, key())
                val bytes = cipher.doFinal(Json.encodeToString(options).encodeToByteArray())
                val stream = file.startWrite()
                try {
                    stream.write(cipher.iv)
                    stream.write(bytes)
                    file.finishWrite(stream)
                } catch (e: Exception) {
                    file.failWrite(stream)
                    throw e
                }
                if (forNovel) mutableNovel.value = options else mutableOptions.value = options
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun key(): SecretKey {
        val alias = "reader-translation"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }
}
