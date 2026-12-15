package net.vash.ft8cbdroid.chat

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import java.time.Instant
import kotlinx.coroutines.*
import net.vash.ft8cbdroid.core.chat.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChatPreferencesTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun persistentRulesAndBlocksSurviveStoreRecreation() = runBlocking {
        val file = File(folder.root, "chat.preferences_pb")
        suspend fun reopen(change: (ChatPreferences) -> ChatPreferences): ChatPreferences {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val store = ChatPreferencesRepository(PreferenceDataStoreFactory.create(scope = scope) { file })
                val before = store.read()
                store.update(change)
                return before
            } finally { scope.coroutineContext.job.cancelAndJoin() }
        }
        val saved = ChatPreferences(ChatPreferences.RULES_VERSION, setOf("cb_1at_xy"))
        assertEquals(ChatPreferences(), reopen { saved })
        assertEquals(saved, reopen { it.copy(blocked = emptySet()) })
        assertEquals(saved.copy(blocked = emptySet()), reopen { it })
    }

    @Test fun reportContainsOnlySelectedContext() {
        val line = ChatLine("CB_1AT_XY", "sample &cc=test#one", Instant.EPOCH)
        val user = ChatReport(line, false, ReportReason.SPAM)
        assertFalse(user.body.contains(line.text))
        assertTrue(user.body.contains("CB_1AT_XY"))
        assertTrue(user.body.contains(Instant.EPOCH.toString()))
        assertTrue(user.copy(includeText = true).body.endsWith(line.text))
        assertEquals("info@xzgroup.net", ChatReport.ADDRESS)
    }
}
