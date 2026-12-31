package eu.kanade.tachiyomi.ui.reader.translation

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import mihon.app.di.appGraph
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeFalse
import org.junit.Test
import java.io.File
import kotlin.time.Duration.Companion.minutes

class TranslationQueueTest {
    @Test
    fun missingTitlesPauseInOrderAndCanBeSkippedOrCancelled() = runTest(timeout = 3.minutes) {
        withContext(Dispatchers.IO) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            assumeFalse(File(context.noBackupFilesDir, "translation-queue").exists())
            val queue = context.appGraph.translationQueue
            val options = context.appGraph.translationSettings.options.filterNotNull().first()
            val first = BatchChapter(-101, -201)
            val second = BatchChapter(-102, -202)
            try {
                queue.enqueue(listOf(first, first, second), options)
                val paused = queue.batch.first { it.paused != null }
                assertEquals(BatchPause.CHAPTER, paused.paused)
                assertEquals(listOf(first, second), paused.pending)
                queue.chapters.skip()
                val next = queue.batch.first { it.pending.size == 1 && it.paused != null }
                assertEquals(listOf(second), next.pending)
                assertEquals(0, next.completed)
            } finally {
                queue.chapters.cancel()
                queue.batch.first { it.pending.isEmpty() }
            }
        }
    }
}
