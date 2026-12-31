package eu.kanade.tachiyomi.ui.main

import android.content.Intent
import android.view.KeyEvent
import androidx.test.platform.app.InstrumentationRegistry
import eu.kanade.presentation.more.settings.screen.about.releaseId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mihon.app.di.appGraph
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration.Companion.minutes

class WhatsNewTest {
    @Test
    fun anUpgradeShowsNotesAndRecordsTheBuildOnDismissal() = runTest(timeout = 12.minutes) {
        withContext(Dispatchers.IO) {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val context = instrumentation.targetContext
            val preferences = context.appGraph.basePreferences
            val onboarding = preferences.shownOnboardingFlow.get()
            val previous = preferences.seenRelease.get()
            val monitor = instrumentation.addMonitor(MainActivity::class.java.name, null, false)
            try {
                preferences.shownOnboardingFlow.set(true)
                preferences.seenRelease.set("older-build")
                context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                val activity = checkNotNull(
                    instrumentation.waitForMonitorWithTimeout(monitor, 3.minutes.inWholeMilliseconds),
                )
                try {
                    // The Compose dialog owns focus once the home screen has been laid out.
                    instrumentation.waitForIdleSync()
                    withTimeout(5.minutes) {
                        while (true) {
                            val dialogOpen = withContext(Dispatchers.Main) {
                                activity.window.decorView.isLaidOut && !activity.hasWindowFocus()
                            }
                            if (dialogOpen) break
                            delay(500)
                        }
                    }
                    assertEquals("older-build", preferences.seenRelease.get())
                    instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
                    withTimeout(2.minutes) {
                        while (preferences.seenRelease.get() != releaseId) delay(250)
                    }
                    assertEquals(releaseId, preferences.seenRelease.get())
                } finally {
                    instrumentation.runOnMainSync { activity.finish() }
                }
            } finally {
                instrumentation.removeMonitor(monitor)
                preferences.seenRelease.set(previous)
                preferences.shownOnboardingFlow.set(onboarding)
            }
        }
    }
}
