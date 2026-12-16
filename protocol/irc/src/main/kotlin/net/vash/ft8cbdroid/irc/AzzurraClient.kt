package net.vash.ft8cbdroid.irc

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.ProtocolException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import net.vash.ft8cbdroid.core.chat.*
import net.vash.ft8cbdroid.core.chat.OperatorChat.HOST
import net.vash.ft8cbdroid.core.chat.OperatorChat.PORT

object AzzurraClient : ChatClient by TlsIrcClient(
    { InetSocketAddress(HOST, PORT) }, { SSLSocketFactory.getDefault() as SSLSocketFactory },
)

/** Socket dependencies allow isolated tests. The TLS identity and IRC target are always fixed. */
class TlsIrcClient(
    private val address: () -> InetSocketAddress,
    private val factory: () -> SSLSocketFactory,
) : ChatClient {
    override fun session(callsign: String, deliver: (ChatEvent) -> Unit): ChatSession =
        Connection(ChannelProtocol(callsign), deliver, ::openTls)

    private fun openTls(socket: Socket): Socket {
        socket.connect(address(), 10_000)
        socket.soTimeout = 20_000
        val tls = factory().createSocket(socket, HOST, PORT, true) as SSLSocket
        tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
        tls.startHandshake()
        tls.soTimeout = 300_000
        return tls
    }
}

internal class Connection(
    private val protocol: ChannelProtocol,
    private val deliver: (ChatEvent) -> Unit,
    private val open: (Socket) -> Socket,
) : ChatSession {
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val socket = Socket()
    private val closed = AtomicBoolean()
    private val output = Channel<String>(16)
    @Volatile private var joined = false

    override fun start() {
        worker.launch {
            delay(30_000)
            if (!joined) end("Connection timed out.", retryable = true)
        }
        worker.launch {
            try {
                val transport = open(socket)
                ensureActive()
                val stream = transport.outputStream
                worker.launch {
                    try {
                        for (line in output) {
                            if (closed.get()) break
                            stream.write((line + "\r\n").toByteArray())
                            stream.flush()
                        }
                    } catch (_: IOException) { end("Connection lost. Delivery is uncertain.", retryable = true) }
                }
                protocol.registration.forEach { output.send(it) }
                val input = transport.inputStream.buffered()
                while (isActive) {
                    val line = readFrame(input) ?: break
                    val event = protocol.receive(line) {
                        if (!output.trySend(it).isSuccess) throw ProtocolException("Outbound queue full")
                    } ?: continue
                    if (event is ChatEvent.Ended) return@launch end(event.reason)
                    if (event == ChatEvent.Joined) joined = true
                    deliver(event)
                }
                end("Connection lost.", retryable = true)
            } catch (_: SSLException) { end("Secure connection failed. Check device time and network.") }
            catch (_: SocketTimeoutException) { end("The chat server timed out.", retryable = true) }
            catch (_: ProtocolException) { end("Invalid chat server response.") }
            catch (_: IOException) { end("Chat network unavailable.", retryable = true) }
            catch (_: SecurityException) { end("Network access denied.") }
        }
    }

    override fun send(text: String): Boolean {
        if (!joined || closed.get()) return false
        return output.trySend(protocol.outgoing(text) ?: return false).isSuccess
    }

    private fun end(reason: String, retryable: Boolean = false) {
        if (closed.compareAndSet(false, true)) {
            shutdown()
            deliver(ChatEvent.Ended(reason, retryable))
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) shutdown()
    }

    private fun shutdown() {
        worker.cancel()
        output.cancel()
        runCatching { socket.close() }
    }
}

internal fun readFrame(input: BufferedInputStream): String? {
    val bytes = ByteArrayOutputStream()
    while (bytes.size() < 2048) {
        when (val b = input.read()) {
            -1 -> return null
            10 -> return try {
                Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString().removeSuffix("\r")
            } catch (_: CharacterCodingException) {
                throw ProtocolException("Invalid IRC text")
            }
            else -> bytes.write(b)
        }
    }
    throw ProtocolException("IRC frame too long")
}
