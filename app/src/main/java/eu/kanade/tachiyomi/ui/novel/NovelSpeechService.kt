package eu.kanade.tachiyomi.ui.novel

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Binder
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import eu.kanade.tachiyomi.util.system.notificationBuilder
import eu.kanade.tachiyomi.util.system.notificationManager
import eu.kanade.tachiyomi.util.system.notify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import tachiyomi.i18n.R
import java.io.File
import java.util.Locale

@Serializable
internal data class SpeechOptions(
    val engine: String = "",
    val voice: String = "",
    val neural: String = "",
    val speaker: Int = 0,
    val speed: Float = 1f,
    val pitch: Float = 1f,
    val minutes: Int = 0,
    val translated: Boolean = false,
    val saveAudio: Boolean = false,
)

internal class NovelSpeechService : Service() {
    inner class LocalBinder : Binder() {
        val service get() = this@NovelSpeechService
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audio by lazy { checkNotNull(getSystemService(AudioManager::class.java)) }
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener { if (it < 0 && playing) pause() }
        .build()
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (playing) pause()
        }
    }
    private var tts: TextToSpeech? = null
    private var loadedEngine: String? = null
    private var ready = CompletableDeferred<Boolean>()
    private var offset = 0
    private var nextSection: (suspend () -> List<String>?)? = null
    var previewing by mutableStateOf(false)
    var rate by mutableFloatStateOf(1f)
        private set

    private var outputPlayer: MediaPlayer? = null

    fun changeRate(value: Float) {
        val player = outputPlayer
        if (playing && player != null) {
            try {
                player.playbackParams = player.playbackParams.setSpeed(value)
                rate = value
                options = options.copy(speed = value)
                return
            } catch (_: IllegalStateException) {
                // Restart the current chunk if the device cannot change speed in place.
            }
        }
        val active = playing
        if (active) pause()
        rate = value.coerceIn(0.5f, 2f)
        options = options.copy(speed = rate)
        if (active) resume()
    }

    private var utterance = 0L
    private val inference = Mutex()
    private val clips by lazy { ChapterAudio(File(noBackupFilesDir, "speech-clips")) }
    private var warmed: Pair<String, OfflineTts>? = null
    private var expiry: Job? = null
    var preparation by mutableStateOf<Pair<Int, Int>?>(null)
        private set
    var full by mutableStateOf(false)
        private set
    var cleared by mutableStateOf(false)
        private set

    fun clearAudio() {
        stop()
        scope.launch {
            cleared = withContext(Dispatchers.IO) { inference.withLock { clips.clear() } }
        }
    }

    private var playback: Job? = null
    private var timer: Job? = null
    private var text: List<String> = emptyList()
    private var translation: ((Int) -> String?)? = null
    private var language = ""
    private var neural: NeuralVoice? = null
    private var options = SpeechOptions()
    var engines by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    var voices by mutableStateOf<List<Voice>>(emptyList())
        private set
    var line by mutableStateOf<Int?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var problem by mutableStateOf<Int?>(null)
    val length get() = text.size

    override fun onBind(intent: Intent) = LocalBinder()

    override fun onCreate() {
        super.onCreate()
        notificationManager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.novel_listen), NotificationManager.IMPORTANCE_LOW),
        )
        ContextCompat.registerReceiver(
            this,
            noisy,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    fun discover(engine: String) {
        if (loadedEngine == engine && tts != null) return
        tts?.shutdown()
        loadedEngine = engine
        voices = emptyList()
        val init = CompletableDeferred<Boolean>()
        ready = init
        val speech = TextToSpeech(
            applicationContext,
            { code -> val _ = init.complete(code == TextToSpeech.SUCCESS) },
            engine.ifEmpty { null },
        )
        tts = speech
        scope.launch {
            val ok = init.await()
            if (tts !== speech) return@launch
            engines = speech.engines.orEmpty().associate { it.name to it.label }
            if (!ok) return@launch
            val available = withContext(Dispatchers.IO) {
                speech.voices.orEmpty().filter {
                    !it.isNetworkConnectionRequired &&
                        TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
                }.sortedBy { it.locale.displayName }.sortedByDescending { it.locale.language == "en" }
            }
            if (tts === speech) voices = available
        }
    }

    fun start(
        lines: List<String>,
        at: Int,
        locale: String,
        settings: SpeechOptions,
        voice: NeuralVoice?,
        from: Int = 0,
        advance: (suspend () -> List<String>?)? = null,
        preview: Boolean = false,
        translated: (Int) -> String?,
    ) {
        stop()
        if (at !in lines.indices) return
        problem = null
        cleared = false
        full = false
        previewing = preview
        text = lines
        nextSection = advance
        rate = settings.speed
        offset = from
        translation = if (settings.translated) translated else null
        language = locale
        options = settings
        neural = voice
        line = at
        if (voice == null) discover(settings.engine)
        resume()
    }

    fun pause() {
        utterance++
        playing = false
        playback?.cancel()
        playback = null
        tts?.stop()
        audio.abandonAudioFocusRequest(focus)
        if (line != null) notify(NOTIFICATION, notification())
    }

    fun stop() {
        preparation = null
        previewing = false
        line = null
        pause()
        timer?.cancel()
        timer = null
        text = emptyList()
        translation = null
        nextSection = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    fun skip(step: Int) {
        val next = (line ?: return) + step
        if (next !in text.indices) return
        val wasPlaying = playing
        pause()
        offset = 0
        line = next
        if (wasPlaying) resume() else notify(NOTIFICATION, notification())
    }

    fun resume() {
        val first = line ?: return
        if (playing) return
        playing = true
        try {
            startForegroundService(Intent(this, NovelSpeechService::class.java))
            startForeground(NOTIFICATION, notification())
            check(audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        } catch (_: Exception) {
            problem = R.string.novel_speech_error
            stop()
            return
        }
        if (options.minutes > 0 && timer == null) {
            timer = scope.launch {
                delay(options.minutes * 60_000L)
                stop()
            }
        }
        playback = scope.launch {
            try {
                val model = neural
                if (model == null) {
                    val speech = checkNotNull(tts)
                    check(withTimeoutOrNull(30_000) { ready.await() } == true)
                    val selected = withContext(Dispatchers.IO) {
                        val available = speech.voices.orEmpty().filter {
                            !it.isNetworkConnectionRequired &&
                                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
                        }
                        val locale = Locale.forLanguageTag(language)
                        if (options.voice.isNotEmpty()) {
                            available.find { it.name == options.voice }
                        } else {
                            val preferred = locale.language.ifBlank { Locale.getDefault().language }
                            val country = locale.country.ifBlank { Locale.getDefault().country }
                            available.filter { it.locale.language == preferred }.maxWithOrNull(
                                compareBy<Voice> { it.quality }
                                    .thenBy { it.locale.country.isNotEmpty() }
                                    .thenBy { it.locale.country == country },
                            )
                        }
                    }
                    if (selected == null) {
                        problem = R.string.novel_no_voice
                    } else {
                        check(speech.setVoice(selected) == TextToSpeech.SUCCESS)
                        speech.setAudioAttributes(attributes)
                        speech.setSpeechRate(options.speed)
                        speech.setPitch(options.pitch)
                        narrate(first) { speak(speech, it) }
                    }
                } else {
                    expiry?.cancel()
                    try {
                        inference.withLock { synthesize(first, model) }
                    } finally {
                        expiry = scope.launch(Dispatchers.IO) {
                            delay(45_000)
                            inference.withLock { unload() }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                problem = R.string.novel_speech_error
            } catch (_: LinkageError) {
                problem = R.string.novel_speech_error
            } finally {
                if (currentCoroutineContext()[Job]?.isActive == true) stop()
            }
        }
    }

    private suspend fun narrate(first: Int, output: suspend (String) -> Unit) {
        var beginning = first
        while (true) {
            for (index in beginning until text.size) {
                currentCoroutineContext().ensureActive()
                val passage = if (options.translated) translation?.invoke(index) else text[index]
                if (passage == null) {
                    problem = R.string.novel_not_ready
                    return
                }
                line = index
                notify(NOTIFICATION, notification())
                var cursor = offset.coerceIn(0, passage.length)
                for (chunk in passages(passage.substring(cursor), 260)) {
                    offset = passage.indexOf(chunk, cursor).also { check(it >= 0) }
                    cursor = offset + chunk.length
                    output(chunk)
                }
                offset = 0
            }
            text = nextSection?.invoke() ?: return
            beginning = 0
        }
    }

    private suspend fun speak(speech: TextToSpeech, passage: String) {
        val generation = ++utterance
        val id = generation.toString()
        val base = offset
        val result = CompletableDeferred<Boolean>()
        speech.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onRangeStart(utteranceId: String, start: Int, end: Int, frame: Int) {
                if (id == utteranceId && start in passage.indices) {
                    scope.launch {
                        if (generation == utterance) offset = base + start
                    }
                }
            }

            override fun onStart(utteranceId: String) = Unit
            override fun onDone(utteranceId: String) {
                if (id == utteranceId) result.complete(true)
            }

            @Deprecated("Required by Android")
            override fun onError(utteranceId: String) {
                if (id == utteranceId) result.complete(false)
            }
        })
        check(speech.speak(passage, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.SUCCESS)
        // Some engines can disconnect mid-utterance without sending a terminal callback.
        while (withTimeoutOrNull(10_000) { result.await() } == null) {
            val speaking = withContext(Dispatchers.IO) { speech.isSpeaking }
            check(speaking || result.isCompleted)
        }
        check(result.await())
        utterance++
    }

    private fun unload() {
        warmed?.second?.release()
        warmed = null
    }

    private fun engine(model: NeuralVoice): OfflineTts {
        warmed?.takeIf { it.first == model.digest }?.let { return it.second }
        unload()
        val directory = model.directory(this)
        val config = OfflineTtsConfig(
            model = OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(
                    model = File(directory, "model.onnx").path,
                    dataDir = if (model.piper) File(directory, "espeak-ng-data").path else "",
                    tokens = File(directory, "tokens.txt").path,
                ),
                numThreads = if (model.multiple) 1 else 2,
            ),
        )
        return OfflineTts(null, config).also { warmed = model.digest to it }
    }

    private data class ReadyClip(
        val part: SpokenPart,
        val file: File,
        val started: CompletableDeferred<Unit>? = null,
    )

    private suspend fun synthesize(first: Int, model: NeuralVoice) {
        val save = options.saveAudio && !previewing
        val speaker = if (model.multiple) options.speaker.coerceIn(0, 903) else 0
        val temporary = File(cacheDir, "speech-buffer")
        withContext(Dispatchers.IO) {
            temporary.deleteRecursively()
            check(temporary.mkdirs())
            if (save) clips.inspect()
        }
        try {
            var beginning = first
            while (true) {
                val start = offset
                val lines = text
                val lookup = translation
                val snapshot = if (lookup == null) lines else lines.indices.map { lookup(it) }
                val parts = withContext(Dispatchers.Default) {
                    buildList {
                        for (i in beginning until snapshot.size) {
                            val passage = snapshot[i] ?: break
                            addAll(spokenParts(i, passage, if (i == beginning) start else 0))
                        }
                    }
                }
                coroutineScope {
                    val queue = Channel<ReadyClip>(Channel.UNLIMITED)
                    launch {
                        for ((i, part) in parts.withIndex()) {
                            val clip = withContext(Dispatchers.IO) {
                                val target = clips.file(model.digest, speaker, part.text)
                                if (save && target.length() > 44) return@withContext target
                                val file = File(temporary, "$i.wav")
                                val audio = engine(model).generate(part.text, speaker, 1f)
                                currentCoroutineContext().ensureActive()
                                check(audio.samples.isNotEmpty() && audio.save(file.path))
                                if (save && clips.store(file, target, android.os.StatFs(file.path).availableBytes)) {
                                    target
                                } else {
                                    file
                                }
                            }
                            if (save) {
                                preparation = i + 1 to parts.size
                                if (clip.parentFile == temporary) full = true
                            }
                            val started = if (clip.parentFile == temporary) CompletableDeferred<Unit>() else null
                            queue.send(ReadyClip(part, clip, started))
                            started?.await()
                        }
                        queue.close()
                    }
                    for ((part, clip, started) in queue) {
                        started?.complete(Unit)
                        offset = part.start
                        if (line != part.line) {
                            line = part.line
                            notify(NOTIFICATION, notification())
                        }
                        playFile(clip)
                        if (clip.parentFile == temporary) withContext(Dispatchers.IO) { clip.delete() }
                    }
                }
                if ((beginning until snapshot.size).any { snapshot[it] == null }) {
                    problem = R.string.novel_not_ready
                    return
                }
                text = nextSection?.invoke() ?: return
                offset = 0
                beginning = 0
            }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { temporary.deleteRecursively() }
        }
    }

    private suspend fun playFile(file: File) {
        val player = MediaPlayer()
        try {
            val result = CompletableDeferred<Boolean>()
            player.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK)
            player.setAudioAttributes(attributes)
            player.setDataSource(file.path)
            player.setOnErrorListener { _, _, _ -> result.complete(false) }
            player.setOnCompletionListener { result.complete(true) }
            player.setOnPreparedListener {
                try {
                    it.playbackParams = it.playbackParams.setSpeed(options.speed).setPitch(options.pitch)
                    it.start()
                    outputPlayer = it
                } catch (_: IllegalStateException) {
                    val _ = result.complete(false)
                }
            }
            player.prepareAsync()
            check(result.await())
        } finally {
            outputPlayer = null
            player.release()
        }
    }

    private fun notification() = notificationBuilder(CHANNEL) {
        val open = Intent(this@NovelSpeechService, NovelActivity::class.java).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        setContentIntent(PendingIntent.getActivity(this@NovelSpeechService, 0, open, PendingIntent.FLAG_IMMUTABLE))
        setSmallIcon(eu.kanade.tachiyomi.R.drawable.ic_mihon)
        setContentTitle(getString(R.string.novel_listen))
        val current = (line ?: 0) + 1
        setContentText(getString(R.string.novel_position, current, length))
        setProgress(length, current, false)
        setSilent(true)
        setOngoing(true)
        setOnlyAlertOnce(true)
        addAction(control(if (playing) R.string.action_pause else R.string.action_resume, TOGGLE))
        addAction(control(R.string.novel_stop, STOP))
    }.build()

    private fun control(label: Int, command: String): NotificationCompat.Action {
        val intent = Intent(this, NovelSpeechService::class.java).setAction(command)
        val pending = PendingIntent.getService(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Action.Builder(0, getString(label), pending).build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            TOGGLE -> if (playing) pause() else resume()
            STOP -> stop()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.launch(NonCancellable + Dispatchers.IO) { inference.withLock { unload() } }
        scope.cancel()
        tts?.shutdown()
        audio.abandonAudioFocusRequest(focus)
        unregisterReceiver(noisy)
        super.onDestroy()
    }

    private companion object {
        const val CHANNEL = "novel-speech"
        const val NOTIFICATION = -705
        const val TOGGLE = "speech.toggle"
        const val STOP = "speech.stop"
    }
}
