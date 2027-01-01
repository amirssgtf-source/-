package com.netsave.app

import android.content.Context
import android.net.wifi.WifiManager
import io.ktor.http.ContentDisposition
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.cio.CIO
import io.ktor.server.request.receiveStream
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondFile
import io.ktor.server.response.respondText
import io.ktor.server.plugins.partialcontent.PartialContent
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.delete
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import io.ktor.websocket.send
import java.io.File
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class LocalPeerServer(private val context: Context) {
    private var engine: EmbeddedServer<*, *>? = null
    private val port = 8787
    private val rooms = ConcurrentHashMap<String, Room>()
    private val live = ConcurrentHashMap<String, MutableSet<io.ktor.websocket.WebSocketSession>>()
    private val storage = File(context.filesDir, "netsave-shared").apply { mkdirs() }

    private data class Room(
        val id: String, val name: String, val inviteCode: String,
        val members: MutableSet<String> = ConcurrentHashMap.newKeySet(),
        val messages: MutableList<String> = mutableListOf(),
        val files: MutableMap<String, SharedFile> = ConcurrentHashMap(),
        val presence: MutableMap<String, Presence> = ConcurrentHashMap()
    )
    private data class Presence(
        val latitude: Double, val longitude: Double, val accuracy: Float, val updatedAt: Long
    )
    private data class SharedFile(
        val id: String, val name: String, val owner: String, val file: File,
        val allowed: MutableSet<String> = ConcurrentHashMap.newKeySet()
    )

    fun start() {
        if (engine != null) return
        engine = embeddedServer(CIO, host = "0.0.0.0", port = port) {
            install(WebSockets)
            install(PartialContent)
            routing {
                get("/health") { call.respondText("NET SAVE OK") }

                post("/api/rooms") {
                    val name = call.request.queryParameters["name"]?.trim()?.take(48).orEmpty()
                    val owner = call.request.queryParameters["member"]?.trim()?.take(48).orEmpty()
                    if (name.isBlank() || owner.isBlank()) {
                        call.respondText("name and member required", status = HttpStatusCode.BadRequest)
                    } else {
                        val id = UUID.randomUUID().toString().take(8)
                        val code = UUID.randomUUID().toString().replace("-", "").take(16).uppercase()
                        val room = Room(id, name, code)
                        room.members.add(owner)
                        rooms[id] = room
                        call.respondText("{\"id\":\"" + id + "\",\"name\":\"" + esc(name) + "\",\"inviteCode\":\"" + code + "\"}")
                    }
                }

                get("/api/rooms") {
                    call.respondText(rooms.values.joinToString(prefix = "[", postfix = "]") {
                        "{\"id\":\"" + it.id + "\",\"name\":\"" + esc(it.name) + "\",\"members\":" + it.members.size + "}"
                    })
                }

                post("/api/rooms/{id}/join") {
                    val room = rooms[call.parameters["id"]]
                    val member = call.request.queryParameters["member"]?.trim().orEmpty()
                    val code = call.request.queryParameters["code"]?.trim()?.uppercase().orEmpty()
                    if (room == null || member.isBlank() || room.inviteCode != code) {
                        call.respondText("invalid room or code", status = HttpStatusCode.Forbidden)
                    } else {
                        room.members.add(member.take(48))
                        call.respondText("{\"joined\":true,\"roomId\":\"" + room.id + "\"}")
                    }
                }

                post("/api/rooms/{id}/leave") {
                    val room = rooms[call.parameters["id"]]
                    val member = call.request.queryParameters["member"].orEmpty()
                    if (room == null) call.respondText("not found", status = HttpStatusCode.NotFound)
                    else {
                        room.members.remove(member)
                        room.files.values.forEach { it.allowed.remove(member) }
                        call.respondText("{\"left\":true}")
                    }
                }

                delete("/api/rooms/{id}") {
                    val room = rooms[call.parameters["id"]]
                    val owner = call.request.queryParameters["owner"].orEmpty()
                    if (room == null) call.respondText("not found", status = HttpStatusCode.NotFound)
                    else if (owner !in room.members) call.respondText("forbidden", status = HttpStatusCode.Forbidden)
                    else {
                        room.files.values.forEach { it.file.delete() }
                        rooms.remove(room.id)
                        live.remove(room.id)
                        call.respondText("{\"deleted\":true}")
                    }
                }

                get("/api/rooms/{id}/members") {
                    val room = rooms[call.parameters["id"]]
                    val member = call.request.queryParameters["member"].orEmpty()
                    if (room == null || member !in room.members) call.respondText("forbidden", status = HttpStatusCode.Forbidden)
                    else call.respondText(room.members.joinToString(prefix = "[", postfix = "]") { "\"" + esc(it) + "\"" })
                }

                post("/api/rooms/{id}/presence") {
                    val room = rooms[call.parameters["id"]]
                    val member = call.request.queryParameters["member"].orEmpty()
                    val lat = call.request.queryParameters["lat"]?.toDoubleOrNull()
                    val lon = call.request.queryParameters["lon"]?.toDoubleOrNull()
                    val accuracy = call.request.queryParameters["accuracy"]?.toFloatOrNull() ?: 0f
                    if (room == null || member !in room.members || lat == null || lon == null ||
                        !lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
                        call.respondText("invalid presence", status = HttpStatusCode.BadRequest)
                    } else {
                        room.presence[member] = Presence(lat, lon, accuracy.coerceAtLeast(0f), System.currentTimeMillis())
                        call.respondText("{\"updated\":true}")
                    }
                }

                get("/api/rooms/{id}/presence") {
                    val room = rooms[call.parameters["id"]]
                    val member = call.request.queryParameters["member"].orEmpty()
                    if (room == null || member !in room.members) {
                        call.respondText("forbidden", status = HttpStatusCode.Forbidden)
                    } else {
                        val now = System.currentTimeMillis()
                        val active = room.presence.entries.filter { now - it.value.updatedAt <= 45_000L }
                        call.respondText(active.joinToString(prefix = "[", postfix = "]") { entry ->
                            val p = entry.value
                            "{\"member\":\"" + esc(entry.key) + "\",\"lat\":" + p.latitude +
                                ",\"lon\":" + p.longitude + ",\"accuracy\":" + p.accuracy +
                                ",\"updatedAt\":" + p.updatedAt + "}"
                        })
                    }
                }

                get("/api/rooms/{id}/messages") {
                    val room = rooms[call.parameters["id"]]
                    val member = call.request.queryParameters["member"].orEmpty()
                    if (room == null || member !in room.members) call.respondText("forbidden", status = HttpStatusCode.Forbidden)
                    else {
                        val snapshot = synchronized(room.messages) { room.messages.toList() }
                        call.respondText(snapshot.joinToString(prefix = "[", postfix = "]") { "\"" + esc(it) + "\"" })
                    }
                }

                post("/api/rooms/{id}/messages") {
                    val room = rooms[call.parameters["id"]]
                    val member = call.request.queryParameters["member"].orEmpty()
                    val payload = call.receiveText().take(16_000)
                    if (room == null || member !in room.members || payload.isBlank()) {
                        call.respondText("forbidden", status = HttpStatusCode.Forbidden)
                    } else {
                        val wrapped = "{\"from\":\"" + esc(member) + "\",\"payload\":\"" + esc(payload) + "\",\"at\":" + System.currentTimeMillis() + "}"
                        synchronized(room.messages) {
                            room.messages.add(wrapped)
                            if (room.messages.size > 1000) room.messages.removeAt(0)
                        }
                        live[room.id]?.toList()?.forEach { peer -> runCatching { peer.send(Frame.Text(wrapped)) } }
                        call.respondText("{\"sent\":true}")
                    }
                }

                post("/api/rooms/{id}/files") {
                    val room = rooms[call.parameters["id"]]
                    val member = call.request.queryParameters["member"].orEmpty()
                    val name = call.request.queryParameters["name"]?.take(120).orEmpty()
                    if (room == null || member !in room.members || name.isBlank()) {
                        call.respondText("forbidden", status = HttpStatusCode.Forbidden)
                    } else {
                        val id = UUID.randomUUID().toString().take(12)
                        val safe = name.substringAfterLast('/').substringAfterLast('\\')
                            .replace(Regex("""[^\p{L}\p{N}._ -]"""), "_")
                        val file = File(storage, room.id + "_" + id + "_" + safe)
                        call.receiveStream().use { input -> file.outputStream().use { output -> input.copyTo(output, 65536) } }
                        val item = SharedFile(id, safe, member, file)
                        item.allowed.add(member)
                        room.files[id] = item
                        call.respondText("{\"id\":\"" + id + "\",\"name\":\"" + esc(safe) + "\",\"bytes\":" + file.length() + "}")
                    }
                }

                get("/api/rooms/{id}/files") {
                    val room = rooms[call.parameters["id"]]
                    val member = call.request.queryParameters["member"].orEmpty()
                    if (room == null || member !in room.members) call.respondText("forbidden", status = HttpStatusCode.Forbidden)
                    else call.respondText(room.files.values.joinToString(prefix = "[", postfix = "]") {
                        "{\"id\":\"" + it.id + "\",\"name\":\"" + esc(it.name) + "\",\"owner\":\"" + esc(it.owner) + "\",\"allowed\":" + (member in it.allowed) + ",\"bytes\":" + it.file.length() + "}"
                    })
                }

                post("/api/rooms/{id}/files/{fileId}/access") {
                    val room = rooms[call.parameters["id"]]
                    val item = room?.files?.get(call.parameters["fileId"])
                    val owner = call.request.queryParameters["owner"].orEmpty()
                    val target = call.request.queryParameters["member"].orEmpty()
                    val grant = call.request.queryParameters["grant"] == "true"
                    if (item == null || item.owner != owner || target !in room!!.members) {
                        call.respondText("only owner can change access", status = HttpStatusCode.Forbidden)
                    } else {
                        if (grant) item.allowed.add(target) else item.allowed.remove(target)
                        call.respondText("{\"updated\":true}")
                    }
                }

                get("/api/rooms/{id}/files/{fileId}") {
                    serve(call.parameters["id"], call.parameters["fileId"], call.request.queryParameters["member"])
                }
                get("/api/rooms/{id}/stream/{fileId}") {
                    serve(call.parameters["id"], call.parameters["fileId"], call.request.queryParameters["member"])
                }

                webSocket("/api/rooms/{id}/live") {
                    val room = rooms[call.parameters["id"]]
                    val member = call.request.queryParameters["member"].orEmpty()
                    if (room == null || member !in room.members) {
                        close(io.ktor.websocket.CloseReason(io.ktor.websocket.CloseReason.Codes.VIOLATED_POLICY, "not a member"))
                        return@webSocket
                    }
                    val peers = live.getOrPut(room.id) { ConcurrentHashMap.newKeySet() }
                    peers.add(this)
                    try {
                        for (frame in incoming) if (frame is Frame.Text) {
                            val payload = frame.readText().take(16_000)
                            val wrapped = "{\"from\":\"" + esc(member) + "\",\"payload\":\"" + esc(payload) + "\",\"at\":" + System.currentTimeMillis() + "}"
                            synchronized(room.messages) {
                                room.messages.add(wrapped)
                                if (room.messages.size > 1000) room.messages.removeAt(0)
                            }
                            peers.toList().forEach { peer -> runCatching { peer.send(Frame.Text(wrapped)) } }
                        }
                    } finally { peers.remove(this) }
                }
            }
        }.start(wait = false)
    }

    private suspend fun io.ktor.server.routing.RoutingContext.serve(roomId: String?, fileId: String?, member: String?) {
        val room = roomId?.let { rooms[it] }
        val item = fileId?.let { room?.files?.get(it) }
        if (room == null || item == null || member == null || member !in room.members || member !in item.allowed) {
            call.respondText("file access denied", status = HttpStatusCode.Forbidden)
            return
        }
        call.response.headers.append(HttpHeaders.AcceptRanges, "bytes")
        call.response.headers.append(HttpHeaders.ContentDisposition,
            ContentDisposition.Inline.withParameter(ContentDisposition.Parameters.FileName, item.name).toString())
        call.respondFile(item.file)
    }

    fun stop() {
        engine?.stop(gracePeriodMillis = 500, timeoutMillis = 1000)
        engine = null
        live.clear()
    }

    fun localAddress(): String {
        val manager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        @Suppress("DEPRECATION")
        val ip = manager.connectionInfo.ipAddress
        if (ip == 0) return "IP دریافت نشد؛ اتصال Wi-Fi را بررسی کنید"
        val bytes = byteArrayOf((ip and 255).toByte(), (ip shr 8 and 255).toByte(),
            (ip shr 16 and 255).toByte(), (ip shr 24 and 255).toByte())
        return "http://" + InetAddress.getByAddress(bytes).hostAddress + ":" + port
    }

    private fun esc(value: String): String = value.replace("\\", "\\\\")
        .replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r")
}
