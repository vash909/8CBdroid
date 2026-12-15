package net.vash.ft8cbdroid.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.vash.ft8cbdroid.core.StationIdentity
import net.vash.ft8cbdroid.core.chat.*
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import net.vash.ft8cbdroid.irc.AzzurraClient
import net.vash.ft8cbdroid.settings.StationSettingsUiState

enum class ChatPhase { OFFLINE, CONNECTING, ONLINE, RETRY_WAIT }
data class ChatState(
    val call: String? = null,
    val phase: ChatPhase = ChatPhase.OFFLINE,
    val messages: List<ChatLine> = emptyList(),
    val draft: String = "",
    val notice: String? = null,
    val retry: Int = 0,
    val preferences: ChatPreferences? = null,
    val muted: Set<String> = emptySet(),
    val saving: Boolean = false,
    val storageError: String? = null,
) {
    val nickname get() = call?.let(OperatorChat::nickname)
    val canSend get() = preferences?.accepted == true && phase == ChatPhase.ONLINE && OperatorChat.validText(draft)
}

class ChatViewModel(private val station: StateFlow<StationSettingsUiState>, private val client: ChatClient,
    private val store: ChatPreferencesStore) : ViewModel() {
    companion object {
        // One budget per explicit Connect, even if an unstable server briefly lets us join.
        val retrySeconds = listOf(2, 5, 10)
        fun factory(station: StateFlow<StationSettingsUiState>, store: ChatPreferencesStore) = viewModelFactory {
            initializer { ChatViewModel(station, AzzurraClient, store) }
        }
    }

    private val state = MutableStateFlow(ChatState())
    val uiState = state.asStateFlow()
    private var identity: StationIdentity? = null
    private var connection: ChatSession? = null
    private var pendingRetry: Job? = null
    private var generation = 0L

    init {
        reloadPreferences()
        viewModelScope.launch { station.map { it.saved }.distinctUntilChanged().collect { syncStation() } }
    }

    fun reloadPreferences() = preferences(null)
    fun acceptRules() = preferences { it.copy(acceptedVersion = ChatPreferences.RULES_VERSION) }

    fun block(nick: String, enabled: Boolean) {
        val key = nickKey(nick)
        preferences { it.copy(blocked = if (enabled) it.blocked + key else it.blocked - key) }
    }

    fun mute(nick: String, enabled: Boolean) {
        val key = nickKey(nick)
        val current = state.value
        state.value = current.copy(muted = if (enabled) current.muted + key else current.muted - key,
            messages = if (enabled) current.messages.filterNot { nickKey(it.nick) == key } else current.messages)
    }

    private fun preferences(change: ((ChatPreferences) -> ChatPreferences)?) {
        if (state.value.saving) return
        state.value = state.value.copy(saving = true, storageError = null)
        viewModelScope.launch {
            try {
                val prefs = if (change == null) store.read() else store.update(change)
                val current = state.value
                state.value = current.copy(preferences = prefs, saving = false,
                    messages = current.messages.filterNot { nickKey(it.nick) in prefs.blocked })
            } catch (_: IOException) {
                state.value = state.value.copy(saving = false, storageError = "Could not read or save chat preferences. Please retry.")
            }
        }
    }

    private fun syncStation(): Boolean {
        val saved = station.value.saved
        if (saved == identity) return true
        val changed = identity != null
        identity = saved
        disconnect()
        val call = saved?.takeIf { it.isValid && it == it.normalized() }?.callsign
        state.value = state.value.copy(call = call, notice = if (changed) "Station changed. Connect again to start a new session." else null)
        return false
    }

    fun connect() {
        if (!syncStation() || state.value.preferences?.accepted != true || state.value.phase != ChatPhase.OFFLINE) return
        open()
    }

    private fun open() {
        if (!syncStation()) return
        val call = state.value.call ?: return
        val ticket = ++generation
        state.value = state.value.copy(phase = ChatPhase.CONNECTING, notice = null)
        // Bound pending UI work as well as visible history. Control events always get through.
        val pending = AtomicInteger()
        val session = client.session(call) { event ->
            if (event is ChatEvent.Message && pending.incrementAndGet() > OperatorChat.HISTORY) {
                pending.decrementAndGet()
                return@session
            }
            viewModelScope.launch {
                if (event is ChatEvent.Message) pending.decrementAndGet()
                if (ticket != generation || !syncStation()) return@launch
                when (event) {
                    ChatEvent.Joined -> state.value = state.value.copy(phase = ChatPhase.ONLINE)
                    is ChatEvent.Message -> if (state.value.phase == ChatPhase.ONLINE) append(event)
                    is ChatEvent.Ended -> ended(event)
                }
            }
        }
        connection = session
        session.start()
    }

    private fun ended(event: ChatEvent.Ended) {
        val current = state.value
        val seconds = retrySeconds.getOrNull(current.retry)
        if (!event.retryable || seconds == null) {
            disconnect()
            val reason = if (event.retryable) "Automatic retries exhausted. Connect again when ready." else event.reason
            state.value = state.value.copy(notice = reason)
            return
        }
        val ticket = ++generation
        connection?.close()
        connection = null
        state.value = current.copy(phase = ChatPhase.RETRY_WAIT, retry = current.retry + 1, notice = event.reason)
        pendingRetry = viewModelScope.launch {
            delay(seconds * 1000L)
            if (ticket != generation) return@launch
            pendingRetry = null
            open()
        }
    }

    fun disconnect() {
        generation++
        pendingRetry?.cancel()
        pendingRetry = null
        connection?.close()
        connection = null
        state.value = state.value.copy(phase = ChatPhase.OFFLINE, messages = emptyList(), draft = "",
            notice = null, retry = 0, muted = emptySet())
    }

    fun edit(text: String) {
        if (syncStation() && state.value.phase == ChatPhase.ONLINE && text.length <= OperatorChat.MAX_BYTES)
            state.value = state.value.copy(draft = text, notice = null)
    }

    fun send() {
        if (!syncStation() || !state.value.canSend) return
        val current = state.value
        if (connection?.send(current.draft) != true) {
            state.value = current.copy(notice = "Message not queued. Check your connection.")
            return
        }
        append(ChatEvent.Message(requireNotNull(current.nickname), current.draft))
        state.value = state.value.copy(draft = "", notice = null)
    }

    private fun append(message: ChatEvent.Message) {
        val current = state.value
        val key = nickKey(message.nick)
        if (message.nick != current.nickname && (key in current.muted || key in current.preferences?.blocked.orEmpty())) return
        val line = ChatLine(message.nick, message.text)
        state.value = current.copy(messages = (current.messages + line).takeLast(OperatorChat.HISTORY))
    }

    override fun onCleared() = disconnect()
}
