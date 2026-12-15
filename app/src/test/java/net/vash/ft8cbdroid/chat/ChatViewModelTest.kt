package net.vash.ft8cbdroid.chat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import net.vash.ft8cbdroid.core.StationIdentity
import net.vash.ft8cbdroid.core.chat.*
import net.vash.ft8cbdroid.settings.StationSettingsUiState
import org.junit.Assert.*
import org.junit.Before
import org.junit.After
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {
    private val station = MutableStateFlow(StationSettingsUiState())
    private val sessions = mutableListOf<Session>()
    private val dispatcher = StandardTestDispatcher()
    private val client = ChatClient { call, deliver -> Session(call, deliver).also(sessions::add) }
    private lateinit var model: ChatViewModel
    private val state get() = model.uiState.value
    private fun saved(call: String) = StationSettingsUiState(saved = StationIdentity(call, "JN44"), isLoading = false)

    private class Session(val call: String, val deliver: (ChatEvent) -> Unit) : ChatSession {
        var closed = false
        val sent = mutableListOf<String>()
        override fun start() = Unit
        override fun close() { closed = true }
        override fun send(text: String) = sent.add(text)
    }

    @Before fun setup() {
        Dispatchers.setMain(dispatcher)
        model = ChatViewModel(station, client)
    }
    @After fun reset() { model.disconnect(); Dispatchers.resetMain() }

    @Test fun onlySavedIdentityCanConnect() = runTest(dispatcher) {
        model.connect()
        station.value = saved("bad")
        advanceUntilIdle()
        model.connect()
        assertTrue(sessions.isEmpty())
        station.value = saved("1AT/XY")
        advanceUntilIdle()
        model.connect()
        model.connect()
        val first = sessions.single()
        assertEquals("1AT/XY", first.call)
        first.deliver(ChatEvent.Joined)
        advanceUntilIdle()
        station.value = station.value.copy(draft = StationIdentity("26AT101", "JN44"))
        advanceUntilIdle()
        assertEquals(ChatPhase.ONLINE, state.phase)
        model.edit("hello")
        model.send()
        model.edit("private draft")
        assertEquals(listOf("hello"), first.sent)
        assertEquals("CB_1AT_XY", state.messages.single().nick)
        station.value = saved("26AT101")
        model.send()
        advanceUntilIdle()
        assertTrue(first.closed)
        assertTrue(state.messages.isEmpty() && state.draft.isEmpty())
        assertEquals(1, sessions.size)
        assertEquals(ChatPhase.OFFLINE, state.phase)
        assertEquals(listOf("hello"), first.sent)
        model.connect()
        first.deliver(ChatEvent.Joined)
        first.deliver(ChatEvent.Message("old", "late"))
        advanceUntilIdle()
        assertEquals("26AT101", sessions.last().call)
        assertTrue(state.messages.isEmpty())
        assertEquals(ChatPhase.CONNECTING, state.phase)
    }

    @Test fun cancelRetryCollisionAndDisconnectClearSession() = runTest(dispatcher) {
        station.value = saved("1AT106")
        advanceUntilIdle()
        model.connect()
        model.disconnect()
        assertTrue(sessions.single().closed)
        model.connect()
        sessions.last().deliver(ChatEvent.Ended("Nickname in use."))
        advanceUntilIdle()
        assertEquals("Nickname in use.", state.notice)
        assertTrue(sessions.last().closed)
        model.connect()
        assertTrue(sessions.all { it.call == "1AT106" })
        val session = sessions.last()
        session.deliver(ChatEvent.Joined)
        repeat(200) { session.deliver(ChatEvent.Message("user", it.toString())) }
        advanceUntilIdle()
        assertEquals(OperatorChat.HISTORY, state.messages.size)
        model.edit("/join #other")
        model.send()
        assertTrue(session.sent.isEmpty())
        model.disconnect()
        assertTrue(session.closed)
        assertEquals(ChatState(call = "1AT106"), state)
    }
}
