package com.netsave.app

import android.content.Context
import android.net.wifi.WifiManager
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.cio.CIO
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import io.ktor.websocket.send
import java.net.InetAddress

class LocalPeerServer(private val context: Context) {
    private var engine: EmbeddedServer<*, *>? = null
    private val port = 8787

    fun start() {
        if (engine != null) return
        engine = embeddedServer(CIO, host = "0.0.0.0", port = port) {
            install(WebSockets)
            routing {
                get("/health") {
                    call.respondText("NET SAVE local service OK")
                }
                webSocket("/chat") {
                    for (frame in incoming) {
                        if (frame is Frame.Text) {
                            // Initial transport test only. End-to-end encryption is not implemented yet.
                            send(Frame.Text("echo: ${frame.readText()}"))
                        }
                    }
                }
            }
        }.start(wait = false)
    }

    fun stop() {
        engine?.stop(gracePeriodMillis = 500, timeoutMillis = 1_000)
        engine = null
    }

    fun localAddress(): String {
        val manager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION")
        val ip = manager.connectionInfo.ipAddress
        if (ip == 0) return "IP دریافت نشد؛ اتصال Wi-Fi را بررسی کنید"
        val bytes = byteArrayOf(
            (ip and 0xff).toByte(),
            (ip shr 8 and 0xff).toByte(),
            (ip shr 16 and 0xff).toByte(),
            (ip shr 24 and 0xff).toByte()
        )
        return "http://${InetAddress.getByAddress(bytes).hostAddress}:$port"
    }
}
