package net.vash.ft8cbdroid.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import net.vash.ft8cbdroid.core.StationIdentity
import net.vash.ft8cbdroid.core.chat.*
import net.vash.ft8cbdroid.irc.AzzurraClient
import net.vash.ft8cbdroid.settings.StationSettingsUiState

enum class ChatPhase { OFFLINE, CONNECTING, ONLINE }
data class ChatState(
    val call: String? = null,
    val phase: ChatPhase = ChatPhase.OFFLINE,
    val messages: List<ChatEvent.Message> = emptyList(),
    val draft: String = "",
    val notice: String? = null,
) {
    val nickname get() = call?.let(OperatorChat::nickname)
    val canSend get() = phase == ChatPhase.ONLINE && OperatorChat.validText(draft)
}

class ChatViewModel(private val station: StateFlow<StationSettingsUiState>, private val client: ChatClient) : ViewModel() {
    companion object {
        fun factory(station: StateFlow<StationSettingsUiState>) = viewModelFactory {
            initializer { ChatViewModel(station, AzzurraClient) }
        }
    }

    private val state = MutableStateFlow(ChatState())
    val uiState = state.asStateFlow()
    private var identity: StationIdentity? = null
    private var connection: ChatSession? = null
    private var generation = 0L

    init {
        viewModelScope.launch { station.map { it.saved }.distinctUntilChanged().collect { syncStation() } }
    }

    private fun syncStation(): Boolean {
        val saved = station.value.saved
        if (saved == identity) return true
        val changed = identity != null
        identity = saved
        disconnect()
        val call = saved?.takeIf { it.isValid && it == it.normalized() }?.callsign
        state.value = ChatState(call = call, notice = if (changed) "Station changed. Connect again to start a new session." else null)
        return false
    }

    fun connect() {
        if (!syncStation() || connection != null) return
        val call = state.value.call ?: return
        val ticket = ++generation
        state.value = ChatState(call, ChatPhase.CONNECTING)
        val session = client.session(call) { event ->
            viewModelScope.launch {
                if (ticket != generation || !syncStation()) return@launch
                when (event) {
                    ChatEvent.Joined -> state.value = state.value.copy(phase = ChatPhase.ONLINE)
                    is ChatEvent.Message -> if (state.value.phase == ChatPhase.ONLINE) append(event)
                    is ChatEvent.Ended -> {
                        disconnect()
                        state.value = state.value.copy(notice = event.reason)
                    }
                }
            }
        }
        connection = session
        session.start()
    }

    fun disconnect() {
        generation++
        connection?.close()
        connection = null
        state.value = ChatState(call = state.value.call)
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
        state.value = state.value.copy(messages = (state.value.messages + message).takeLast(OperatorChat.HISTORY))
    }

    override fun onCleared() = disconnect()
}
