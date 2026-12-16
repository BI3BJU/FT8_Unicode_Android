package radio.bi3bju.ft8_unicode.ft8u

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.k1af.ft8af.ft8transmit.GenerateFT8
import java.io.ByteArrayOutputStream
import java.io.File
import com.k1af.ft8af.GeneralVariables
import radio.bi3bju.ft8_unicode.R
import com.k1af.ft8af.ModeProfile
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * FT8 Unicode (i3=6) transmitter: packs the text with the native codec, builds
 * the 77-bit payload per frame (CRC-14 included) and plays the FT8 waveform on
 * the next 15 s slot boundary, frame after frame for multi-frame texts.
 */
object Ft8uTx {
    private const val TAG = "Ft8uTx"
    const val SAMPLE_RATE = 12000
    const val SLOT_MS = 15000L
    private const val LEAD_MS = 500
    private const val AMP = 0.8f

    @Volatile
    var cancelRequested = false
        private set

    @Volatile
    var transmitting = false
        private set

    class FrameSet(val count: Int, val frames: ByteArray, val f2: ByteArray)

    /** Pack [text] into FT8U frames; null when empty or over the 16-frame limit. */
    fun packText(text: String): FrameSet? {
        val utf8 = text.toByteArray(Charsets.UTF_8)
        if (utf8.isEmpty()) return null
        val framesOut = ByteArray(16 * 9) // FT8U_MAX_FRAMES * FT8U_FRAME_BYTES
        val f2Out = ByteArray(16) // FT8U_MAX_FRAMES
        val n = try {
            Ft8uNative.pack(utf8, framesOut, f2Out)
        } catch (t: Throwable) {
            Log.w(TAG, "pack failed", t)
            -99
        }
        if (n <= 0) return null
        return FrameSet(n, framesOut, f2Out)
    }

    /** CRC-14 (FT8: poly 0x2757, 82 bits = 77 payload + 5 zero bits). */
    private fun crc14(bits: IntArray): Int {
        var crc = 0
        for (i in 0 until 82) {
            val b = if (i < 77) bits[i] else 0
            val msb = (crc ushr 13) and 1
            crc = (crc shl 1) and 0x3FFF
            if ((msb xor b) != 0) crc = crc xor 0x2757
        }
        return crc and 0x3FFF
    }

    /** 77 payload bits (MSB first) -> 12-byte a91 (payload + CRC-14), as the encoder expects. */
    fun a91For(bits77: ByteArray): ByteArray {
        // The native codec returns 77 separate 0/1 bytes (MSB-first order), not packed bits.
        val bits = IntArray(77) { i -> bits77[i].toInt() and 1 }
        val crc = crc14(bits)
        val a91 = ByteArray(12)
        for (i in 0 until 77) {
            if (bits[i] != 0) a91[i / 8] = (a91[i / 8].toInt() or (0x80 ushr (i % 8))).toByte()
        }
        for (i in 0 until 14) {
            val bit = (crc ushr (13 - i)) and 1
            val pos = 77 + i
            if (bit != 0) a91[pos / 8] = (a91[pos / 8].toInt() or (0x80 ushr (pos % 8))).toByte()
        }
        return a91
    }

    fun cancel() {
        cancelRequested = true
    }

    /** Next slot boundary (epoch ms) with enough lead time to build the waveform. */
    fun nextSlotStart(now: Long = System.currentTimeMillis()): Long {
        var slot = ((now / SLOT_MS) + 1) * SLOT_MS
        if (slot - now < 1200) slot += SLOT_MS
        return slot
    }

    /**
     * Send [text] on consecutive slots. [onState] gets (status text, isTransmitting).
     */
    suspend fun send(
        context: Context,
        text: String,
        freqHz: Float = 1500f,
        onState: (String, Boolean) -> Unit,
    ) = withContext(Dispatchers.Default) {
        cancelRequested = false
        if (GeneralVariables.currentMode() != ModeProfile.FT8) {
            onState(context.getString(R.string.ft8u_error_mode_unavailable), false)
            Ft8uStore.setTxActive(false)
            return@withContext
        }
        transmitting = true
        Ft8uStore.setTxActive(true)
        try {
            val set = packText(text)
            if (set == null) {
                onState(context.getString(R.string.ft8u_error_text_range), false)
                return@withContext
            }
            var firstSlot: Long? = null
            val bodyOut = ByteArrayOutputStream()
            var bodyText = ""
            Ft8uStore.noteTx(text, (nextSlotStart() / SLOT_MS).toInt(), set.count)
            Ft8uStore.txTotalFrames.value = set.count
            Ft8uStore.txTotalBytes.value = text.toByteArray(Charsets.UTF_8).size
            Ft8uStore.txSentFrames.value = 0
            for (idx in 1..set.count) {
                if (cancelRequested) break
                val bits = try {
                    Ft8uNative.frameBits(set.frames, set.f2, idx)
                } catch (t: Throwable) {
                    Log.w(TAG, "frameBits failed", t)
                    null
                } ?: break
                val bitStr = buildString { for (b in bits) append(if ((b.toInt() and 1) != 0) '1' else '0') }
                Log.i("Ft8uTxBits", "idx=$idx bits=$bitStr")
                val a91 = a91For(bits)
                val slot = nextSlotStart()
                val isFirst = firstSlot == null
                if (isFirst) firstSlot = slot
                if (isFirst) {
                    val band = try { dialFreqText() } catch (_: Throwable) { "" }
                    Ft8uStore.txStart(
                        Ft8uTxItem(
                            slot = (slot / SLOT_MS).toInt(),
                            freq = freqHz.toInt(),
                            text = text,
                            index = 0,
                            frames = set.count,
                            state = "transmit_in_progress",
                            band = band,
                            body = "",
                        ),
                    )
                }
                val slotSec = String.format(
                    java.util.Locale.US, "%02d:%02d:%02d",
                    (slot / 1000 / 3600) % 24, (slot / 1000 / 60) % 60, (slot / 1000) % 60,
                )
                onState(context.getString(R.string.ft8u_waiting_slot, slotSec, idx, set.count), true)
                val wait = slot - System.currentTimeMillis()
                if (wait > 0) delay(wait)
                if (cancelRequested) break
                val dataBytes = ByteArray(if (set.f2[idx - 1].toInt() == 0) 8 else 9)
                for (bi in 0 until dataBytes.size * 8) {
                    if ((bits[bi].toInt() and 1) != 0) {
                        dataBytes[bi / 8] = (dataBytes[bi / 8].toInt() or (0x80 ushr (bi % 8))).toByte()
                    }
                }
                onState(context.getString(R.string.ft8u_transmitting_progress, idx, set.count), true)
                playFrame(context, a91, freqHz)
                Ft8uStore.txSentFrames.value = idx
                bodyOut.write(dataBytes)
                bodyText = decodePartial(bodyOut.toByteArray())
                Ft8uStore.txProgress(idx, bodyText)
            }
            val startSlot = firstSlot
            if (startSlot != null) {
                Ft8uStore.noteTx(text, (startSlot / SLOT_MS).toInt(), set.count)
                val finalState = if (cancelRequested) "transmit_abort" else "transmit_complete"
                Ft8uStore.txFinish(finalState)
            }
            onState(if (cancelRequested) "transmit_abort" else "transmit_complete", false)
        } finally {
            transmitting = false
            Ft8uStore.setTxActive(false)
            cancelRequested = false
        }
    }

    private fun decodePartial(raw: ByteArray): String {
        var n = raw.size
        while (n > 0 && raw[n - 1] == 0.toByte()) n--
        if (n == 0) return ""
        return String(raw, 0, n, Charsets.UTF_8)
    }

    private suspend fun playFrame(context: Context, a91: ByteArray, freqHz: Float) {
        val audio = try {
            GenerateFT8.generateFt8ByA91(a91, freqHz, SAMPLE_RATE)
        } catch (t: Throwable) {
            Log.w(TAG, "generate failed", t)
            null
        } ?: return
        val lead = IntArray(LEAD_MS * SAMPLE_RATE / 1000)
        val total = lead.size + audio.size
        val pcm = ShortArray(total)
        for (i in audio.indices) {
            val v = (audio[i] * AMP * 32767f).toInt().coerceIn(-32768, 32767)
            pcm[lead.size + i] = v.toShort()
        }
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(total * 2)
            .build()
        try {
            track.write(pcm, 0, total)
            track.play()
            val end = System.currentTimeMillis() + total * 1000L / SAMPLE_RATE
            while (System.currentTimeMillis() < end && !cancelRequested) delay(20)
        } finally {
            try {
                track.stop()
            } catch (_: Throwable) {
            }
            track.release()
        }
    }

}
