package radio.bi3bju.ft8_unicode.ft8u

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Non-manual TX driver: plays FT8U frames from the device so the Windows side
 * can be checked without tapping the UI.
 */
@RunWith(AndroidJUnit4::class)
class Ft8uTxTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext

    @Test(timeout = 60_000)
    fun sendSingleFrame() {
        runBlocking {
            Ft8uTx.send(ctx, "M3A", 1500f) { status, active ->
                Log.i("Ft8uTxTest", "single: $status active=$active")
            }
        }
    }

    @Test(timeout = 90_000)
    fun sendTwoFrames() {
        runBlocking {
            Ft8uTx.send(ctx, "您好世界", 1500f) { status, active ->
                Log.i("Ft8uTxTest", "two: $status active=$active")
            }
        }
    }
}
