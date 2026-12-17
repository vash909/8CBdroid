package net.vash.ft8cbdroid.core

import net.vash.ft8cbdroid.core.audio.*
import org.junit.Assert.*
import org.junit.Test

class UsbOutputGuardTest {
    @Test fun unknownRouteAndUnconfirmedTimeCanOnlyQueueSilence() {
        val gate = UsbOutputGuard(7, 4)
        val pcm = FloatArray(180000) { if (it >= 9600) .5f else 0f }
        UsbOutputGuard.requireSilence(pcm)
        gate.verify(null, 4, 100)
        assertEquals(100, gate.nextWrite(9500, pcm.size, true))
        assertEquals(0, gate.nextWrite(9600, pcm.size, true))
        gate.verify(7, 4, 120)
        assertEquals(0, gate.nextWrite(9600, pcm.size, false))
        pcm[0] = .01f
        assertThrows(PreviewException::class.java) { UsbOutputGuard.requireSilence(pcm) }
    }

    @Test fun partialWritesDeliverEveryFrameExactlyOnce() {
        val gate = UsbOutputGuard(7, 4)
        val pcm = FloatArray(180000) { if (it < 9600) 0f else it / 180000f }
        val received = FloatArray(pcm.size)
        var written = 0
        while (written < pcm.size) {
            gate.verify(7, 4, written / 12L)
            val count = minOf(133, gate.nextWrite(written, pcm.size, true))
            assertTrue(count in 1..240)
            pcm.copyInto(received, written, written, written + count)
            written += count
        }
        gate.verify(7, 4, 15000, final = true)
        assertEquals(180000, written)
        assertArrayEquals(pcm, received, 0f)
    }

    @Test fun lossReplacementAndSpeakerFallbackAreTerminal() {
        for ((actual, inventory) in listOf(null to 4L, 3 to 4L, 7 to 5L, -1 to 4L)) {
            val gate = UsbOutputGuard(7, 4)
            gate.verify(7, 4, 20)
            assertThrows(PreviewException::class.java) { gate.verify(actual, inventory, 3000) }
            assertThrows(PreviewException::class.java) { gate.nextWrite(36000, 180000, true) }
            assertThrows(PreviewException::class.java) { gate.verify(7, 4, 3010) }
        }
    }

    @Test fun initialMismatchTimeoutOrUnverifiedCompletionFails() {
        assertThrows(PreviewException::class.java) { UsbOutputGuard(7, 4).verify(8, 4, 0) }
        assertThrows(PreviewException::class.java) { UsbOutputGuard(7, 4).verify(null, 4, 500) }
        assertThrows(PreviewException::class.java) { UsbOutputGuard(7, 4).verify(null, 4, 100, true) }
    }
}
