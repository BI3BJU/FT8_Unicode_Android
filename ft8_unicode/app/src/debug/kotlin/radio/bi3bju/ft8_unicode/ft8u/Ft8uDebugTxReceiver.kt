package radio.bi3bju.ft8_unicode.ft8u

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.k1af.ft8af.GeneralVariables

/**
 * Debug-only trigger for two-version interop testing without touching the UI:
 *
 *   adb shell am broadcast -a radio.bi3bju.ft8u.TX \
 *       -n radio.bi3bju.ft8_unicode/.ft8u.Ft8uDebugTxReceiver \
 *       --es text "M3A" [--ef freq 1500]
 *
 * Sends the text as FT8U frames on the next slot boundary.
 */
class Ft8uDebugTxReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == "radio.bi3bju.ft8u.HUNT") {
            val on = intent.getBooleanExtra("on", true)
            GeneralVariables.autoFollowCQ = on
            try {
                val db = android.database.sqlite.SQLiteDatabase.openDatabase(
                    context.getDatabasePath("data.db").absolutePath, null,
                    android.database.sqlite.SQLiteDatabase.OPEN_READWRITE,
                )
                db.execSQL("delete from config where KeyName=?", arrayOf("autoFollowCQ"))
                db.execSQL(
                    "insert into config(KeyName, Value) values(?, ?)",
                    arrayOf("autoFollowCQ", if (on) "1" else "0"),
                )
                db.close()
            } catch (t: Throwable) {
                Log.w("Ft8uDebugHunt", "write config failed", t)
            }
            Log.i("Ft8uDebugHunt", "autoFollowCQ=$on")
            return
        }

        if (intent.action == "radio.bi3bju.ft8u.STOP") {
            Ft8uTx.cancel()
            Log.i("Ft8uDebugTx", "stop requested")
            return
        }

        val b64 = intent.getStringExtra("b64")
        val text = if (!b64.isNullOrEmpty()) {
            String(android.util.Base64.decode(b64, android.util.Base64.NO_WRAP), Charsets.UTF_8)
        } else {
            intent.getStringExtra("text")
        } ?: return
        val freq = intent.getFloatExtra("freq", GeneralVariables.getBaseFrequency())
        // Do NOT use goAsync() here: the broadcast timeout (~60 s) would kill a
        // multi-frame transmission mid-way. The app process stays alive because the
        // activity is in the foreground during interop tests.
        CoroutineScope(Dispatchers.Default).launch {
            Ft8uTx.send(context.applicationContext, text, freq) { status, active ->
                Log.i("Ft8uDebugTx", "$status active=$active")
            }
        }
    }
}
