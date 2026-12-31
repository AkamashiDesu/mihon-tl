package eu.kanade.tachiyomi.ui.reader.translation

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import eu.kanade.tachiyomi.data.notification.NotificationHandler
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.ui.novel.NovelActivity
import eu.kanade.tachiyomi.util.system.cancelNotification
import eu.kanade.tachiyomi.util.system.notificationBuilder
import eu.kanade.tachiyomi.util.system.notify
import eu.kanade.tachiyomi.util.system.setForegroundSafely
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import mihon.app.di.appGraph
import tachiyomi.i18n.R

internal fun Context.notifyTranslation(state: TranslationState) {
    notify(Notifications.ID_TRANSLATION_READER, readerNotification(state))
}

internal fun Context.readerNotification(state: TranslationState) =
    notificationBuilder(Notifications.CHANNEL_DOWNLOADER_PROGRESS) {
        setSmallIcon(eu.kanade.tachiyomi.R.drawable.ic_translate)
        setContentTitle(getString(R.string.translation_working))
        setContentText(
            if (state.total > 0) {
                getString(R.string.translation_progress, state.completed, state.total)
            } else {
                getString(R.string.translation_heading, state.page)
            },
        )
        setProgress(state.total, state.completed, state.total == 0)
        setOngoing(true)
        setOnlyAlertOnce(true)
        setSilent(true)
    }.build()

class TranslationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val novel = inputData.getBoolean("novel", false)
    private val queue: BatchQueue<*> get() {
        val queues = applicationContext.appGraph.translationQueue
        return if (novel) queues.novels.jobs else queues.chapters
    }
    private val progressId = if (novel) Notifications.ID_NOVEL_PROGRESS else Notifications.ID_TRANSLATION_PROGRESS
    private val resultId = if (novel) Notifications.ID_NOVEL_RESULT else Notifications.ID_TRANSLATION_RESULT

    private fun openQueue() = if (novel) {
        PendingIntent.getActivity(
            applicationContext,
            0,
            Intent(applicationContext, NovelActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,
            ),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    } else {
        NotificationHandler.openTranslationQueue(applicationContext)
    }

    private fun notification(batch: Batch<*>, progress: BatchProgress?, finished: Boolean = false) =
        applicationContext.notificationBuilder(Notifications.CHANNEL_DOWNLOADER_PROGRESS) {
            val title = when {
                !finished && novel -> R.string.novel_queue
                !finished -> R.string.translation_queue
                batch.paused != null -> R.string.translation_queue_attention
                else -> R.string.translation_queue_complete
            }
            setSmallIcon(eu.kanade.tachiyomi.R.drawable.ic_translate)
            setContentIntent(openQueue())
            setContentTitle(applicationContext.getString(title))
            setContentText(
                applicationContext.getString(R.string.translation_queue_count, batch.completed, batch.pending.size),
            )
            if (!finished) {
                setProgress(100, batch.percent(progress), batch.pending.isEmpty())
                setSubText(
                    if (progress != null && progress.total > 0) {
                        applicationContext.getString(
                            if (novel) R.string.novel_translated else R.string.translation_queue_pages,
                            progress.page,
                            progress.total,
                        )
                    } else {
                        applicationContext.getString(
                            if (novel) R.string.novel_queue else R.string.translation_queue_download,
                        )
                    },
                )
            }
            setOnlyAlertOnce(true)
            setSilent(true)
            setOngoing(!finished)
            setAutoCancel(finished)
        }.build()

    override suspend fun getForegroundInfo() = ForegroundInfo(
        progressId,
        notification(queue.batch.value, queue.progress.value),
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
    )

    override suspend fun doWork(): Result = coroutineScope {
        setForegroundSafely()
        val updates = launch {
            combine(queue.batch, queue.progress) { batch, progress -> batch to progress }
                .conflate()
                .collect { (batch, progress) ->
                    if (batch.pending.isNotEmpty() && batch.paused == null) {
                        applicationContext.cancelNotification(resultId)
                        applicationContext.notify(progressId, notification(batch, progress))
                        delay(500)
                    }
                }
        }
        val started = try {
            queue.drain()
        } finally {
            updates.cancelAndJoin()
            applicationContext.cancelNotification(progressId)
        }
        val batch = queue.batch.value
        if (started && (batch.paused != null || (batch.pending.isEmpty() && batch.completed > 0))) {
            applicationContext.notify(resultId, notification(batch, null, finished = true))
        }
        Result.success()
    }
}
