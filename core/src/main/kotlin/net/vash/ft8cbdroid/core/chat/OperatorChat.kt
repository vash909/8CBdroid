package net.vash.ft8cbdroid.core.chat

import java.io.Closeable
import net.vash.ft8cbdroid.core.CbCallsign

object OperatorChat {
    const val HOST = "irc.azzurra.chat"
    const val PORT = 6697
    const val CHANNEL = "#xzgroup"
    const val MAX_BYTES = 380
    const val HISTORY = 150

    fun nickname(call: String): String {
        require(call == CbCallsign.normalize(call) && CbCallsign.isValid(call))
        return "CB_" + call.replace('/', '_')
    }

    fun displayName(nick: String): String {
        if (!nick.matches(Regex("[Cc][Bb]_[a-zA-Z0-9_]{3,8}"))) return nick
        val call = CbCallsign.normalize(nick.drop(3).replace('_', '/'))
        return if (CbCallsign.isValid(call)) call else nick
    }

    fun validText(text: String) = text.isNotBlank() && !text.trimStart().startsWith('/') &&
        text.none { it.isISOControl() || it == '\u2028' || it == '\u2029' } &&
        text.toByteArray().size <= MAX_BYTES
}

sealed interface ChatEvent {
    data object Joined : ChatEvent
    data class Message(val nick: String, val text: String) : ChatEvent
    data class Ended(val reason: String, val retryable: Boolean = false) : ChatEvent
}

/** Each explicit connection owns one session. Delivery callbacks can arrive on a worker thread. */
interface ChatSession : Closeable {
    fun start()
    fun send(text: String): Boolean
}

fun interface ChatClient {
    fun session(callsign: String, deliver: (ChatEvent) -> Unit): ChatSession
}
