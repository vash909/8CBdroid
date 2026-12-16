package net.vash.ft8cbdroid.core.chat

import java.time.Instant

/** Azzurra folds ASCII letters only. A nickname can be reused by another operator. */
fun nickKey(nick: String) = nick.map { if (it in 'A'..'Z') it.lowercaseChar() else it }.joinToString("")

data class ChatPreferences(val acceptedVersion: Int = 0, val blocked: Set<String> = emptySet()) {
    companion object { const val RULES_VERSION = 1 }
    val accepted get() = acceptedVersion == RULES_VERSION
}

interface ChatPreferencesStore {
    suspend fun read(): ChatPreferences
    suspend fun update(change: (ChatPreferences) -> ChatPreferences): ChatPreferences
}

data class ChatLine(val nick: String, val text: String, val received: Instant = Instant.now())

enum class ReportReason(val label: String) {
    HARASSMENT("Harassment or hate"), SPAM("Spam or scam"), SAFETY("Threat or safety concern"),
    PRIVACY("Privacy or impersonation"), OTHER("Other")
}

data class ChatReport(val line: ChatLine, val includeText: Boolean, val reason: ReportReason) {
    companion object { const val ADDRESS = "info@xzgroup.net" }
    val subject get() = if (includeText) "8CBdroid message report" else "8CBdroid user report"
    val body get() = buildString {
        appendLine("Channel  ${OperatorChat.CHANNEL} on ${OperatorChat.HOST}")
        appendLine("IRC nickname  ${line.nick}")
        appendLine("Received on device  ${line.received}")
        append("Reason  ${reason.label}")
        if (includeText) append("\nReported message\n> ${line.text}")
    }
}
