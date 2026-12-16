package net.vash.ft8cbdroid.chat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import net.vash.ft8cbdroid.core.StationIdentity
import net.vash.ft8cbdroid.core.chat.*
import java.io.IOException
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
    private val store = object : ChatPreferencesStore {
        var value = ChatPreferences(ChatPreferences.RULES_VERSION)
        var fail = false
        override suspend fun read() = value
        override suspend fun update(change: (ChatPreferences) -> ChatPreferences): ChatPreferences {
            if (fail) throw IOException()
            value = change(value)
            return value
        }
    }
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
        model = ChatViewModel(station, client, store)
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
        assertEquals(ChatState(call = "1AT106", preferences = store.value), state)
    }

    @Test fun boundedRetriesPreserveContextAndNeverReplayMessages() = runTest(dispatcher) {
        station.value = saved("1AT106")
        runCurrent()
        model.connect()
        val first = sessions.single()
        first.deliver(ChatEvent.Joined)
        runCurrent()
        model.edit("send once")
        model.send()
        model.edit("unfinished")
        for ((index, seconds) in listOf(2, 5, 10).withIndex()) {
            val previous = sessions.last()
            previous.deliver(ChatEvent.Ended("Offline", retryable = true))
            runCurrent()
            assertTrue(previous.closed)
            assertEquals(ChatPhase.RETRY_WAIT, state.phase)
            assertEquals(index + 1, state.retry)
            model.connect()
            model.send()
            advanceTimeBy(seconds * 1000L - 1)
            assertEquals(index + 1, sessions.size)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(index + 2, sessions.size)
            previous.deliver(ChatEvent.Ended("Late"))
            sessions.last().deliver(ChatEvent.Joined)
            runCurrent()
            assertEquals(ChatPhase.ONLINE, state.phase)
            assertEquals("unfinished", state.draft)
            assertEquals("send once", state.messages.single().text)
        }
        sessions.last().deliver(ChatEvent.Ended("Offline", retryable = true))
        advanceUntilIdle()
        assertEquals(4, sessions.size)
        assertEquals(listOf("send once"), sessions.flatMap { it.sent })
        assertEquals(ChatPhase.OFFLINE, state.phase)
        assertTrue(state.notice!!.contains("exhausted"))
        model.connect()
        assertEquals(0, state.retry)
    }

    @Test fun cancellationStationChangeAndTerminalErrorsInvalidatePendingWork() = runTest(dispatcher) {
        station.value = saved("1AT106")
        runCurrent()
        model.connect()
        sessions.single().deliver(ChatEvent.Ended("Offline", true))
        runCurrent()
        model.disconnect()
        advanceUntilIdle()
        assertEquals(1, sessions.size)
        model.connect()
        sessions.last().deliver(ChatEvent.Ended("Offline", true))
        runCurrent()
        advanceTimeBy(1999)
        station.value = saved("26AT101")
        advanceUntilIdle()
        assertEquals(2, sessions.size)
        assertEquals("26AT101", state.call)
        assertTrue(state.messages.isEmpty())
        model.connect()
        sessions.last().deliver(ChatEvent.Ended("Offline", true))
        runCurrent()
        advanceTimeBy(2000)
        runCurrent()
        sessions.last().deliver(ChatEvent.Ended("Kicked"))
        advanceUntilIdle()
        assertEquals("Kicked", state.notice)
        assertEquals(4, sessions.size)
        assertTrue(sessions.all { it.closed })
    }

    @Test fun requiresCurrentRulesAndSuccessfulWriteBeforeConnecting() = runTest(dispatcher) {
        store.value = ChatPreferences(-1)
        model.reloadPreferences()
        station.value = saved("1AT106")
        runCurrent()
        model.connect()
        assertTrue(sessions.isEmpty())
        store.fail = true
        model.acceptRules()
        runCurrent()
        assertNotNull(state.storageError)
        model.connect()
        assertTrue(sessions.isEmpty())
        store.fail = false
        model.acceptRules()
        runCurrent()
        assertTrue(store.value.accepted)
        assertTrue(sessions.isEmpty())
        model.connect()
        assertEquals(1, sessions.size)
    }

    @Test fun hidingUsesExactIrcNickAndOnlyBlocksSurviveDisconnect() = runTest(dispatcher) {
        station.value = saved("1AT106")
        runCurrent()
        fun join() {
            model.connect()
            sessions.last().deliver(ChatEvent.Joined)
            runCurrent()
        }
        fun messages() {
            for (nick in listOf("cb_1at_xy", "Other", "Other2"))
                sessions.last().deliver(ChatEvent.Message(nick, "test"))
            runCurrent()
        }
        join()
        messages()
        model.mute("OTHER", true)
        model.block("CB_1AT_XY", true)
        runCurrent()
        assertEquals("Other2", state.messages.single().nick)
        messages()
        assertEquals(listOf("Other2", "Other2"), state.messages.map { it.nick })
        model.disconnect()
        join()
        messages()
        assertEquals(listOf("Other", "Other2"), state.messages.map { it.nick })
        store.fail = true
        model.block("cb_1at_xy", false)
        runCurrent()
        assertNotNull(state.storageError)
        assertEquals(setOf("cb_1at_xy"), store.value.blocked)
        store.fail = false
        model.block("cb_1at_xy", false)
        runCurrent()
        messages()
        assertEquals(1, state.messages.count { it.nick == "cb_1at_xy" })
    }
}
