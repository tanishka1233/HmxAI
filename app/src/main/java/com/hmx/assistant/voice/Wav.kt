package com.hmx.assistant.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Convert between 16-bit mono PCM and standard WAV (44-byte header + little-endian data): upload to the service provider's text-to-text interface, or read back the built-in recording. */
object Wav {
    const val RATE = 16_000
    private const val HEADER = 44 // Standard header length; see [Pcm16.wav] for the layout

    fun encode(pcm16: ShortArray, rate: Int = RATE): ByteArray = Pcm16.wav(Pcm16.toBytes(pcm16), rate)

    /**
     * Take PCM samples (little endian) from 16-bit mono WAV. Search by block `data`, even if there are other blocks in front (LIST, etc.), it can also be read;
     * When the `data` block is not found, the data after the standard 44-byte header is processed. No resampling or mixing is performed, and the format must be consistent with [encode].
     */
    fun decode(wav: ByteArray): ShortArray {
        val buf = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        val end = wav.size.toLong()
        var start = HEADER.toLong()
        var stop = end
        // The offset is calculated as Long: the block length is unsigned 32 bits, and the large length in the bad file cannot overflow into a negative number or cross the boundary.
        var off = 12L
        while (off + 8 <= end) {
            val id = String(wav, off.toInt(), 4, Charsets.US_ASCII)
            val len = buf.getInt(off.toInt() + 4).toLong() and 0xFFFF_FFFFL
            if (id == "data") {
                start = off + 8
                // The length exceeds the file (the length is not written back during recording, or the file is truncated) and is processed as read to the end of the file.
                stop = if (start + len > end) end else start + len
                break
            }
            off += 8 + len + (len and 1)
        }
        if (start >= stop) return ShortArray(0)
        return Pcm16.toSamples(wav.copyOfRange(start.toInt(), stop.toInt()))
    }

    /** A period of all-zero silence WAV is used to test whether a certain model can convert text (no real recording is required). */
    fun silence(ms: Int, rate: Int = RATE): ByteArray = encode(ShortArray(rate * ms / 1000), rate)
}
