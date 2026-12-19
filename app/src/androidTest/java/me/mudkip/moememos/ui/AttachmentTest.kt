package me.mudkip.moememos.ui

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.core.app.ActivityOptionsCompat
import androidx.core.net.toUri
import androidx.test.platform.app.InstrumentationRegistry
import me.mudkip.moememos.R
import me.mudkip.moememos.ui.component.AttachmentActions
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.File

class AttachmentTest {
    @get:Rule val compose = createComposeRule()

    @Test fun longPressSavesACopyWithTheOriginalNameAndType() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val source = File.createTempFile("cached", ".bin", context.cacheDir)
        val destination = File.createTempFile("export", ".bin", context.cacheDir)
        val bytes = byteArrayOf(0, 1, -1, 127)
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?
                ) {
                    val intent = contract.createIntent(context, input)
                    assertEquals(Intent.ACTION_CREATE_DOCUMENT, intent.action)
                    assertEquals("sample.bin", intent.getStringExtra(Intent.EXTRA_TITLE))
                    assertEquals("application/octet-stream", intent.type)
                    dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(destination.toUri()))
                }
            }
        }
        try {
            source.writeBytes(bytes)
            compose.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                    MaterialTheme {
                        AttachmentActions("sample.bin", "application/octet-stream") { source }
                    }
                }
            }
            compose.onNodeWithText("sample.bin").performTouchInput { longClick() }
            compose.onNodeWithText(context.getString(R.string.save_as)).performClick()
            compose.waitUntil(timeoutMillis = 5000) { destination.length() == bytes.size.toLong() }
            assertArrayEquals(bytes, destination.readBytes())
            assertArrayEquals(bytes, source.readBytes())
        } finally {
            source.delete()
            destination.delete()
        }
    }
}
