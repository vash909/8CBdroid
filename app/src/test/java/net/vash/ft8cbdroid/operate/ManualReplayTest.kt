package net.vash.ft8cbdroid.operate

import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import net.vash.ft8cbdroid.core.*
import net.vash.ft8cbdroid.validation.ManualReplay
import net.vash.ft8cbdroid.validation.verifyReplayAdif
import net.vash.ft8cbdroid.core.logbook.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ManualReplayTest {
    @Test fun bothRolesAcrossAllManualRoutes() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            // The phone runs this same sequence with the native encoder and decoder.
            val loopback = object : Ft8Engine {
                lateinit var wire: Ft8Payload77
                override suspend fun encode(payload: Ft8Payload77, audioFrequencyHz: Float, peakAmplitude: Float): Ft8PcmSlot {
                    wire = payload
                    return Ft8PcmSlot.fromSamples(FloatArray(Ft8PcmSlot.sampleCount))
                }
                override suspend fun decode(slot: Ft8PcmSlot, profile: Ft8DecodeProfile) =
                    Ft8DecodeResult(listOf(Ft8DecodedFrame(wire, .5f, 1500f, 10)), 1)
            }
            val lines = File("../core/src/test/resources/wsjtcb/qso-progression.tsv").readLines()
            val entries = withTimeout(60_000) { ManualReplay(lines, loopback, dispatcher).run() }
            check(entries.size == 6)
            verifyReplayAdif(entries.map { QsoRecord(it.id, it.id, 1, QsoOrigin.LOCAL_AUDIO, it.details, it.txAudioHz) })
        } finally { Dispatchers.resetMain() }
    }
}
