package eu.kanade.tachiyomi.ui.novel

import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import eu.kanade.presentation.novel.NovelScreen
import eu.kanade.tachiyomi.ui.base.activity.BaseActivity
import eu.kanade.tachiyomi.util.view.setComposeContent

class NovelActivity : BaseActivity() {
    private val reader by viewModels<NovelReader>()
    private var speech by mutableStateOf<NovelSpeechService?>(null)
    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            speech = (service as NovelSpeechService.LocalBinder).service
        }

        override fun onServiceDisconnected(name: ComponentName) {
            speech = null
        }
    }

    init {
        registerSecureActivity(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        bindService(Intent(this, NovelSpeechService::class.java), connection, BIND_AUTO_CREATE)
        setComposeContent { NovelScreen(reader, speech, ::finish) }
    }

    override fun onDestroy() {
        if (isFinishing) speech?.stop()
        unbindService(connection)
        super.onDestroy()
    }
}
