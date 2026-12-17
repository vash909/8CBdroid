package net.vash.ft8cbdroid.core.audio

/** Android exposes client PCM16. Hardware rates and layouts can differ. */
data class CaptureFormat(val rate: Int, val channels: Int) {
    init { require(rate == 48000 || rate == 44100); require(channels in 1..2) }
    val frameBytes get() = channels * 2

    companion object {
        fun candidates(usb: Boolean, rates: IntArray, channels: IntArray): List<CaptureFormat> {
            val supported = listOf(48000, 44100)
            if (!usb) return supported.map { CaptureFormat(it, 1) }
            // Empty capabilities mean that Android has not restricted the format.
            return supported.filter { rates.isEmpty() || it in rates }.flatMap { rate ->
                listOf(1, 2).filter { channels.isEmpty() || it in channels }.map { CaptureFormat(rate, it) }
            }
        }
    }
}

/** Per-session gate. Never publish samples read before Android confirmed the USB endpoint. */
class UsbInputGuard(private val selectedId: Int) {
    private var confirmed = false
    private var draining = false
    private var failed = false

    fun checkRoute(actualId: Int?, attached: Boolean): Boolean {
        if (failed || !attached || (actualId != selectedId && (confirmed || actualId != null))) {
            failed = true
            throw CaptureException("USB input lost or rerouted. Check the connection, select the input and restart RX.")
        }
        if (actualId == null) draining = true else confirmed = true
        return confirmed
    }

    /** Discard the backlog once if routing was initially unknown. */
    fun accept(frames: Int): Boolean {
        if (!confirmed || failed) return false
        if (draining && frames == 0) draining = false
        return !draining && frames > 0
    }
}

/** Streaming conversion shared with the desktop-wave replay probe. A timestamp counts frames,
 * not interleaved shorts. Use the first channel to avoid cancelling opposite-phase radio audio.
 */
class CaptureAdapter(val format: CaptureFormat, bufferFrames: Int) {
    private val converter = CaptureResampler(format.rate)
    private val timeline = CaptureTimestampSettler(format.rate, bufferFrames)
    private var skipped = 0L
    var frames = 0L
        private set
    var produced = 0L
        private set
    val ready get() = timeline.ready

    fun skip(count: Int) {
        check(frames == 0L)
        skipped += count
    }

    fun convert(input: ShortArray, count: Int): FloatArray {
        require(count in 1..input.size)
        if (count % format.channels != 0) throw CaptureException("Incomplete audio frame. Restart capture.")
        val size = count / format.channels
        if (format.channels == 2) repeat(size) { input[it] = input[2 * it] }
        frames += size
        return converter.process(input, size).also { produced += it.size }
    }

    fun timed(pcm: FloatArray, stamp: CaptureTimestamp?, nowNanos: Long): TimedCaptureChunk? {
        if (stamp == null) {
            if (ready) throw CaptureException("Android lost audio timestamps. UTC slots were discarded. Restart capture.")
            timeline.reset()
            return null
        }
        val zero = timeline.stamp(stamp, frames + skipped, nowNanos) ?: return null
        val start = produced - pcm.size
        val nanos = zero + skipped * 1_000_000_000L / format.rate + start * 1_000_000_000L / 12000
        return TimedCaptureChunk(start, nanos, pcm, timeline.driftPpm)
    }
}
