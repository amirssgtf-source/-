package com.netsave.app

import android.net.Uri
import android.content.Intent
import android.os.Bundle
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import com.netsave.app.security.AesGcmFileCipher
import com.netsave.app.security.RoomCrypto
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

class MainActivity : ComponentActivity() {
    private var server by mutableStateOf<LocalPeerServer?>(null)
    private var status by mutableStateOf("آماده اتصال به شبکه محلی")
    private var address by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val context = LocalContext.current
            val prefs = remember { context.getSharedPreferences("dark_net_profile", MODE_PRIVATE) }
            var selectedPage by remember { mutableStateOf("home") }
            var displayName by remember { mutableStateOf(prefs.getString("display_name", "کاربر DARK NET").orEmpty()) }
            var profileAbout by remember { mutableStateOf(prefs.getString("profile_about", "").orEmpty()) }
            var themeName by remember { mutableStateOf(prefs.getString("theme_name", "مینیمال").orEmpty()) }
            var compactMode by remember { mutableStateOf(prefs.getBoolean("compact_mode", false)) }
            val accent = when (themeName) {
                "سایبرپانک" -> androidx.compose.ui.graphics.Color(0xFFFF3DAA)
                "نظامی" -> androidx.compose.ui.graphics.Color(0xFF8BAA55)
                "فضایی" -> androidx.compose.ui.graphics.Color(0xFF668CFF)
                "دارک‌نت" -> androidx.compose.ui.graphics.Color(0xFFFF5555)
                else -> androidx.compose.ui.graphics.Color(0xFF168BFF)
            }
            MaterialTheme(colorScheme = darkColorScheme(primary = accent, secondary = androidx.compose.ui.graphics.Color(0xFF7C83FF), background = androidx.compose.ui.graphics.Color(0xFF080B12), surface = androidx.compose.ui.graphics.Color(0xFF111827))) {
                val scope = rememberCoroutineScope()
                var member by remember { mutableStateOf("کاربر-" + (System.currentTimeMillis() % 100000)) }
                var roomName by remember { mutableStateOf("اتاق من") }
                var host by remember { mutableStateOf("http://192.168.1.1:8787") }
                var roomId by remember { mutableStateOf("") }
                var invite by remember { mutableStateOf("") }
                var message by remember { mutableStateOf("") }
                var messages by remember { mutableStateOf(listOf<String>()) }
                var files by remember { mutableStateOf(listOf<JSONObject>()) }
                var selectedVideo by remember { mutableStateOf<String?>(null) }
                var busy by remember { mutableStateOf(false) }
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
                                val key = RoomCrypto.key(invite, roomId)
                                withContext(Dispatchers.IO) { AesGcmFileCipher.encryptFile(source, encrypted, key) }
                                val displayName = queryName(uri) ?: "file-" + System.currentTimeMillis()
                                withContext(Dispatchers.IO) {
                                    upload(host, roomId, member, displayName + ".nts", encrypted)
                                }
                                source.delete(); encrypted.delete()
                                status = "فایل رمزنگاری‌شده ارسال شد"
                                refreshFiles(host, roomId, member) { files = it }
                            }.onFailure { status = "خطای ارسال فایل: " + (it.message ?: "نامشخص") }
                            busy = false
                        }
                    }
                }

                LaunchedEffect(roomId, host, member, invite) {
                    if (roomId.isNotBlank()) {
                        while (true) {
                            runCatching {
                                val key = RoomCrypto.key(invite, roomId)
                                val rows = withContext(Dispatchers.IO) { get("$host/api/rooms/$roomId/messages?member=" + enc(member)) }
                                val array = JSONArray(rows)
                                messages = (0 until array.length()).mapNotNull { i ->
                                    runCatching {
                                        val item = JSONObject(array.getString(i))
                                        item.getString("from") + ": " + RoomCrypto.decryptText(item.getString("payload"), key)
                                    }.getOrNull()
                                }
                                refreshFiles(host, roomId, member) { files = it }
                            }
                            delay(1800)
                        }
                    }
                }

                Scaffold(
                    bottomBar = {
                        NavigationBar {
                            listOf("home" to "خانه", "connect" to "اتصال", "chat" to "گفتگو", "profile" to "پروفایل", "settings" to "تنظیمات").forEach { (key, label) ->
                                NavigationBarItem(
                                    selected = selectedPage == key,
                                    onClick = { selectedPage = key },
                                    icon = { Text(when (key) { "home" -> "⌂"; "connect" -> "↔"; "chat" -> "▤"; "profile" -> "●"; else -> "⚙" }) },
                                    label = { Text(label) }
                                )
                            }
                        }
                    }
                ) { scaffoldPadding ->
                    Column(
                        Modifier.fillMaxSize().padding(scaffoldPadding).padding(14.dp)
                            .then(if (selectedPage == "chat") Modifier else Modifier.verticalScroll(rememberScrollState())),
                        verticalArrangement = Arrangement.spacedBy(if (compactMode) 6.dp else 10.dp)
                    ) {
                    if (selectedPage == "home") {
                        Text("DARK NET", style = MaterialTheme.typography.headlineMedium)
                        Text("شبکه محلی • بدون نیاز به اینترنت")
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("خوش آمدی، $displayName", style = MaterialTheme.typography.titleMedium)
                                Text(if (roomId.isBlank()) "هنوز به اتاقی متصل نیستی." else "اتصال فعال • اتاق $roomId")
                                Button(onClick = { selectedPage = "connect" }, modifier = Modifier.fillMaxWidth()) { Text("مدیریت اتصال") }
                                OutlinedButton(onClick = {
                                    context.startActivity(Intent(context, SmartZoneActivity::class.java).apply {
                                        putExtra("host", host); putExtra("roomId", roomId); putExtra("member", member)
                                    })
                                }, modifier = Modifier.fillMaxWidth()) { Text("ورود به SMART ZONE") }
                            }
                        }
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("وضعیت شبکه", style = MaterialTheme.typography.titleMedium)
                                Text(status)
                                if (address.isNotBlank()) Text("نشانی این گوشی: $address")
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(enabled = server == null, onClick = {
                                        scope.launch {
                                            runCatching {
                                                val s = LocalPeerServer(applicationContext)
                                                s.start(); server = s; address = s.localAddress()
                                                status = "میزبان محلی روشن است"
                                            }.onFailure { status = "خطا: " + it.message }
                                        }
                                    }) { Text("میزبان شو") }
                                    OutlinedButton(enabled = server != null, onClick = {
                                        server?.stop(); server = null; address = ""; status = "سرویس خاموش شد"
                                    }) { Text("خاموش") }
                                }
                            }
                        }
                    }
                    if (selectedPage == "connect") {
                        Text("اتصال و اتاق‌ها", style = MaterialTheme.typography.headlineSmall)
                        Text("برای ارتباط، هر دو گوشی باید به یک شبکه Wi-Fi محلی متصل باشند.")
                        OutlinedTextField(member, { member = it }, label = { Text("شناسه شما") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(host, { host = it.trimEnd('/') }, label = { Text("نشانی میزبان (IP:8787)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(roomName, { roomName = it }, label = { Text("نام اتاق جدید") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(enabled = server != null && !busy, onClick = {
                            scope.launch {
                                busy = true
                                runCatching {
                                    val response = withContext(Dispatchers.IO) { post("$address/api/rooms?name=" + enc(roomName) + "&member=" + enc(member), "") }
                                    val obj = JSONObject(response)
                                    roomId = obj.getString("id"); invite = obj.getString("inviteCode"); host = address
                                    status = "اتاق ساخته شد؛ کد دعوت را محرمانه به اعضا بدهید"
                                }.onFailure { status = "ساخت اتاق ناموفق: " + it.message }
                                busy = false
                            }
                        }) { Text("ساخت اتاق") }
                        OutlinedButton(enabled = roomId.isNotBlank(), onClick = {
                            scope.launch {
                                runCatching { withContext(Dispatchers.IO) { post("$host/api/rooms/$roomId/leave?member=" + enc(member), "") } }
                                roomId = ""; invite = ""; messages = emptyList(); files = emptyList(); selectedVideo = null
                            }
                        }) { Text("خروج از اتاق") }
                    }
                    OutlinedTextField(roomId, { roomId = it }, label = { Text("شناسه اتاق برای ورود") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(invite, { invite = it.trim().uppercase() }, label = { Text("کد دعوت") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Button(enabled = roomId.isNotBlank() && invite.length >= 16 && !busy, onClick = {
                        scope.launch {
                            busy = true
                            runCatching {
                                withContext(Dispatchers.IO) { post("$host/api/rooms/$roomId/join?member=" + enc(member) + "&code=" + enc(invite), "") }
                                RoomCrypto.key(invite, roomId)
                                status = "با موفقیت وارد اتاق شدی"
                            }.onFailure { status = "ورود ناموفق: " + it.message }
                            busy = false
                        }
                    }) { Text("ورود به اتاق") }
                    }

                    if (selectedPage == "profile") {
                        Text("پروفایل کاربری", style = MaterialTheme.typography.headlineSmall)
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("●", style = MaterialTheme.typography.displayMedium, color = MaterialTheme.colorScheme.primary)
                                OutlinedTextField(displayName, { displayName = it }, label = { Text("نام نمایشی") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                                OutlinedTextField(profileAbout, { profileAbout = it }, label = { Text("درباره من") }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                                OutlinedTextField(member, { member = it }, label = { Text("شناسه کاربری") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                                Button(onClick = {
                                    prefs.edit().putString("display_name", displayName).putString("profile_about", profileAbout).apply()
                                    status = "پروفایل ذخیره شد"
                                }, modifier = Modifier.fillMaxWidth()) { Text("ذخیره پروفایل") }
                            }
                        }
                    }

                    if (selectedPage == "settings") {
                        Text("تنظیمات برنامه", style = MaterialTheme.typography.headlineSmall)
                        Text("شخصی‌سازی ظاهر و رفتار DARK NET")
                        Text("پوسته برنامه", style = MaterialTheme.typography.titleMedium)
                        listOf("مینیمال", "سایبرپانک", "نظامی", "فضایی", "دارک‌نت").forEach { option ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(option)
                                RadioButton(selected = themeName == option, onClick = { themeName = option })
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("چیدمان فشرده")
                            Switch(checked = compactMode, onCheckedChange = { compactMode = it })
                        }
                        Button(onClick = {
                            prefs.edit().putString("theme_name", themeName).putBoolean("compact_mode", compactMode).apply()
                            status = "تنظیمات ذخیره شد"
                        }, modifier = Modifier.fillMaxWidth()) { Text("ذخیره تنظیمات") }
                        Text("نسخه برنامه: 0.1.0", style = MaterialTheme.typography.bodySmall)
                    }

                    if (selectedPage == "chat" && roomId.isNotBlank()) {
                        Divider()
                        Text("اتاق: $roomId", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(enabled = !busy, onClick = { picker.launch(arrayOf("*/*")) }) { Text("ارسال فایل") }
                            OutlinedButton(onClick = {
                                scope.launch { refreshFiles(host, roomId, member) { files = it } }
                            }) { Text("به‌روزرسانی فایل‌ها") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(message, { message = it }, label = { Text("پیام رمزنگاری‌شده") }, modifier = Modifier.weight(1f))
                            Button(enabled = message.isNotBlank() && invite.length >= 16, onClick = {
                                val draft = message; message = ""
                                scope.launch {
                                    runCatching {
                                        val key = RoomCrypto.key(invite, roomId)
                                        val encrypted = RoomCrypto.encryptText(draft, key)
                                        withContext(Dispatchers.IO) { post("$host/api/rooms/$roomId/messages?member=" + enc(member), encrypted) }
                                    }.onFailure { status = "ارسال پیام ناموفق: " + it.message }
                                }
                            }) { Text("ارسال") }
                        }
                        Text("گفتگو", style = MaterialTheme.typography.titleSmall)
                        LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 180.dp)) {
                            items(messages) { Text(it, modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)) }
                        }
                        Text("فایل‌های اتاق", style = MaterialTheme.typography.titleSmall)
                        LazyColumn(Modifier.weight(1f, fill = true)) {
                            items(files) { item ->
                                val id = item.optString("id")
                                val name = item.optString("name")
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(name, modifier = Modifier.weight(1f))
                                    TextButton(onClick = {
                                        scope.launch {
                                            busy = true
                                            runCatching {
                                                val encrypted = withContext(Dispatchers.IO) { download("$host/api/rooms/$roomId/files/$id?member=" + enc(member), cacheDir, name) }
                                                val output = File(getExternalFilesDir(null), name.removeSuffix(".nts"))
                                                withContext(Dispatchers.IO) { AesGcmFileCipher.decryptFile(encrypted, output, RoomCrypto.key(invite, roomId)) }
                                                encrypted.delete()
                                                status = "ذخیره شد: " + output.name
                                            }.onFailure { status = "دانلود/رمزگشایی ناموفق: " + it.message }
                                            busy = false
                                        }
                                    }) { Text("دریافت") }
                                    TextButton(onClick = {
                                        selectedVideo = "$host/api/rooms/$roomId/stream/$id?member=" + enc(member)
                                    }) { Text("پخش") }
                                }
                            }
                        }
                        selectedVideo?.let { stream ->
                            Text("پخش ویدئو (فایل‌های رمزنگاری‌شده ابتدا باید رمزگشایی شوند)", style = MaterialTheme.typography.labelMedium)
                            AndroidView(factory = { ctx -> VideoView(ctx).apply { setVideoURI(Uri.parse(stream)); start() } },
                                modifier = Modifier.fillMaxWidth().height(190.dp))
                        }
                    } else if (selectedPage == "chat") {
                        Text("گفتگو و فایل‌ها", style = MaterialTheme.typography.headlineSmall)
                        Text("ابتدا از بخش اتصال وارد یک اتاق شو تا گفتگو و انتقال فایل فعال شود.")
                        Button(onClick = { selectedPage = "connect" }) { Text("رفتن به اتصال") }
                    }
                }
            }
        }
    }

    }

    private fun queryName(uri: Uri): String? {
        return contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (i >= 0 && c.moveToFirst()) c.getString(i) else null
        }
    }

    override fun onDestroy() {
        server?.stop(); server = null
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
    val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
    connection.disconnect()
    if (code !in 200..299) error("HTTP $code: $text")
    return text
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
    val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
    connection.disconnect()
    if (code !in 200..299) error("HTTP $code: $text")
    return text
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
