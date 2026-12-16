package radio.bi3bju.ft8_unicode.ft8u

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import com.k1af.ft8af.GeneralVariables
import com.k1af.ft8af.ModeProfile
import java.io.File

/** One received FT8 Unicode (i3=6) item for the Unicode tab. */
data class Ft8uRxItem(
    val state: Int,      // 0 = assembling, 1 = complete, 2 = CRC error
    val freq: Int,
    val snr: Int,
    val dt: Float,
    val slot: Int,
    val text: String,
    val band: String = "",
)

/** One transmitted FT8 Unicode item, shown right-aligned like the Windows panel. */
data class Ft8uTxItem(
    val slot: Int,
    val freq: Int,
    val text: String,
    val index: Int,
    val frames: Int,
    val state: String = "transmit_complete",
    val band: String = "",
    val body: String = "",
)

/**
 * Process-global buffer between the decoder thread and the Unicode tab.
 * Frames decoded as i3=6 are pushed on the native side; the UI drains them.
 * TX entries and history persistence mirror the Windows panel.
 */
object Ft8uStore {
    private const val MAX_ITEMS = 200
    private const val SEP = '\u0001'

    val items = mutableStateListOf<Ft8uRxItem>()
    val txItems = mutableStateListOf<Ft8uTxItem>()

    /** True while a transmission is in progress (drives the TabBar lock). */
    val txActive = mutableStateOf(false)

    /** TX progress for the 字节/帧/时间 counters. */
    val txSentFrames = mutableStateOf(0)
    val txTotalFrames = mutableStateOf(0)
    val txTotalBytes = mutableStateOf(0)

    private var appContext: Context? = null
    private var loaded = false

    /** Half-duplex: suppress the local echo of our own recently sent text. */
    @Volatile private var lastTxText: String? = null
    @Volatile private var lastTxFirstSlot: Int = -1
    @Volatile private var lastTxLastSlot: Int = -1

    /** Windows-compatible event log line, written to both log files. */

    /** Snapshot writes must happen on the main thread for Compose to observe them. */
    fun setTxActive(active: Boolean) {
        Handler(Looper.getMainLooper()).post { txActive.value = active }
    }

    fun noteTx(text: String, firstSlot: Int, frames: Int) {
        lastTxText = text
        lastTxFirstSlot = firstSlot
        lastTxLastSlot = firstSlot + frames
        try {
            Ft8uNative.noteTx(text, firstSlot, frames)
        } catch (_: Throwable) {
        }
    }

    /** Wire up file history and restore the last 200 entries (call once at startup). */
    @Synchronized
    fun init(context: Context) {
        appContext = context.applicationContext
        if (loaded) return
        loaded = true
        loadHistory()
    }

    private fun loadHistory() {
        val ctx = appContext ?: return
        val entries = Ft8uHistory.load(ctx)
        for (e in entries) {
            if (e.dir == "TX") {
                txItems.add(
                    Ft8uTxItem(
                        slot = e.slot,
                        freq = e.freq,
                        text = e.text,
                        index = 1,
                        frames = e.frames,
                        state = e.state,
                        band = e.band,
                        body = e.text,
                    ),
                )
            } else {
                val rxState = when (e.state) {
                    "received_complete" -> 1
                    "received_error" -> 2
                    "received_incomplete" -> 3
                    else -> 1
                }
                items.add(Ft8uRxItem(rxState, e.freq, 0, 0f, e.slot, e.text, e.band))
            }
        }
        while (items.size > MAX_ITEMS) items.removeAt(0)
        while (txItems.size > MAX_ITEMS) txItems.removeAt(0)
    }

    @Synchronized
    fun drain() {
        // FT8U is an FT8-only extension: ignore frames in other modes.
        if (GeneralVariables.currentMode() != ModeProfile.FT8) return
        val raw = try {
            Ft8uNative.drain()
        } catch (t: Throwable) {
            null
        } ?: return
        if (raw.isEmpty()) return
        val band = try { dialFreqText() } catch (_: Throwable) { "" }
        val payload = String(raw, Charsets.UTF_8)
        for (record in payload.split("\u0002")) {
            if (record.isEmpty()) continue
            val p = record.split(SEP)
            if (p.size < 6) continue
            val item = Ft8uRxItem(
                state = p[0].toIntOrNull() ?: 0,
                freq = p[1].toIntOrNull() ?: 0,
                snr = p[2].toIntOrNull() ?: 0,
                dt = p[3].toFloatOrNull() ?: 0f,
                slot = p[4].toIntOrNull() ?: 0,
                text = p[5],
                band = band,
            )
            if (item.text == lastTxText && item.slot >= lastTxFirstSlot && item.slot <= lastTxLastSlot) {
                continue // own transmission echoed back (half-duplex)
            }
            if (item.state == 0) {
                // Streaming partial text: refresh the assembling row in place.
                val idx = items.indexOfLast { it.slot == item.slot && it.state == 0 }
                if (idx >= 0) items[idx] = item else { items.add(item); trimItems() }
                continue
            }
            val idx = items.indexOfLast { it.slot == item.slot && it.state == 0 }
            if (idx >= 0) items[idx] = item else { items.add(item); trimItems() }
            appContext?.let {
                val stateCode = when (item.state) { 2 -> "received_error"; 3 -> "received_incomplete"; else -> "received_complete" }
                Ft8uHistory.append(
                    it,
                    Ft8uHistoryEntry("RX", stateCode, 0, item.freq, item.slot, item.text, item.band),
                )
            }
        }
    }

    private fun trimItems() {
        while (items.size > MAX_ITEMS) items.removeAt(0)
    }

    @Synchronized
    fun txStart(item: Ft8uTxItem) {
        txItems.add(item)
        while (txItems.size > MAX_ITEMS) txItems.removeAt(0)
    }

    @Synchronized
    fun txProgress(sent: Int, body: String) {
        if (txItems.isEmpty()) return
        val last = txItems[txItems.size - 1]
        txItems[txItems.size - 1] = last.copy(index = sent, body = body, state = "transmit_in_progress")
    }

    @Synchronized
    fun txFinish(state: String) {
        txSentFrames.value = 0
        if (state == "transmit_complete") {
            txTotalFrames.value = 0
            txTotalBytes.value = 0
        }
        if (txItems.isEmpty()) return
        val last = txItems[txItems.size - 1]
        txItems[txItems.size - 1] = last.copy(state = state)
        appContext?.let {
            Ft8uHistory.append(
                it,
                Ft8uHistoryEntry("TX", state, last.frames, last.freq, last.slot, last.body, last.band),
            )
        }
    }

    fun clear() {
        items.clear()
        txItems.clear()
        txSentFrames.value = 0
        txTotalFrames.value = 0
        txTotalBytes.value = 0
        appContext?.let { Ft8uHistory.clear(it) }
    }
}
