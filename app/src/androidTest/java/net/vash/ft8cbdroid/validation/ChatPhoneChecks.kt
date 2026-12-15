package net.vash.ft8cbdroid.validation

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import net.vash.ft8cbdroid.MainActivity
import net.vash.ft8cbdroid.chat.*
import net.vash.ft8cbdroid.core.StationIdentity
import net.vash.ft8cbdroid.core.chat.*
import net.vash.ft8cbdroid.irc.AzzurraClient
import net.vash.ft8cbdroid.settings.StationSettingsUiState
import net.vash.ft8cbdroid.EightCbApp
import org.json.JSONObject

/** Synthetic station state never changes the device's saved station. Only chat-live connects to IRC. */
class ChatPhoneChecks(private val test: Instrumentation, private val run: String, private val scenario: String) {
    private val context get() = test.targetContext
    private fun main(block: () -> Unit) = test.runOnMainSync { block() }
    private fun click(label: String) = PhoneNavigation.click(test, label)
    private fun contains(node: AccessibilityNodeInfo?, text: String): Boolean {
        if (node == null) return false
        if (node.text?.toString() == text) return true
        return (0 until node.childCount).any { contains(node.getChild(it), text) }
    }
    private fun await(label: String, seconds: Int = 10, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + seconds * 1000
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) { "Timed out waiting for $label" }
            SystemClock.sleep(80)
        }
    }
    private fun shown(label: String) = await(label) { contains(PhoneNavigation.root(test), label) }

    fun run() {
        val report = JSONObject().put("run", run)
        var screen: MainActivity? = null
        var model: ChatViewModel? = null
        try {
            val current = test.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            screen = current
            await("station") { !current.receiveRuntime.station.uiState.value.isLoading }
            val original = current.receiveRuntime.station.uiState.value.saved
            click("Chat")
            shown("#xzgroup")
            shown("Disconnected")
            click("Operate")
            report.put("production_tab_starts_offline", true)

            val live = scenario == "chat-live"
            val station = MutableStateFlow(StationSettingsUiState(isLoading = false))
            var receive: ((ChatEvent) -> Unit)? = null
            var attempt = 0
            var sent = 0
            val scripted = ChatClient { _, emit ->
                receive = emit
                object : ChatSession {
                    override fun start() {
                        if (++attempt == 1) emit(ChatEvent.Ended("Nickname in use."))
                        else emit(ChatEvent.Joined)
                    }
                    override fun send(text: String): Boolean {
                        sent++
                        emit(ChatEvent.Message("CB_1AT_XY", "Test reply"))
                        return true
                    }
                    override fun close() = Unit
                }
            }
            lateinit var chat: ChatViewModel
            main {
                val factory = viewModelFactory { initializer { ChatViewModel(station, if (live) AzzurraClient else scripted) } }
                chat = ViewModelProvider(current, factory)["chat-fixture", ChatViewModel::class.java]
                model = chat
                current.setContent {
                    EightCbApp(station.collectAsState().value, chatContent = { openStation ->
                        ChatPanel(chat.uiState.collectAsState().value, chat, openStation)
                    })
                }
            }
            click("Chat")
            shown("Open Station")
            click("Open Station")
            shown("CB callsign")
            click("Chat")
            val identity = StationIdentity("989XZ981", "JN44")
            station.value = StationSettingsUiState(saved = identity, isLoading = false)
            shown("989XZ981  ·  IRC CB_989XZ981")
            shown("irc.azzurra.chat · TLS 6697")
            click("Connect")
            if (!live) {
                shown("Nickname in use.")
                click("Connect")
            }
            await("connection", 35) { chat.uiState.value.phase != ChatPhase.CONNECTING }
            check(chat.uiState.value.phase == ChatPhase.ONLINE) { chat.uiState.value.notice ?: "Join failed" }
            shown("Connected")
            if (live) {
                report.put("tls_and_fixed_channel_join", true)
                SystemClock.sleep(1500)
            } else {
                main { chat.edit("Local test") }
                click("Send")
                shown("Test reply")
                shown("1AT/XY")
                check(sent == 1)
                click("Operate")
                main { requireNotNull(receive)(ChatEvent.Message("CB_1XZ988", "Received while operating")) }
                click("Chat")
                shown("Connected")
                shown("Received while operating")
                shown("Test reply")
                check(attempt == 2)
                report.put("same_session_receives_while_on_operate", true)
                station.value = station.value.copy(draft = StationIdentity("26AT101", "JN44"))
                shown("Test reply")
                station.value = station.value.copy(saved = station.value.draft)
                shown("Disconnected")
                shown("26AT101  ·  IRC CB_26AT101")
                check(chat.uiState.value.messages.isEmpty() && chat.uiState.value.draft.isEmpty())
                click("Connect")
                shown("Connected")
                report.put("scripted_conflict_retry_send_receive_station_change", true)
            }
            click("Disconnect")
            shown("Disconnected")
            check(current.receiveRuntime.station.uiState.value.saved == original && chat.uiState.value.messages.isEmpty())
            report.put("disconnect_and_original_station", true).put("result", "PASS")
        } catch (e: Throwable) {
            report.put("result", "FAIL").put("error", e.toString())
        } finally {
            main { model?.disconnect(); screen?.finish() }
            File(context.cacheDir, "$scenario-report.json").writeText(report.toString())
        }
        test.finish(if (report.optString("result") == "PASS") Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle())
    }
}
