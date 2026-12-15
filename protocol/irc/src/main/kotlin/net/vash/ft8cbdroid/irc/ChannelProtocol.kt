package net.vash.ft8cbdroid.irc

import net.vash.ft8cbdroid.core.chat.ChatEvent
import net.vash.ft8cbdroid.core.chat.OperatorChat
import net.vash.ft8cbdroid.core.chat.OperatorChat.CHANNEL

/** Responses are accepted only for the requested identity and fixed channel. */
internal class ChannelProtocol(callsign: String) {
    val nick = OperatorChat.nickname(callsign)
    val registration = listOf("NICK $nick", "USER eightcb 0 * :8CBdroid")
    private var welcomed = false
    var joined = false
        private set

    fun outgoing(text: String): String? =
        if (joined && OperatorChat.validText(text)) "PRIVMSG $CHANNEL :$text" else null

    // Azzurra advertises ASCII casemapping. Unicode lookalikes must never match a target.
    private fun String.matchesAscii(value: String?) =
        value != null && value.all { it.code < 128 } && equals(value, ignoreCase = true)

    fun receive(line: String, reply: (String) -> Unit): ChatEvent? {
        if (line.any { it == '\r' || it == '\n' || it == '\u0000' }) return null
        val prefix = if (line.startsWith(':')) line.substringBefore(' ').drop(1) else ""
        val sender = prefix.substringBefore('!')
        val body = if (prefix.isEmpty()) line else line.substringAfter(' ', "").trimStart()
        val parts = body.substringBefore(" :").split(' ').filter(String::isNotEmpty)
        val command = parts.firstOrNull() ?: return null
        val target = parts.getOrNull(1).orEmpty()
        val trailing = body.substringAfter(" :", "")
        val self = nick.matchesAscii(sender)
        val channel = CHANNEL.matchesAscii(target)
        val rename = ChatEvent.Ended("The network changed your nickname. Disconnected to protect your station identity.")
        // Report a network ban without exposing IP addresses or arbitrary server text.
        if (trailing.contains("DroneBL", ignoreCase = true) &&
            (command == "ERROR" || command == "465" || command == "KILL" && nick.matchesAscii(target) ||
                command == "KICK" && channel && nick.matchesAscii(parts.getOrNull(2))))
            return ChatEvent.Ended("Access denied by DroneBL. Check your public IP at dronebl.org/lookup or contact Azzurra.")
        return when (command) {
            "PING" -> {
                val token = trailing.ifEmpty { target }
                if (token.isNotEmpty() && token.toByteArray().size <= 500) reply("PONG :$token")
                null
            }
            "001" -> {
                if (target != nick || '!' in prefix) return rename
                if (!welcomed) { welcomed = true; reply("JOIN $CHANNEL") }
                null
            }
            "JOIN" -> {
                if (!self || !welcomed) return null
                if (!CHANNEL.matchesAscii(target.ifEmpty { trailing })) return ChatEvent.Ended("Unexpected channel. Disconnected.")
                if (joined) return null
                joined = true
                ChatEvent.Joined
            }
            "NICK" -> if (self) rename else null
            "PRIVMSG" -> if (joined && channel && parts.size == 2 && !self && sender.isNotBlank() && sender.none { it.isISOControl() } && '!' in prefix &&
                trailing.isNotBlank() && trailing.none { it.isISOControl() || it == '\u2028' || it == '\u2029' }) ChatEvent.Message(sender, trailing) else null
            "KILL" -> if (nick.matchesAscii(target)) ChatEvent.Ended("Disconnected by the network.") else null
            "KICK" -> if (channel && nick.matchesAscii(parts.getOrNull(2))) ChatEvent.Ended("Removed from $CHANNEL.") else null
            "PART" -> if (self && channel) ChatEvent.Ended("Left $CHANNEL.") else null
            "433", "436", "437" -> ChatEvent.Ended("Nickname in use. Retry with your saved callsign later.")
            "431", "432", "438" -> ChatEvent.Ended("The network rejected your station nickname.")
            "404", "474" -> ChatEvent.Ended("The channel does not allow this account to join or post.")
            "010", "470" -> ChatEvent.Ended("The network requested a redirect. Disconnected.")
            "ERROR", "403", "405", "451", "464", "465", "471", "473", "475", "476", "477", "489" ->
                ChatEvent.Ended("Connection or channel access refused.")
            else -> null
        }
    }
}
