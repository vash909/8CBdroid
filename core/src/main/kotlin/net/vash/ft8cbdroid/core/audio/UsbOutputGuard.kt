package net.vash.ft8cbdroid.core.audio

/** One USB stream. Only the original leading silence may enter an unverified route. */
class UsbOutputGuard(private val deviceId: Int, private val inventory: Long) {
    private var confirmed = false
    private var failed = false

    fun verify(actual: Int?, generation: Long, elapsedMillis: Long, final: Boolean = false) {
        if (failed || inventory != generation ||
            (actual != deviceId && (actual != null || confirmed || elapsedMillis >= 500 || final))) {
            failed = true
            throw PreviewException("USB output lost or rerouted. Reconnect, select the output and measure latency again.")
        }
        if (actual == deviceId) confirmed = true
    }

    fun nextWrite(written: Int, total: Int, timingReady: Boolean): Int {
        require(written in 0..total)
        if (failed) throw PreviewException("USB output stopped.")
        val limit = if (confirmed && timingReady) total else minOf(total, SILENCE_FRAMES)
        return (limit - written).coerceIn(0, 240)
    }

    companion object {
        const val SILENCE_FRAMES = 9600
        fun requireSilence(pcm: FloatArray) {
            if (pcm.size < SILENCE_FRAMES || (0 until SILENCE_FRAMES).any { pcm[it] != 0f })
                throw PreviewException("USB output requires the original FT8 leading silence.")
        }
    }
}
