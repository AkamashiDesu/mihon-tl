package eu.kanade.tachiyomi.ui.reader.translation

import android.content.Intent
import android.graphics.Bitmap
import android.provider.DocumentsContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.test.platform.app.InstrumentationRegistry
import eu.kanade.tachiyomi.ui.novel.NovelActivity
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class BridgePickerTest {
    @Test
    fun optionalLocalTreeRoundTrip() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("picker") == "yes")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val intent = Intent(context, NovelActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val monitor = instrumentation.addMonitor(NovelActivity::class.java.name, null, false)
        context.startActivity(intent)
        val activity = instrumentation.waitForMonitorWithTimeout(monitor, 360_000) as NovelActivity
        val ready = CountDownLatch(1)
        val id = "primary:Documents/InkBridgeTest"
        val initial = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", id)
        var tree: android.net.Uri? = null
        try {
            instrumentation.runOnMainSync {
                activity.activityResultRegistry.register("picker", ActivityResultContracts.OpenDocumentTree()) {
                    tree = it
                    ready.countDown()
                }.launch(initial)
            }
            check(ready.await(8, TimeUnit.MINUTES))
            val uri = checkNotNull(tree)
            check(DocumentsContract.getTreeDocumentId(uri) in setOf(id, "home:InkBridgeTest"))
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, flags)
            val root = BridgeFolder.root(context.contentResolver, uri.toString())
            val parent = root.folder("Ink-" + UUID.randomUUID(), true)
            val source = parent.folder("Source", true)
            val results = parent.folder("Results", true)
            val bytes = ByteArrayOutputStream()
            val bitmap = Bitmap.createBitmap(80, 120, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(0xff00ffff.toInt())
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, bytes))
            bitmap.recycle()
            val data = bytes.toByteArray()
            val page = describePage { data.inputStream() }
            source.write("0001.jpg", page.format, { data.inputStream() }, page)
            val entry = source.entries().getValue("0001.jpg")
            check(source.read(entry).hashCopy().first == page.hash)
            check(results.entries().isEmpty())
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }
}
