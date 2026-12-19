package net.vash.ft8cbdroid.ui

import androidx.compose.ui.graphics.luminance
import net.vash.ft8cbdroid.audio.CaptureUiState
import net.vash.ft8cbdroid.core.StationIdentity
import net.vash.ft8cbdroid.core.audio.*
import net.vash.ft8cbdroid.core.profile.OperatingProfile
import net.vash.ft8cbdroid.core.qso.CbAutoSequenceState
import net.vash.ft8cbdroid.lan.LanUiState
import net.vash.ft8cbdroid.operate.*
import net.vash.ft8cbdroid.profile.ProfilesUiState
import net.vash.ft8cbdroid.receive.*
import net.vash.ft8cbdroid.settings.StationSettingsUiState
import net.vash.ft8cbdroid.time.TimeUiState
import org.junit.Assert.*
import org.junit.Test

class SetupGuideTest {
    private val ready = ProfilesUiState(applied = OperatingProfile(), busy = false)
    private val capture = CaptureUiState(inputs = listOf(AudioInput(8, "Microphone", AudioInputKind.PHONE)), selectedId = 8)
    private val manual = ManualOperatingState(available = true)
    private val clock = TimeUiState(loading = false, periodCorrected = true)

    @Test fun startupWaitsForSavedIdentityAndKeepsRunningSessionsAccessible() {
        val station = StationSettingsUiState()
        assertNull(initialPage(station, false))
        assertEquals(AppDestination.OPERATE, initialPage(station, true))
        val blank = station.copy(isLoading = false, saved = StationIdentity())
        val valid = StationIdentity("1AT106", "JN45")
        assertEquals(AppDestination.GUIDE, initialPage(blank.copy(draft = valid), false))
        assertEquals(AppDestination.OPERATE, initialPage(blank.copy(saved = valid), false))
        assertEquals(AppDestination.SETTINGS, AppDestination.GUIDE.tab)
    }

    @Test fun listeningRequiresMatchingBackendPrerequisitesButNoTxSetup() {
        fun start(profile: ProfilesUiState = ready, input: CaptureUiState = capture, time: TimeUiState = clock,
            session: ReceiveSessionState = ReceiveSessionState(), tx: ManualOperatingState = manual,
            lan: LanUiState = LanUiState()) = canStartGuidedRx(profile, input, lan, time, session, tx)
        assertTrue(start())
        assertFalse(start(profile = ready.copy(busy = true)))
        assertFalse(start(input = CaptureUiState()))
        assertFalse(start(time = TimeUiState()))
        assertFalse(start(session = ReceiveSessionState(phase = ReceivePhase.STARTING)))
        assertFalse(start(tx = manual.copy(armed = true)))
        val desktop = ready.copy(receiveLan = true)
        assertTrue(start(desktop, CaptureUiState(), TimeUiState()))
        assertFalse(start(desktop, lan = LanUiState(port = "0")))
        assertTrue(routeSummary(OperatingSource.LAN, capture, manual).contains("Receive only"))
        assertEquals("Microphone → Phone speaker · VOX", routeSummary(OperatingSource.LOCAL, capture, manual))
    }

    @Test fun usingLastCorrectionKeepsRxAndWarningWhileMissingTimeBlocksLocalRx() {
        val held = clock.copy(refreshWarning = "Offline")
        assertTrue(held.clockLabel().contains("warning"))
        assertTrue(canStartGuidedRx(ready, capture, LanUiState(), held, ReceiveSessionState(), manual))
        assertEquals("Time not synchronized", held.copy(periodCorrected = false).clockLabel())
        assertEquals("Synchronizing time…", TimeUiState(refreshing = true).clockLabel())
    }

    @Test fun staleOrDetachedCalibrationNeverAppearsReady() {
        val selected = manual.copy(outputId = 2, outputs = listOf(PreviewOutput(2, "Phone speaker")),
            latency = OutputLatency(2, 0, 1000000, 0, 0))
        assertTrue(selected.calibratedAt(1_199_999_999_999))
        assertFalse(selected.calibratedAt(1_200_000_000_000))
        assertFalse(selected.copy(outputId = 7).calibratedAt(0))
        assertFalse(selected.copy(outputs = emptyList()).calibratedAt(0))
        assertFalse(selected.copy(outputs = listOf(PreviewOutput(2, "Phone speaker", inventory = 1))).calibratedAt(0))
    }

    @Test fun ownerDistinguishesArmingAutomaticOutputBenchAndIdle() {
        assertEquals("TX off", outputOwnerLabel(manual, false))
        assertEquals("Manual TX armed", outputOwnerLabel(manual.copy(armed = true), false))
        assertEquals("AutoSeq", outputOwnerLabel(manual.copy(autoSequence = CbAutoSequenceState(active = true)), false))
        assertEquals("Message tools", outputOwnerLabel(manual, true))
    }

    @Test fun guideTextMaintainsReadableContrastOnBothSurfaces() {
        for (surface in listOf(RadioColors.background, RadioColors.panel)) {
            for (text in listOf(RadioColors.gold, RadioColors.olive, RadioColors.ink, RadioColors.muted, RadioColors.error)) {
                assertTrue("Insufficient contrast for $text on $surface",
                    (text.luminance() + 0.05) / (surface.luminance() + 0.05) >= 4.5)
            }
        }
    }
}
