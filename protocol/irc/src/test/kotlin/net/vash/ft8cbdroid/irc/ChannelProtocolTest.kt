package net.vash.ft8cbdroid.irc

import java.io.IOException
import net.vash.ft8cbdroid.core.chat.*
import org.junit.Assert.*
import org.junit.Test

class ChannelProtocolTest {
    private val protocol = ChannelProtocol("1AT/XY")
    private val output = mutableListOf<String>()
    private fun receive(line: String) = protocol.receive(line) { output.add(it) }

    @Test fun reversibleNamesKeepEveryCharacter() {
        for (call in listOf("1A1", "1AT106", "1AT1234", "999XZ999", "1AT/XY", "999XY/ZZ")) {
            val nick = OperatorChat.nickname(call)
            assertTrue(nick.length <= 30)
            assertEquals(call, OperatorChat.displayName(nick.lowercase()))
            assertEquals(call, OperatorChat.displayName(nick))
        }
        assertEquals("CB_1AT_XY", OperatorChat.nickname("1AT/XY"))
        assertEquals("CB_1AT106", OperatorChat.nickname("1AT106"))
        assertEquals("OtherUser", OperatorChat.displayName("OtherUser"))
        assertEquals("CB_1AT__XY", OperatorChat.displayName("CB_1AT__XY"))
        for (bad in listOf("", "1at106", "1AT106 ", "1AT106\r\nJOIN #other", "CB_1AT106"))
            assertThrows(IllegalArgumentException::class.java) { OperatorChat.nickname(bad) }
    }

    private fun join() {
        assertNull(protocol.outgoing("early"))
        assertNull(receive(":CB_1AT_XY!u@host JOIN :#xzgroup"))
        assertEquals(listOf("NICK CB_1AT_XY", "USER eightcb 0 * :8CBdroid"), protocol.registration)
        repeat(2) { receive(":server 001 CB_1AT_XY :Welcome") }
        assertEquals(listOf("JOIN #xzgroup"), output)
        assertNull(receive(":someone!u@host JOIN #xzgroup"))
        assertEquals(ChatEvent.Joined, receive(":CB_1AT_XY!u@host JOIN :#XZGROUP"))
    }

    @Test fun singleChannelOnly() {
        join()
        receive("PING :token")
        assertEquals("PONG :token", output.last())
        assertEquals("PRIVMSG #xzgroup :hello", protocol.outgoing("hello"))
        assertEquals(ChatEvent.Message("CB_1AT106", "hello :there"),
            receive(":CB_1AT106!u@host PRIVMSG #xzgroup :hello :there"))
        for (target in listOf("CB_1AT_XY", "#other", "#xzgroup,#other"))
            assertNull(receive(":other!u@h PRIVMSG $target :private"))
        assertNull(receive(":other!u@h PRIVMSG #xzgroup :\u0001DCC SEND\u0001"))
        assertNull(receive(":other!u@h INVITE CB_1AT_XY :#other"))
        assertTrue(receive(":server 470 CB_1AT_XY #xzgroup #other :Redirect") is ChatEvent.Ended)
        assertEquals(2, output.size)
        assertTrue(receive(":CB_1AT_XY!u@host JOIN #other") is ChatEvent.Ended)
    }

    @Test fun identityFailuresNeverGenerateFallbackNicknames() {
        for (code in listOf(432, 433, 436, 437, 465, 474))
            assertTrue(receive(":server $code * CB_1AT_XY :error") is ChatEvent.Ended)
        assertTrue(receive(":server 001 Guest :welcome") is ChatEvent.Ended)
        assertTrue(receive(":cb_1at_xy!user@host NICK :Guest") is ChatEvent.Ended)
        assertTrue(receive(":mod!user@host KICK #xzgroup CB_1AT_XY :reason") is ChatEvent.Ended)
        assertNull(receive(":other!user@host NICK :Guest"))
        assertTrue(output.isEmpty())
    }

    @Test fun networkBanIsDistinguishedFromChannelText() {
        join()
        assertTrue(receive(":user!u@host PRIVMSG #xzgroup :DroneBL") is ChatEvent.Message)
        assertNull(receive(":server KILL Other :DroneBL"))
        for (frame in listOf("ERROR :Closing link", ":server 465 CB_1AT_XY :Ban", ":server KILL CB_1AT_XY :Ban",
            ":moderator!u@host KICK #xzgroup CB_1AT_XY :Ban")) {
            val event = receive("$frame 192.0.2.1 DroneBL") as ChatEvent.Ended
            assertTrue(event.reason.contains("DroneBL"))
            assertFalse(event.reason.contains("192.0.2.1"))
        }
    }

    @Test fun commandsLineBreaksAndOversizedMessagesAreBlocked() {
        join()
        for (text in listOf(" /nick X", "/join #other", "", "a\r\nNICK x", "line\n", "\u0001ACTION hi", "é".repeat(191)))
            assertNull(protocol.outgoing(text))
        assertNotNull(protocol.outgoing("é".repeat(190)))
        val input = "hello\r\npartial".byteInputStream().buffered()
        assertEquals("hello", readFrame(input))
        assertNull(readFrame(input))
        assertThrows(IOException::class.java) { readFrame("a".repeat(3000).byteInputStream().buffered()) }
    }

    @Test fun membershipFailuresAndRedirectsNeverRequestRetries() {
        join()
        for (frame in listOf(":host 010 me other.host 6697 :move", ":host 470 me #xzgroup #other :move",
            ":host 474 me #xzgroup :banned", ":host 465 me :banned", ":host 433 * me :collision",
            ":mod!u@host KICK #XZGROUP cb_1at_xy :removed", ":host KILL CB_1AT_XY :removed",
            ":CB_1AT_XY!u@host PART #xzgroup :leaving", "ERROR :Closing link")) {
            assertFalse((receive(frame) as ChatEvent.Ended).retryable)
        }
        assertEquals(listOf("JOIN #xzgroup"), output)
    }

    @Test fun framesCannotSelectAnotherChannelOrInjectCommands() {
        assertNull(receive("PING :token\r\nJOIN #other"))
        assertNull(receive(":user!host PRIVMSG #xzgroup :before join"))
        join()
        assertNull(receive(":user!host PRIVMSG #xzgroup #other :unexpected target"))
        assertNull(receive(":user!host PRIVMSG #xzgroup :\u0001VERSION\u0001"))
        assertNull(receive(":user!host PRIVMSG #xzgroup :line\u2028break"))
        assertNull(receive(":other!u@host JOIN #other"))
        assertNull(receive(":CB_1AT_XY!u@host JOIN #xzgroup"))
        assertThrows(IOException::class.java) {
            readFrame(byteArrayOf(0xc0.toByte(), 0xaf.toByte(), 10).inputStream().buffered())
        }
        receive("PING keepalive")
        assertEquals(listOf("JOIN #xzgroup", "PONG :keepalive"), output)
    }
}
