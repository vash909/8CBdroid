package net.vash.ft8cbdroid

import net.vash.ft8cbdroid.core.*

class PendingAudioEngine : AudioEngine {
    override suspend fun startReceive(route: AudioRoute) = pending()
    override suspend fun playTransmit(pcm: ShortArray, sampleRateHz: Int) = pending()
    override suspend fun stop() = Unit
    private fun pending() = BackendResult.Unavailable("Combined audio RX/TX is pending; microphone capture uses MicrophoneCapture")
}
