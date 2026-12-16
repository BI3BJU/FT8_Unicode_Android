package radio.bi3bju.ft8_unicode.ft8u

/**
 * JNI bridge for the FT8 Unicode (i3=6) codec in cpp/ft8af_glue/ft8u.c.
 */
object Ft8uNative {
    init {
        System.loadLibrary("ft8_unicode")
    }

    /** Returns frame count (1..16) or a negative FT8U_ERR_* constant. */
    external fun pack(utf8: ByteArray, framesOut: ByteArray, f2Out: ByteArray): Int

    /** 1-based frame index -> 77 bits (MSB first), or null on invalid input. */
    external fun frameBits(frames: ByteArray, f2: ByteArray, idx: Int): ByteArray?

    /** CRC-8/ATM over [data]. */
    external fun crc8(data: ByteArray): Int

    /** Clear the native receive queue. */
    external fun rxReset()

    /** Push one decoded 77-bit payload (10 bytes, MSB-first). Returns 1/2 or 0. */
    external fun pushPayload(payload: ByteArray, slot: Int, freq: Int, snr: Int, dt: Float): Int

    /** Drain queued results; each item is "state\u0001freq\u0001snr\u0001dt\u0001slot\u0001text". */
    external fun drain(): ByteArray?

    /** Enable the native RX file log (JSONL) at [path]; pass "" to disable. */
    external fun setLogPath(path: String)

    /** Half-duplex: remember our own TX text/slot range to drop its echo. */
    external fun noteTx(text: String, firstSlot: Int, frames: Int)
}