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
import java.net.InetSocketAddress
import java.net.DatagramSocket
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import net.vash.ft8cbdroid.irc.TlsIrcClient
import kotlinx.coroutines.flow.MutableStateFlow
import net.vash.ft8cbdroid.MainActivity
import net.vash.ft8cbdroid.chat.*
import net.vash.ft8cbdroid.core.StationIdentity
import net.vash.ft8cbdroid.core.chat.*
import net.vash.ft8cbdroid.irc.AzzurraClient
import net.vash.ft8cbdroid.settings.StationSettingsUiState
import net.vash.ft8cbdroid.EightCbApp
import org.json.JSONObject

/** Synthetic station state never changes the device's saved station. Only chat-live uses the public service. */
class ChatPhoneChecks(private val test: Instrumentation, private val run: String, private val scenario: String, private val fixture: String?) {
    private val reports = mutableListOf<ChatReport>()
    private fun captureEmail(report: ChatReport): Boolean {
        val intent = reportIntent(report)
        val uri = requireNotNull(intent.data)
        check(intent.action == Intent.ACTION_SENDTO && uri.scheme == "mailto")
        val encoded = requireNotNull(uri.encodedSchemeSpecificPart)
        check(encoded.substringBefore('?') == "info@xzgroup.net")
        check(encoded.substringAfter('?').split('&').size == 2)
        check(android.net.Uri.decode(encoded.substringAfter("&body=")) == report.body)
        reports.add(report)
        return true
    }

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

    /** Trust a one-run local CA only inside this test client. No system or application trust changes. */
    private fun loopbackClient(): ChatClient {
        val (port, encoded) = requireNotNull(fixture).split(':', limit = 2)
        val address = InetSocketAddress("127.0.0.1", port.toInt())
        val ca = CertificateFactory.getInstance("X.509").generateCertificate(
            android.util.Base64.decode(encoded, android.util.Base64.URL_SAFE).inputStream())
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("fixture", ca)
        }
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
        val tls = SSLContext.getInstance("TLS").apply { init(null, trust.trustManagers, null) }
        return TlsIrcClient({ address }, { tls.socketFactory })
    }

    private fun recovery(chat: ChatViewModel, report: JSONObject) {
        shown("First session")
        main { chat.edit("Send once") }
        click("Send")
        await("retry delay") { chat.uiState.value.phase == ChatPhase.RETRY_WAIT }
        check(!chat.uiState.value.canSend)
        click("Operate")
        await("rejoined channel", 20) { chat.uiState.value.messages.any { it.text == "After reconnect" } }
        click("Chat")
        shown("After reconnect")
        val recovered = chat.uiState.value
        check(recovered.retry == 1 && recovered.messages.map { it.text } ==
            listOf("First session", "Send once", "After reconnect"))
        report.put("rejoined_without_replay_or_private_messages", true)
        main { chat.edit("Start peer") }
        click("Send")
        shown("Sample &cc=ignored")
        click("Actions for CB_26AT101")
        click("Report user")
        click("Spam or scam")
        click("Open email")
        check(reports.single().let { !it.includeText && "Sample" !in it.body })
        click("Actions for CB_26AT101")
        click("Report message")
        click("Harassment or hate")
        click("Cancel")
        check(reports.size == 1)
        click("Actions for CB_26AT101")
        click("Report message")
        click("Harassment or hate")
        click("Open email")
        check(reports.size == 2 && reports.last().body.endsWith("Sample &cc=ignored"))
        click("Actions for CB_26AT101")
        click("Block on this device")
        await("blocked") { "cb_26at101" in chat.uiState.value.preferences?.blocked.orEmpty() }
        main { chat.edit("Start flood") }
        click("Send")
        await("flood completed") { chat.uiState.value.messages.any { it.text == "After flood" } }
        check(chat.uiState.value.messages.size <= OperatorChat.HISTORY)
        check(chat.uiState.value.messages.none { it.nick.equals("cb_26at101", true) })
        report.put("user_message_reports_cancel_and_block_during_flood", true)
        main { chat.edit("End fixture") }
        click("Send")
        shown("Removed from #xzgroup.")
        check(chat.uiState.value.phase == ChatPhase.OFFLINE)
        for (failure in listOf("wrong_host", "untrusted_issuer")) {
            click("Connect")
            shown("Secure connection failed. Check device time and network.")
            check(chat.uiState.value.phase == ChatPhase.OFFLINE)
            report.put(failure + "_rejected", true)
        }
        click("Connect")
        shown("Retry 1/3 in 2 s")
        click("Disconnect")
        SystemClock.sleep(2600)
        check(chat.uiState.value.phase == ChatPhase.OFFLINE)
        report.put("kick_and_manual_stop_cancel_recovery", true)
    }

    fun run() {
        val report = JSONObject().put("run", run)
        var screen: MainActivity? = null
        var model: ChatViewModel? = null
        var stopLan: (() -> Unit)? = null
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

            val controlled = scenario == "chat-recovery"
            val runtime = current.receiveRuntime
            if (controlled) {
                val lan = runtime.lan
                await("profiles") { runtime.profiles.uiState.value.ready && runtime.logbook.uiState.value.loaded }
                check(!runtime.session.uiState.value.active && !runtime.manual.uiState.value.hasTxOperation)
                val before = runtime.logbook.uiState.value.snapshot
                val source = runtime.profiles.uiState.value.receiveLan
                val port = DatagramSocket(0).use { it.localPort }
                stopLan = {
                    val retained = lan.uiState.value.active && lan.uiState.value.connection.listenPort == port
                    main { runtime.stop() }
                    await("stop LAN") { !lan.uiState.value.active && !runtime.session.uiState.value.active }
                    main { runtime.profiles.temporarySource(source) }
                    check(retained && runtime.logbook.uiState.value.snapshot == before)
                    report.put("lan_and_log_preserved", true)
                }
                main {
                    runtime.profiles.temporarySource(true)
                    lan.changeAddress("127.0.0.1")
                    lan.changePort(port.toString())
                    lan.start()
                }
                await("LAN listening") { lan.uiState.value.active }
            }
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
            val client = when (scenario) {
                "chat-live" -> AzzurraClient
                "chat-recovery" -> loopbackClient()
                else -> scripted
            }
            val store = object : ChatPreferencesStore {
                var value = ChatPreferences()
                override suspend fun read() = value
                override suspend fun update(change: (ChatPreferences) -> ChatPreferences) = change(value).also { value = it }
            }
            lateinit var chat: ChatViewModel
            main {
                val factory = viewModelFactory { initializer { ChatViewModel(station, client, store) } }
                chat = ViewModelProvider(current, factory)["chat-fixture", ChatViewModel::class.java]
                model = chat
                current.setContent {
                    EightCbApp(station.collectAsState().value, chatContent = { openStation ->
                        ChatPanel(chat.uiState.collectAsState().value, chat, openStation, ::captureEmail)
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
            check(chat.uiState.value.preferences?.accepted == false)
            click("Review chat rules")
            click("Close")
            check(chat.uiState.value.preferences?.accepted == false)
            click("Review chat rules")
            click("Accept rules")
            shown("Chat rules")
            check(store.value.accepted)
            report.put("explicit_rules_acceptance", true)
            click("Connect")
            if (scenario == "chat-ui") {
                shown("Nickname in use.")
                click("Connect")
            }
            await("connection", 35) { chat.uiState.value.phase != ChatPhase.CONNECTING }
            check(chat.uiState.value.phase == ChatPhase.ONLINE) { chat.uiState.value.notice ?: "Join failed" }
            shown("Connected")
            if (controlled) recovery(chat, report)
            else if (scenario == "chat-live") {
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
                click("Actions for CB_1XZ988")
                click("Mute for this session")
                main { requireNotNull(receive)(ChatEvent.Message("cb_1xz988", "Hidden")) }
                check(chat.uiState.value.messages.none { it.nick.equals("cb_1xz988", true) })
                click("Muted & blocked")
                click("Unmute cb_1xz988")
                click("Close")
                main { requireNotNull(receive)(ChatEvent.Message("cb_1xz988", "Visible again")) }
                shown("Visible again")
                report.put("mute_and_unmute", true)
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
            if (controlled) {
                click("Muted & blocked")
                click("Unblock cb_26at101")
                click("Close")
                check(store.value.blocked.isEmpty())
            } else click("Disconnect")
            shown("Disconnected")
            check(current.receiveRuntime.station.uiState.value.saved == original && chat.uiState.value.messages.isEmpty())
            report.put("disconnect_and_original_station", true).put("result", "PASS")
        } catch (e: Throwable) {
            report.put("result", "FAIL").put("error", e.toString())
        } finally {
            runCatching { stopLan?.invoke() }.onFailure { report.put("cleanup_error", it.toString()).put("result", "FAIL") }
            main { model?.disconnect(); screen?.finish() }
            File(context.cacheDir, "$scenario-report.json").writeText(report.toString())
        }
        test.finish(if (report.optString("result") == "PASS") Activity.RESULT_OK else Activity.RESULT_CANCELED, Bundle())
    }
}
