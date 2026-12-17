package net.vash.ft8cbdroid.validation

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import net.vash.ft8cbdroid.MainActivity
import net.vash.ft8cbdroid.core.StationIdentity
import net.vash.ft8cbdroid.core.radio.ScheduledPtt
import net.vash.ft8cbdroid.operate.*
import net.vash.ft8cbdroid.audio.AndroidAudioPreview
import net.vash.ft8cbdroid.core.Ft8PcmSlot
import net.vash.ft8cbdroid.core.audio.*
import net.vash.ft8cbdroid.core.message.EncodingMode
import net.vash.ft8cbdroid.core.time.*
import net.vash.ft8cbdroid.dsp.NativeFt8Engine
import net.vash.ft8cbdroid.message.*
import org.json.JSONObject

/** Test APK only. No audio is sent to any device by the simulated USB sink. */
class UsbOutputPhoneChecks(private val test: Instrumentation, private val run: String) {
    private val usb = PreviewOutput(-17, "USB output · Fixture · 17", usb = true)
    private val context = test.targetContext
    private fun click(label: String) = PhoneNavigation.click(test, label)
    private fun await(label: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 6000
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) { "Timed out waiting for $label" }
            SystemClock.sleep(30)
        }
    }

    private inner class Sink : ScheduledAudioPreview {
        override val outputs = MutableStateFlow(listOf(PreviewOutput(1, "Speaker fixture"), usb))
        override suspend fun measureLatency(outputId: Int): OutputLatency {
            check(outputId == usb.id)
            return OutputLatency(outputId, 0, 60_000_000, 0, SystemClock.elapsedRealtimeNanos())
        }
        override suspend fun play(slot: Ft8PcmSlot, outputId: Int, settings: PreviewSettings,
            update: (PreviewReport) -> Unit) {
            check(outputId == usb.id)
            awaitCancellation()
        }
        override suspend fun playScheduled(slot: Ft8PcmSlot, outputId: Int, settings: PreviewSettings,
            plan: ScheduledSlot, clock: ReceiveClock, update: (PreviewReport) -> Unit) {
            check(outputId == usb.id && plan.latency.outputId == outputId)
            val pcm = previewSamples(slot, settings)
            UsbOutputGuard.requireSilence(pcm)
            val guard = UsbOutputGuard(17, 0)
            var written = 0
            while (written < pcm.size) {
                guard.verify(17, 0, written / 12L)
                written += guard.nextWrite(written, pcm.size, true)
            }
            guard.verify(17, 0, 15000, final = true)
            update(PreviewReport(usb.label, 12000, written, written.toLong(), 0.0, plan.utcMillis))
        }
        override fun close() = Unit
    }

    fun run() {
        val report = JSONObject().put("run", run).put("physical_usb", false)
        var activity: MainActivity? = null
        try {
            val current = test.startActivitySync(Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            activity = current
            AndroidAudioPreview(context, allowUsb = true).use { real ->
                val missing = Int.MIN_VALUE
                check(real.outputs.value.none { it.id == missing })
                check(runCatching { runBlocking { real.measureLatency(missing) } }.exceptionOrNull() is PreviewException)
            }
            report.put("missing_usb_rejected", true)
            val sink = Sink()
            val clock = ReceiveClock(TimeSource { ClockReading(SystemClock.elapsedRealtimeNanos(), System.currentTimeMillis()) })
            val now = clock.source.read()
            clock.apply(TimeMeasurement("fixture", now.monotonicNanos, now.unixMillis * 1000000, 1.0, now))
            lateinit var model: WaveformViewModel
            test.runOnMainSync {
                val factory = viewModelFactory { initializer {
                    WaveformViewModel(NativeFt8Engine(), WaveformExporter { _, _ -> }, preview = sink, clock = clock)
                } }
                model = ViewModelProvider(current, factory)["output-fixture", WaveformViewModel::class.java]
                model.generate("CQ 1AT106", EncodingMode.AUTOMATIC)
                current.setContent {
                    MaterialTheme {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            WaveformPanel(model.uiState.collectAsState().value, false, true, {}, {}, {}, {}, {}, {},
                                onPreviewOutput = model::selectOutput, onPlayPreview = model::playPreview,
                                onStopPreview = { model.stopPreview() }, onMeasureLatency = model::measureLatency,
                                onQueueSlot = model::queueSlot)
                        }
                    }
                }
            }
            await("generated waveform") { model.uiState.value.canSave }
            check(model.uiState.value.outputId == null)
            click(usb.label)
            click("Measure USB latency")
            await("route latency") { model.uiState.value.latency?.outputId == usb.id }
            click("Queue one UTC slot")
            await("complete slot") { model.uiState.value.playback?.playedFrames == 180000L }
            check(model.uiState.value.error == null)
            report.put("simulated_frames", 180000)
            click("Play USB preview")
            await("playing") { model.uiState.value.isPlaying }
            click("Stop preview")
            await("stop") { !model.uiState.value.isPlaying }
            click("Play USB preview")
            await("second preview") { model.uiState.value.isPlaying }
            sink.outputs.value = sink.outputs.value.take(1)
            await("detach") { !model.uiState.value.isPlaying && model.uiState.value.outputId == null }
            check(model.uiState.value.latency == null && !model.uiState.value.canPlay)
            report.put("stop_and_detach_without_fallback", true)
            val manualSink = Sink()
            var receiving = true
            val coordinator = PhoneAudioCoordinator(object : PhoneAudioReceiver {
                override fun blockStarts(blocked: Boolean) = Unit
                override suspend fun pause(): () -> Boolean {
                    check(receiving)
                    receiving = false
                    return { receiving = true; true }
                }
            })
            lateinit var manual: ManualOperatingViewModel
            test.runOnMainSync {
                val factory = viewModelFactory { initializer {
                    ManualOperatingViewModel(NativeFt8Engine(), manualSink, coordinator, clock, { receiving })
                } }
                manual = ViewModelProvider(current, factory)["manual-usb", ManualOperatingViewModel::class.java]
                current.setContent {
                    MaterialTheme {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            ManualOperatingPanel(manual.uiState.collectAsState().value,
                                ManualActions(output = manual::output, calibrate = manual::calibrate))
                        }
                    }
                }
            }
            for (cat in listOf(false, true)) {
                val route = ManualRoute(AudioInputKind.USB, usbOutput = true, cat = cat)
                test.runOnMainSync {
                    manual.context(StationIdentity("1AT106", "JN45"), true, 27265000, cat, route)
                    check(manual.uiState.value.outputs == listOf(usb) && manual.uiState.value.outputId == null)
                }
                click(usb.label)
                click("Calibrate USB")
                await("manual latency") { manual.uiState.value.canArm }
                var keyed = false
                test.runOnMainSync {
                    manual.enableTx(if (cat) ScheduledPtt { _, _, play ->
                        check(!receiving)
                        keyed = true
                        play()
                    } else null)
                    check(manual.uiState.value.armed)
                    manual.send()
                }
                await("manual recovery") { !manual.uiState.value.busy }
                check(receiving && keyed == cat && manual.uiState.value.sent.first().route == route)
            }
            report.put("manual_usb_vox_and_cat", true).put("result", "PASS")
        } catch (error: Throwable) {
            report.put("result", "FAIL").put("error", error.toString())
        } finally {
            test.runOnMainSync { activity?.finish() }
            File(context.cacheDir, "usb-output-report.json").writeText(report.toString())
        }
        test.finish(if (report.optString("result") == "PASS") Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle())
    }
}
