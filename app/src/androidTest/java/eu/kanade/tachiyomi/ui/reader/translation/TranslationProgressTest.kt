package eu.kanade.tachiyomi.ui.reader.translation

import android.app.Notification
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.UUID

class TranslationProgressTest {
    @Test
    fun readerNotificationTracksChaptersAndSinglePagesWithoutDialogue() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("InkLingo", context.getString(tachiyomi.i18n.R.string.app_name))
        val state = TranslationState(1, null, 0, 0, 0, false)
        val page = context.readerNotification(state).extras
        assertTrue(page.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE))
        val chapter = state.copy(result = PageTranslation.Success("private dialogue"), completed = 3, total = 8)
        val progress = context.readerNotification(chapter).extras
        assertFalse(progress.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE))
        assertEquals(8, progress.getInt(Notification.EXTRA_PROGRESS_MAX))
        assertEquals(3, progress.getInt(Notification.EXTRA_PROGRESS))
        assertFalse(progress.getCharSequence(Notification.EXTRA_TEXT).toString().contains("private dialogue"))
    }

    @Test
    fun downloadedCommunityModelsSurviveRescanAndCanBeRemoved() = runTest {
        withContext(Dispatchers.IO) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val folder = File(context.noBackupFilesDir, "translation-models").apply { mkdirs() }
            val bytes = UUID.randomUUID().toString().encodeToByteArray()
            val id = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
            val model = LocalModel("Example", 4, bytes.size.toLong(), id, "owner/name", "a".repeat(40), "a.litertlm")
            val metadata = File(folder, "$id.json")
            val file = File(folder, "$id.litertlm")
            try {
                metadata.writeText(Json.encodeToString(model))
                file.writeBytes(bytes)
                val models = LocalModels(context, this)
                models.storage.first { model in it.installed }
                models.remove(model)
                models.storage.first { model !in it.installed }
                assertFalse(file.exists())
                assertFalse(metadata.exists())
            } finally {
                if (file.exists()) check(file.delete())
                if (metadata.exists()) check(metadata.delete())
            }
        }
    }
}
