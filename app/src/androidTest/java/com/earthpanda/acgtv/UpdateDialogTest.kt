package com.earthpanda.acgtv

import android.app.Dialog
import android.view.KeyEvent
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.os.SystemClock
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@RunWith(AndroidJUnit4::class)
class UpdateDialogTest {
    @Test fun remoteFocusStaysInDialogAndBackCancels() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val current = AtomicReference<Dialog>()
        val dismissed = AtomicBoolean()
        fun key(code: Int) {
            val time = SystemClock.uptimeMillis()
            for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                instrumentation.sendKeySync(KeyEvent(time, SystemClock.uptimeMillis(), action, code, 0, 0,
                    KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_DPAD))
            }
            instrumentation.waitForIdleSync()
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                // This fixture only exercises the dialog; it never starts a download.
                val release = AvailableRelease(2, "0.1.1", "https://github.com/example/project/releases/download/v0.1.1/app.apk", "a".repeat(64), 24L * 1024 * 1024)
                current.set(UpdateDialog(activity, activity.lifecycleScope, release) { dismissed.set(true) }.show())
                assertEquals("立即更新", (current.get().currentFocus as TextView).text.toString())
            }
            instrumentation.waitForIdleSync()
            SystemClock.sleep(350)
            instrumentation.runOnMainSync { assertTrue(current.get().window!!.decorView.hasWindowFocus()) }
            key(KeyEvent.KEYCODE_DPAD_LEFT)
            instrumentation.runOnMainSync {
                assertEquals("暂不更新", (current.get().currentFocus as TextView).text.toString())
            }
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            key(KeyEvent.KEYCODE_DPAD_UP)
            key(KeyEvent.KEYCODE_DPAD_DOWN)
            instrumentation.runOnMainSync {
                assertEquals("立即更新", (current.get().currentFocus as TextView).text.toString())
            }
            android.util.Log.i("ACGTVUpdateTest", "dialog_ready simulated_offer=true")
            Thread.sleep(15000) // Allows a device screenshot of this explicitly simulated offer.
            key(KeyEvent.KEYCODE_BACK)
            instrumentation.runOnMainSync { assertFalse(current.get().isShowing); assertTrue(dismissed.get()) }
        }
    }
}
