package net.vash.ft8cbdroid.core

import net.vash.ft8cbdroid.core.audio.*
import org.junit.Assert.*
import org.junit.Test

class CaptureAdapterTest {
    @Test fun negotiationRespectsUsbCapabilitiesAndKeepsPhoneMono() {
        val stereo = CaptureFormat(44100, 2)
        assertEquals(listOf(stereo), CaptureFormat.candidates(true, intArrayOf(44100), intArrayOf(2)))
        assertTrue(CaptureFormat.candidates(true, intArrayOf(96000), intArrayOf(1)).isEmpty())
        assertTrue(CaptureFormat.candidates(true, intArrayOf(), intArrayOf(6)).isEmpty())
        assertEquals(4, CaptureFormat.candidates(true, intArrayOf(), intArrayOf()).size)
        assertEquals(listOf(CaptureFormat(48000, 1), CaptureFormat(44100, 1)),
            CaptureFormat.candidates(false, intArrayOf(96000), intArrayOf(2)))
    }

    @Test fun noSamplesUntilConfirmedAndDrainedThenLossIsTerminal() {
        val guard = UsbInputGuard(4)
        assertFalse(guard.checkRoute(null, true))
        assertTrue(guard.checkRoute(4, true))
        assertFalse(guard.accept(96))
        assertFalse(guard.accept(0))
        assertTrue(guard.accept(96))
        assertThrows(CaptureException::class.java) { guard.checkRoute(null, true) }
        assertThrows(CaptureException::class.java) { guard.checkRoute(4, true) }
        assertFalse(guard.accept(96))
    }

    @Test fun rejectFallbackAndUnplugEvenIfRouteStillCached() {
        for (actual in listOf(1, 4)) {
            val guard = UsbInputGuard(4)
            assertTrue(guard.checkRoute(4, true))
            assertThrows(CaptureException::class.java) { guard.checkRoute(actual, actual != 4) }
            assertFalse(guard.accept(96))
        }
    }

    @Test fun stereoFramesUseOnlyLeftAndKeepUtcAcrossReadBoundaries() {
        for (rate in listOf(44100, 48000)) {
            val adapter = CaptureAdapter(CaptureFormat(rate, 2), rate / 5)
            val reference = CaptureResampler(rate)
            adapter.skip(rate / 100)
            var last: TimedCaptureChunk? = null
            repeat(50) { index ->
                val samples = ShortArray(rate / 50) { (it * 17 + index).toShort() }
                val stereo = ShortArray(samples.size * 2) { if (it % 2 == 0) samples[it / 2] else Short.MAX_VALUE }
                val pcm = adapter.convert(stereo, stereo.size)
                assertArrayEquals(reference.process(samples), pcm, 0f)
                val nanos = 1_010_000_000L + (index + 1) * 20_000_000L
                last = adapter.timed(pcm, CaptureTimestamp(adapter.frames + rate / 100, nanos), nanos)
            }
            assertEquals(rate.toLong(), adapter.frames)
            assertEquals(12000L, adapter.produced)
            assertEquals(1_990_000_000L - 64_000_000_000L / rate, requireNotNull(last).firstSampleNanos)
            assertThrows(CaptureException::class.java) { adapter.timed(floatArrayOf(0f), null, 2_010_000_000L) }
            assertThrows(CaptureException::class.java) {
                adapter.timed(floatArrayOf(0f), CaptureTimestamp(0, 2_010_000_000L), 2_010_000_000L)
            }
            assertThrows(CaptureException::class.java) { adapter.convert(ShortArray(3), 3) }
        }
    }
}
