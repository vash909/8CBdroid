package net.vash.ft8cbdroid.irc

import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import net.vash.ft8cbdroid.core.chat.ChatEvent
import org.junit.Assert.*
import org.junit.Test

class ConnectionTest {
    @Test fun loopbackChecksBothDirectionsAndForcedRename() {
        val events = LinkedBlockingQueue<ChatEvent>()
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            server.soTimeout = 5000
            Connection(ChannelProtocol("1AT/XY"), { events.add(it) }) { socket ->
                socket.apply { connect(server.localSocketAddress, 3000) }
            }.use { session ->
                session.start()
                server.accept().use { peer ->
                    peer.soTimeout = 5000
                    val input = peer.inputStream.bufferedReader()
                    fun send(line: String) = peer.outputStream.write((line + "\r\n").toByteArray())
                    assertEquals("NICK CB_1AT_XY", input.readLine())
                    assertEquals("USER eightcb 0 * :8CBdroid", input.readLine())
                    send(":server 001 CB_1AT_XY :Welcome")
                    assertEquals("JOIN #xzgroup", input.readLine())
                    send(":CB_1AT_XY!u@host JOIN :#xzgroup")
                    assertEquals(ChatEvent.Joined, events.poll(3, TimeUnit.SECONDS))
                    assertTrue(session.send("Test café"))
                    assertEquals("PRIVMSG #xzgroup :Test café", input.readLine())
                    send(":CB_1AT106!u@host PRIVMSG #xzgroup :hello")
                    assertEquals(ChatEvent.Message("CB_1AT106", "hello"), events.poll(3, TimeUnit.SECONDS))
                    send(":CB_1AT_XY!u@host NICK :Guest")
                    assertTrue(events.poll(3, TimeUnit.SECONDS) is ChatEvent.Ended)
                    assertFalse(session.send("late"))
                    assertNull(input.readLine())
                }
            }
        }
    }
}
