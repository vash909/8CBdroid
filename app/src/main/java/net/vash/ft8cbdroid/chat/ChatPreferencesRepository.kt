package net.vash.ft8cbdroid.chat

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import net.vash.ft8cbdroid.core.chat.*

val Context.chatPreferences by preferencesDataStore(name = "chat")

class ChatPreferencesRepository(private val store: DataStore<Preferences>) : ChatPreferencesStore {
    private val version = intPreferencesKey("rules_version")
    private val blocked = stringSetPreferencesKey("blocked_nicks")
    private fun decode(p: Preferences) = ChatPreferences(p[version] ?: 0, p[blocked].orEmpty())

    override suspend fun read() = decode(store.data.first())
    override suspend fun update(change: (ChatPreferences) -> ChatPreferences) = decode(store.edit {
        val next = change(decode(it))
        it[version] = next.acceptedVersion
        it[blocked] = next.blocked
    })
}
