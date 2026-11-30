package com.hmx.assistant.core.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

class HttpServerStopTest {
    private val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    private fun server() = MiniHttpServer(InetSocketAddress(loopback, 0), handler = { HttpResponse.empty(200) })

    private fun request(socket: Socket) {
        socket.soTimeout = 2_000
        socket.getOutputStream().write(
            "GET /api/v1 HTTP/1.1\r\nHost: localhost\r\nConnection: keep-alive\r\n\r\n".toByteArray(Charsets.US_ASCII),
        )
        // After receiving the response, the server has registered the connection in the collection being processed.
        assertEquals('H'.code, socket.getInputStream().read())
    }

    @Test fun stoppingWhileClientsDisconnectDoesNotThrow() {
        // After the client closes, the connection thread removes the registration and stop is executed simultaneously; the actual connection is repeated to cover this interleaving.
        repeat(2_000) {
            val server = server()
            server.start()
            try {
                Socket(loopback, server.port).use(::request)
            } finally {
                server.stop()
            }
        }
    }

    @Test fun stoppingClosesEveryOpenConnectionAndCanBeRepeated() {
        val server = server()
        val clients = mutableListOf<Socket>()
        server.start()
        try {
            repeat(3) {
                val socket = Socket(loopback, server.port)
                clients += socket
                request(socket)
            }
            server.stop()
            assertEquals(-1, server.port)
            clients.forEach { socket ->
                val rest = socket.getInputStream().bufferedReader().readText()
                assertTrue(rest, rest.startsWith("TTP/1.1 200 "))
                assertTrue(rest, rest.endsWith("\r\n\r\n"))
            }
            server.stop()
        } finally {
            server.stop()
            clients.forEach { it.close() }
        }
    }
}
