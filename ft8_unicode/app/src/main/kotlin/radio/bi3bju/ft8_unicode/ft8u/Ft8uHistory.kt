package radio.bi3bju.ft8_unicode.ft8u

import android.content.Context
import android.util.Log
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import com.k1af.ft8af.GeneralVariables
import radio.bi3bju.ft8_unicode.R

/** One persisted history line. */
data class Ft8uHistoryEntry(
    val dir: String,        // "TX" / "RX"
    val state: String,      // canonical state code, e.g. "transmit_complete"
    val frames: Int,
    val freq: Int,          // audio offset in Hz
    val slot: Int,          // 15 s slot index (UTC)
    val text: String,
    val band: String = "",  // dial frequency text, e.g. "14.074MHz"
)

/** Base/dial frequency as "14.074MHz". */
internal fun dialFreqText(): String {
    val hz = GeneralVariables.band
    return String.format(java.util.Locale.US, "%.3fMHz", hz / 1_000_000.0)
}

/**
 * `filesDir/FT8_Unicode.txt`, one plain-text record per line:
 * `2026-12-15 10:56:15  14.074MHz  1250Hz  received_complete  text`
 * (two spaces between fields, one space before the body; the state is the
 * fixed canonical English code; old JSON lines are ignored).
 */
object Ft8uHistory {
    private const val TAG = "Ft8uHistory"
    private const val FILE = "FT8_Unicode.txt"
    const val MAX_ENTRIES = 200

    private val LINE_RE = Regex(
        "^(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2})  (\\d+(?:\\.\\d+)?MHz)  (\\d+)Hz  " +
            "(transmit_complete|transmit_abort|received_complete|received_error|received_incomplete)" +
            "(?: (.*))?$"
    )
    private val TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    private fun file(context: Context) = File(context.filesDir, FILE)

    /** Resource id for a canonical state code. */
    fun stateTextRes(code: String): Int = when (code) {
        "transmit_in_progress" -> R.string.ft8u_status_transmitting
        "transmit_abort" -> R.string.ft8u_status_transmit_abort
        "received_complete" -> R.string.ft8u_status_received_complete
        "received_error" -> R.string.ft8u_status_received_error
        "received_incomplete" -> R.string.ft8u_status_received_incomplete
        "receive_in_progress" -> R.string.ft8u_status_receiving
        else -> R.string.ft8u_status_transmit_complete
    }

    fun append(context: Context, entry: Ft8uHistoryEntry) {
        try {
            val time = Instant.ofEpochSecond(entry.slot * 15L)
                .atOffset(ZoneOffset.UTC)
                .format(TIME_FMT)
            val body = entry.text.replace('\r', ' ').replace('\n', ' ')
            var line = "$time  ${entry.band}  ${entry.freq}Hz  ${entry.state}"
            if (body.isNotEmpty()) line += " $body"
            file(context).appendText(line + "\r\n")
        } catch (t: Throwable) {
            Log.w(TAG, "append failed", t)
        }
    }

    fun load(context: Context): List<Ft8uHistoryEntry> {
        val f = file(context)
        if (!f.exists()) return emptyList()
        val out = ArrayList<Ft8uHistoryEntry>()
        try {
            val lines = f.readLines()
            for (line in lines.takeLast(MAX_ENTRIES)) {
                val m = LINE_RE.matchEntire(line) ?: continue
                val g = m.groupValues
                val slot = try {
                    (LocalDateTime.parse(g[1], TIME_FMT).toInstant(ZoneOffset.UTC).epochSecond / 15).toInt()
                } catch (t: Throwable) {
                    0
                }
                val state = g[4]
                out.add(
                    Ft8uHistoryEntry(
                        dir = if (state.startsWith("transmit_")) "TX" else "RX",
                        state = state,
                        frames = 0,
                        freq = g[3].toIntOrNull() ?: 0,
                        slot = slot,
                        text = g[5],
                        band = g[2],
                    ),
                )
            }
        } catch (t: Throwable) {
            Log.w(TAG, "load failed", t)
        }
        return out
    }

    fun clear(context: Context) {
        try {
            file(context).delete()
        } catch (t: Throwable) {
            Log.w(TAG, "clear failed", t)
        }
    }
}
