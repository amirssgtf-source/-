package com.netsave.app

import android.net.Uri
import android.os.Bundle
import android.widget.VideoView
import android.widget.MediaController
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL
import com.netsave.app.security.AesGcmFileCipher
import com.netsave.app.security.RoomCrypto

private enum class AppPage(val title: String) {
    HOME("خانه"), ROOMS("اتاق‌ها"), CHAT("گفتگو"), SETTINGS("تنظیمات")
}

class MainActivity : ComponentActivity() {
    private var serverActive by mutableStateOf(false)
    private var status by mutableStateOf("برای شروع به وای‌فای مودم وصل شوید")
    private var address by mutableStateOf("")
    private lateinit var lanDiscovery: LanDiscovery

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lanDiscovery = LanDiscovery(applicationContext)
        serverActive = HostKeepAliveService.isRunning
        setContent {
            var themeName by remember { mutableStateOf("آبی") }
            val appColors = when (themeName) {
                "سبز" -> lightColorScheme(primary = Color(0xFF18794E), secondary = Color(0xFF4F8069), tertiary = Color(0xFF8B6F47))
                "بنفش" -> lightColorScheme(primary = Color(0xFF6750A4), secondary = Color(0xFF7E67B8), tertiary = Color(0xFF9A789B))
                "تیره" -> darkColorScheme(primary = Color(0xFF9AB7FF), secondary = Color(0xFFB5C8E8), tertiary = Color(0xFFD4B6E8))
                else -> lightColorScheme(primary = Color(0xFF2457A7), secondary = Color(0xFF526B91), tertiary = Color(0xFF547C9A))
            }
            MaterialTheme(colorScheme = appColors) {
                val context = LocalContext.current
                val scope = rememberCoroutineScope()
                var page by remember { mutableStateOf(AppPage.HOME) }
                var member by remember { mutableStateOf("کاربر-" + (System.currentTimeMillis() % 100000)) }
                var roomName by remember { mutableStateOf("اتاق من") }
                var host by remember { mutableStateOf("") }
                var roomId by remember { mutableStateOf("") }
                var invite by remember { mutableStateOf("") }
                var message by remember { mutableStateOf("") }
                var messages by remember { mutableStateOf(listOf<String>()) }
                var files by remember { mutableStateOf(listOf<JSONObject>()) }
                var rooms by remember { mutableStateOf(listOf<JSONObject>()) }
                var members by remember { mutableStateOf(listOf<String>()) }
                var selectedVideo by remember { mutableStateOf<File?>(null) }
                var busy by remember { mutableStateOf(false) }
                var wifiIp by remember { mutableStateOf(LanNetwork.localIpv4(context).orEmpty()) }
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null && roomId.isNotBlank()) {
                        scope.launch {
                            busy = true
                            status = "در حال رمزنگاری و ارسال فایل…"
                            runCatching {
                                val source = withContext(Dispatchers.IO) {
                                    val temp = File(cacheDir, "netsave-source-" + System.nanoTime())
                                    contentResolver.openInputStream(uri)!!.use { input -> temp.outputStream().use(input::copyTo) }
                                    temp
                                }
                                val encrypted = File(cacheDir, source.name + ".nts")
                                withContext(Dispatchers.IO) {
                                    AesGcmFileCipher.encryptFile(source, encrypted, RoomCrypto.key(invite, roomId))
                                }
                                val displayName = queryName(uri) ?: "file-" + System.currentTimeMillis()
                                withContext(Dispatchers.IO) { upload(host, roomId, member, displayName + ".nts", encrypted) }
                                source.delete(); encrypted.delete()
                                status = "فایل رمزنگاری‌شده ارسال شد"
                                refreshFiles(host, roomId, member) { files = it }
                            }.onFailure { status = "خطای ارسال فایل: " + (it.message ?: "نامشخص") }
                            busy = false
                        }
                    }
                }

                LaunchedEffect(roomId, host, member, invite) {
                    if (roomId.isNotBlank() && host.isNotBlank()) {
                        while (true) {
                            val sync = runCatching {
                                withContext(Dispatchers.IO) {
                                    val key = RoomCrypto.key(invite, roomId)
                                    val response = get("$host/api/rooms/$roomId/messages?member=" + enc(member))
                                    val array = JSONArray(response)
                                    (0 until array.length()).mapNotNull { i ->
                                        runCatching {
                                            val item = JSONObject(array.getString(i))
                                            item.getString("from") + ": " + RoomCrypto.decryptText(item.getString("payload"), key)
                                        }.getOrNull()
                                    }
                                }
                            }
                            sync.onSuccess {
                                messages = it.takeLast(100)
                                runCatching { refreshFiles(host, roomId, member) { files = it } }
                                    .onFailure { status = "به‌روزرسانی فایل‌ها ناموفق: " + (it.message ?: "خطای نامشخص") }
                            }.onFailure {
                                status = "همگام‌سازی پیام‌ها ناموفق: " + (it.message ?: "خطای نامشخص")
                            }
                            delay(3000)
                        }
                    }
                }

                fun loadRooms() {
                    if (host.isBlank()) { status = "ابتدا نشانی میزبان را پیدا یا وارد کنید"; return }
                    scope.launch {
                        runCatching {
                            val raw = withContext(Dispatchers.IO) { get("$host/api/rooms") }
                            val array = JSONArray(raw)
                            rooms = (0 until array.length()).map { array.getJSONObject(it) }
                        }.onFailure { status = "دریافت اتاق‌ها ناموفق: " + it.message }
                    }
                }

                fun loadMembers() {
                    if (roomId.isBlank()) return
                    scope.launch {
                        runCatching {
                            val raw = withContext(Dispatchers.IO) { get("$host/api/rooms/$roomId/members?member=" + enc(member)) }
                            val array = JSONArray(raw)
                            members = (0 until array.length()).map { array.getString(it) }
                        }.onFailure { status = "دریافت اعضا ناموفق: " + it.message }
                    }
                }

                Scaffold(
                    bottomBar = {
                        NavigationBar {
                            AppPage.values().forEach { item ->
                                NavigationBarItem(
                                    selected = page == item,
                                    onClick = { page = item; if (item == AppPage.ROOMS) loadRooms(); if (item == AppPage.SETTINGS) loadMembers() },
                                    icon = { Text(when (item) { AppPage.HOME -> "⌂"; AppPage.ROOMS -> "▦"; AppPage.CHAT -> "✉"; AppPage.SETTINGS -> "⚙" }) },
                                    label = { Text(item.title) }
                                )
                            }
                        }
                    }
                ) { padding ->
                    Column(
                        Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("NET SAVE", style = MaterialTheme.typography.headlineMedium)
                        Text("همه دستگاه‌ها روی یک وای‌فای مشترک • بدون نیاز به اینترنت")
                        when (page) {
                            AppPage.HOME -> {
                                Card(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("وضعیت شبکه", style = MaterialTheme.typography.titleLarge)
                                        Text(if (wifiIp.isBlank()) "وای‌فای متصل یا قابل‌شناسایی نیست" else "وای‌فای متصل • IP این گوشی: $wifiIp")
                                        Text(status)
                                        if (address.isNotBlank()) Text("نشانی میزبان: $address")
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(enabled = !serverActive && wifiIp.isNotBlank(), onClick = {
                                                scope.launch {
                                                    runCatching {
                                                        val s = LocalPeerServer(applicationContext)
                                                        s.start()
                                                        server = s
                                                        wifiIp = LanNetwork.localIpv4(context).orEmpty()
                                                        address = "http://$wifiIp:8787"
                                                        host = address
                                                        lanDiscovery.advertise(8787)
                                                        status = "میزبان روشن شد؛ دستگاه‌های دیگر از بخش اتاق‌ها میزبان را پیدا کنند"
                                                    }.onFailure { status = "راه‌اندازی میزبان ناموفق: " + it.message }
                                                }
                                            }) { Text("شروع میزبانی") }
                                            OutlinedButton(enabled = serverActive, onClick = {
                                                HostKeepAliveService.stop(applicationContext)
                                                serverActive = false; address = ""
                                                status = "سرویس میزبان خاموش شد"
                                            }) { Text("خاموش‌کردن") }
                                        }
                                        OutlinedButton(onClick = {
                                            wifiIp = LanNetwork.localIpv4(context).orEmpty()
                                            status = if (wifiIp.isBlank()) "اتصال وای‌فای پیدا نشد" else "اتصال وای‌فای شناسایی شد"
                                        }) { Text("بررسی اتصال وای‌فای") }
                                        OutlinedButton(enabled = host.isNotBlank(), onClick = {
                                            scope.launch {
                                                status = runCatching {
                                                    withContext(Dispatchers.IO) { get("$host/health") }
                                                }.getOrElse { "میزبان در دسترس نیست: " + it.message }
                                            }
                                        }) { Text("آزمایش ارتباط با میزبان") }
                                    }
                                }
                                Text("روش کار", style = MaterialTheme.typography.titleMedium)
                                Text("۱. همه گوشی‌ها را به همین مودم وصل کنید. ۲. فقط یک گوشی «شروع میزبانی» را بزند. ۳. بقیه از صفحه اتاق‌ها میزبان را پیدا کنند و وارد اتاق شوند.")
                                Text("توجه: مودم فقط شبکه وای‌فای را فراهم می‌کند؛ گوشی میزبان سرویس اتاق‌ها و فایل‌ها را اجرا می‌کند.")
                            }
                            AppPage.ROOMS -> {
                                Text("اتصال به میزبان", style = MaterialTheme.typography.titleLarge)
                                OutlinedTextField(host, { host = it.trimEnd('/') }, label = { Text("نشانی میزبان") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = {
                                        status = "در حال جست‌وجوی میزبان در همین وای‌فای…"
                                        lanDiscovery.discover { found ->
                                            host = found
                                            status = "میزبان پیدا شد: $found"
                                            loadRooms()
                                        }
                                    }) { Text("پیداکردن خودکار میزبان") }
                                    OutlinedButton(onClick = { loadRooms() }) { Text("نمایش اتاق‌ها") }
                                }
                                Divider()
                                Text("ساخت اتاق", style = MaterialTheme.typography.titleLarge)
                                OutlinedTextField(roomName, { roomName = it }, label = { Text("نام اتاق") }, modifier = Modifier.fillMaxWidth())
                                Button(enabled = host.isNotBlank() && !busy, onClick = {
                                    scope.launch {
                                        busy = true
                                        runCatching {
                                            val response = withContext(Dispatchers.IO) {
                                                post("$host/api/rooms?name=" + enc(roomName) + "&member=" + enc(member), "")
                                            }
                                            val obj = JSONObject(response)
                                            roomId = obj.getString("id")
                                            invite = obj.getString("inviteCode")
                                            status = "اتاق ساخته شد؛ کد دعوت را فقط به اعضای موردنظر بدهید"
                                            page = AppPage.CHAT
                                            loadRooms()
                                        }.onFailure { status = "ساخت اتاق ناموفق: " + it.message }
                                        busy = false
                                    }
                                }) { Text("ساخت اتاق جدید") }
                                Divider()
                                Text("ورود به اتاق", style = MaterialTheme.typography.titleLarge)
                                OutlinedTextField(roomId, { roomId = it }, label = { Text("شناسه اتاق") }, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(invite, { invite = it.trim().uppercase() }, label = { Text("کد دعوت") }, modifier = Modifier.fillMaxWidth())
                                Button(enabled = host.isNotBlank() && roomId.isNotBlank() && invite.length >= 16 && !busy, onClick = {
                                    scope.launch {
                                        busy = true
                                        runCatching {
                                            withContext(Dispatchers.IO) {
                                                post("$host/api/rooms/$roomId/join?member=" + enc(member) + "&code=" + enc(invite), "")
                                            }
                                            RoomCrypto.key(invite, roomId)
                                            status = "با موفقیت وارد اتاق شدی"
                                            page = AppPage.CHAT
                                            loadMembers()
                                        }.onFailure { status = "ورود ناموفق: " + it.message }
                                        busy = false
                                    }
                                }) { Text("ورود به اتاق") }
                                if (rooms.isNotEmpty()) {
                                    Divider()
                                    Text("اتاق‌های روی میزبان", style = MaterialTheme.typography.titleMedium)
                                    rooms.forEach { item ->
                                        Card(Modifier.fillMaxWidth()) {
                                            Column(Modifier.padding(12.dp)) {
                                                Text(item.optString("name"), style = MaterialTheme.typography.titleMedium)
                                                Text("شناسه: " + item.optString("id") + " • اعضا: " + item.optInt("members"))
                                                Text("برای ورود، شناسه و کد دعوت لازم است.")
                                            }
                                        }
                                    }
                                }
                            }
                            AppPage.CHAT -> {
                                if (roomId.isBlank()) {
                                    Text("هنوز وارد اتاقی نشده‌اید. از صفحه اتاق‌ها اتاق بسازید یا وارد شوید.")
                                    Button(onClick = { page = AppPage.ROOMS }) { Text("رفتن به اتاق‌ها") }
                                } else {
                                    Text("اتاق: $roomId", style = MaterialTheme.typography.titleLarge)
                                    Text("شناسه شما: $member")
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(enabled = !busy, onClick = { picker.launch(arrayOf("*/*")) }) { Text("ارسال فایل رمزنگاری‌شده") }
                                        OutlinedButton(onClick = { scope.launch { refreshFiles(host, roomId, member) { files = it } } }) { Text("تازه‌سازی فایل‌ها") }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        OutlinedTextField(message, { message = it }, label = { Text("پیام") }, modifier = Modifier.weight(1f))
                                        Button(enabled = message.isNotBlank() && invite.length >= 16, onClick = {
                                            val draft = message; message = ""
                                            scope.launch {
                                                runCatching {
                                                    withContext(Dispatchers.IO) {
                                                        val encrypted = RoomCrypto.encryptText(draft, RoomCrypto.key(invite, roomId))
                                                        post("$host/api/rooms/$roomId/messages?member=" + enc(member), encrypted)
                                                    }
                                                }.onFailure { status = "ارسال پیام ناموفق: " + it.message }
                                            }
                                        }) { Text("ارسال") }
                                    }
                                    Text("گفتگو", style = MaterialTheme.typography.titleMedium)
                                    Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                                        messages.forEach { line -> Text(line, Modifier.fillMaxWidth().padding(vertical = 4.dp)) }
                                    }
                                    Divider()
                                    Text("فایل‌های اتاق", style = MaterialTheme.typography.titleMedium)
                                    files.forEach { item ->
                                        val id = item.optString("id")
                                        val name = item.optString("name")
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(name, Modifier.weight(1f))
                                            TextButton(onClick = {
                                                scope.launch {
                                                    busy = true
                                                    runCatching {
                                                        val encrypted = withContext(Dispatchers.IO) {
                                                            download("$host/api/rooms/$roomId/files/$id?member=" + enc(member), cacheDir, name)
                                                        }
                                                        val output = File(getExternalFilesDir(null), name.removeSuffix(".nts"))
                                                        withContext(Dispatchers.IO) {
                                                            AesGcmFileCipher.decryptFile(encrypted, output, RoomCrypto.key(invite, roomId))
                                                        }
                                                        encrypted.delete()
                                                        status = "فایل رمزگشایی و ذخیره شد: " + output.name
                                                    }.onFailure { status = "دریافت ناموفق: " + it.message }
                                                    busy = false
                                                }
                                            }) { Text("دریافت") }
                                            TextButton(enabled = !busy, onClick = {
                                                scope.launch {
                                                    busy = true
                                                    status = "در حال دریافت و رمزگشایی ویدیو…"
                                                    runCatching {
                                                        withContext(Dispatchers.IO) {
                                                            val encrypted = download("$host/api/rooms/$roomId/stream/$id?member=" + enc(member), cacheDir, name)
                                                            val playableName = name.removeSuffix(".nts").ifBlank { "video-$id" }
                                                            val output = File(cacheDir, "netsave-play-$id-$playableName")
                                                            AesGcmFileCipher.decryptFile(encrypted, output, RoomCrypto.key(invite, roomId))
                                                            encrypted.delete()
                                                            output
                                                        }
                                                    }.onSuccess {
                                                        selectedVideo = it
                                                        status = "ویدیو آماده پخش است"
                                                    }.onFailure {
                                                        status = "پخش ویدیو ناموفق: " + (it.message ?: "خطای نامشخص")
                                                    }
                                                    busy = false
                                                }
                                            }) { Text("پخش") }
                                        }
                                    }
                                    selectedVideo?.let { videoFile ->
                                        Text("پخش ویدیو: " + videoFile.name.removePrefix("netsave-play-"))
                                        AndroidView(
                                            factory = { ctx ->
                                                val player = VideoView(ctx)
                                                val controller = MediaController(ctx)
                                                controller.setAnchorView(player)
                                                player.setMediaController(controller)
                                                player.setVideoURI(Uri.fromFile(videoFile))
                                                player.setOnPreparedListener { media -> media.start() }
                                                player
                                            },
                                            modifier = Modifier.fillMaxWidth().height(230.dp)
                                        )
                                    }
                                    OutlinedButton(onClick = {
                                        scope.launch {
                                            runCatching { withContext(Dispatchers.IO) { post("$host/api/rooms/$roomId/leave?member=" + enc(member), "") } }
                                            roomId = ""; invite = ""; messages = emptyList(); files = emptyList(); members = emptyList(); selectedVideo = null
                                            status = "از اتاق خارج شدید"
                                            page = AppPage.ROOMS
                                        }
                                    }) { Text("خروج از اتاق") }
                                }
                            }
                            AppPage.SETTINGS -> {
                                Text("ظاهر برنامه", style = MaterialTheme.typography.titleLarge)
                                Text("انتخاب تم رنگی")
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf("آبی", "سبز", "بنفش", "تیره").forEach { choice ->
                                        FilterChip(selected = themeName == choice, onClick = { themeName = choice }, label = { Text(choice) })
                                    }
                                }
                                Divider()
                                Text("تنظیمات شبکه", style = MaterialTheme.typography.titleLarge)
                                OutlinedTextField(member, { member = it }, label = { Text("شناسه نمایشی شما") }, modifier = Modifier.fillMaxWidth())
                                OutlinedTextField(host, { host = it.trimEnd('/') }, label = { Text("نشانی میزبان") }, modifier = Modifier.fillMaxWidth())
                                Text("وای‌فای فعلی: " + if (wifiIp.isBlank()) "شناسایی نشد" else wifiIp)
                                OutlinedButton(onClick = { wifiIp = LanNetwork.localIpv4(context).orEmpty() }) { Text("به‌روزرسانی اطلاعات شبکه") }
                                Divider()
                                Text("امنیت", style = MaterialTheme.typography.titleLarge)
                                Text("پیام‌ها و فایل‌ها پیش از ارسال با AES-GCM رمزنگاری می‌شوند. کد دعوت را محرمانه نگه دارید. ارتباط شبکه در نسخه فعلی TLS ندارد و کلیدها از کد دعوت ساخته می‌شوند؛ این نسخه را امنیت سراسریِ تأییدشده تلقی نکنید.")
                                Divider()
                                Text("اعضای اتاق فعلی", style = MaterialTheme.typography.titleMedium)
                                OutlinedButton(onClick = { loadMembers() }, enabled = roomId.isNotBlank()) { Text("به‌روزرسانی اعضا") }
                                members.forEach { Text("• $it") }
                                Text("وضعیت: $status")
                            }
                        }
                    }
                }
            }
        }
    }

    private fun queryName(uri: Uri): String? =
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        }

    override fun onDestroy() {
        lanDiscovery.stop()
        super.onDestroy()
    }
}

private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
private fun get(url: String): String = request(url, "GET", null)
private fun post(url: String, body: String): String = request(url, "POST", body)

private fun request(url: String, method: String, body: String?): String {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.requestMethod = method
    connection.connectTimeout = 8000
    connection.readTimeout = 15000
    if (body != null) {
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "text/plain; charset=utf-8")
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
    }
    val code = connection.responseCode
    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
    val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
    connection.disconnect()
    if (code !in 200..299) error("HTTP $code: $response")
    return response
}

private fun upload(host: String, room: String, member: String, name: String, file: File): String {
    val connection = URL("$host/api/rooms/$room/files?member=" + enc(member) + "&name=" + enc(name)).openConnection() as HttpURLConnection
    connection.requestMethod = "POST"
    connection.doOutput = true
    connection.connectTimeout = 10000
    connection.readTimeout = 60000
    connection.setRequestProperty("Content-Type", "application/octet-stream")
    file.inputStream().use { input -> connection.outputStream.use { output -> input.copyTo(output, 65536) } }
    val code = connection.responseCode
    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
    val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
    connection.disconnect()
    if (code !in 200..299) error("HTTP $code: $response")
    return response
}

private fun download(url: String, folder: File, name: String): File {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.connectTimeout = 10000
    connection.readTimeout = 60000
    val code = connection.responseCode
    if (code !in 200..299) error("HTTP $code")
    val target = File(folder, "received-" + System.nanoTime() + "-" + name)
    connection.inputStream.use { input -> target.outputStream().use { output -> input.copyTo(output, 65536) } }
    connection.disconnect()
    return target
}

private suspend fun refreshFiles(host: String, room: String, member: String, update: (List<JSONObject>) -> Unit) {
    val response = withContext(Dispatchers.IO) { get("$host/api/rooms/$room/files?member=" + enc(member)) }
    val array = JSONArray(response)
    update((0 until array.length()).map { array.getJSONObject(it) })
}
