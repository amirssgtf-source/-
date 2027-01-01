package com.netsave.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.netsave.app.security.AesGcmFileCipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class SmartZoneActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF00D6C9), secondary = Color(0xFF7C83FF), background = Color(0xFF080B12), surface = Color(0xFF111827))) {
                SmartZoneScreen(
                    initialHost = intent.getStringExtra("host"),
                    initialRoomId = intent.getStringExtra("roomId"),
                    initialMember = intent.getStringExtra("member")
                )
            }
        }
    }
}

private data class PeerPresence(
    val member: String, val latitude: Double, val longitude: Double,
    val accuracy: Float, val updatedAt: Long
)

@Composable
private fun SmartZoneScreen(initialHost: String?, initialRoomId: String?, initialMember: String?) {
    val context = LocalContext.current
    val vaultDir = remember { File(context.filesDir, "smart-vault").apply { mkdirs() } }
    var tab by remember { mutableStateOf(0) }
    var status by remember { mutableStateOf("سه ابزار هوشمند NET SAVE") }
    var vaultFiles by remember { mutableStateOf(vaultDir.listFiles()?.filter { it.extension == "nts" } ?: emptyList()) }
    var roomId by remember { mutableStateOf(initialRoomId.orEmpty()) }
    var host by remember { mutableStateOf(initialHost?.trimEnd('/').orEmpty().ifBlank { "http://192.168.1.1:8787" }) }
    var member by remember { mutableStateOf(initialMember.orEmpty()) }
    var peers by remember { mutableStateOf(emptyList<PeerPresence>()) }
    var myLocation by remember { mutableStateOf<Location?>(null) }
    var hasLocationPermission by remember {
        mutableStateOf(
            context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        hasLocationPermission = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        status = if (hasLocationPermission) "دسترسی موقعیت فعال شد" else "برای رادار، اجازه موقعیت لازم است"
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runCatching {
            val source = File(context.cacheDir, "vault-in-" + System.nanoTime())
            context.contentResolver.openInputStream(uri)!!.use { input ->
                source.outputStream().use { output -> input.copyTo(output) }
            }
            val display = context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else "file"
            } ?: "file"
            val safe = display.replace(Regex("[^A-Za-z0-9._-]"), "_").take(70)
            val encrypted = File(vaultDir, System.currentTimeMillis().toString() + "-" + safe + ".nts")
            AesGcmFileCipher.encryptFile(source, encrypted, VaultKey.key())
            source.delete()
            vaultFiles = vaultDir.listFiles()?.filter { it.extension == "nts" } ?: emptyList()
            status = "فایل در گاوصندوق رمزگذاری و ذخیره شد"
        }.onFailure { status = "ذخیره ناموفق: " + (it.message ?: "خطا") }
    }

    DisposableEffect(hasLocationPermission) {
        if (!hasLocationPermission) return@DisposableEffect onDispose { }
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val listener = LocationListener { location -> myLocation = location }
        val providers = runCatching { manager.getProviders(true) }.getOrDefault(emptyList())
        providers.filter { it == LocationManager.GPS_PROVIDER || it == LocationManager.NETWORK_PROVIDER }
            .forEach { provider ->
                runCatching { manager.requestLocationUpdates(provider, 5000L, 5f, listener, Looper.getMainLooper()) }
            }
        providers.mapNotNull { provider -> runCatching { manager.getLastKnownLocation(provider) }.getOrNull() }
            .maxByOrNull { it.time }?.let { myLocation = it }
        onDispose { runCatching { manager.removeUpdates(listener) } }
    }

    LaunchedEffect(roomId, host, member, myLocation, hasLocationPermission) {
        if (roomId.isBlank() || member.isBlank()) return@LaunchedEffect
        while (true) {
            runCatching {
                val location = myLocation
                if (location != null && hasLocationPermission) withContext(Dispatchers.IO) {
                    smartPost("$host/api/rooms/$roomId/presence?member=" + smartEnc(member) +
                        "&lat=" + location.latitude + "&lon=" + location.longitude +
                        "&accuracy=" + location.accuracy, "")
                }
                val response = withContext(Dispatchers.IO) {
                    smartGet("$host/api/rooms/$roomId/presence?member=" + smartEnc(member))
                }
                val array = JSONArray(response)
                peers = (0 until array.length()).map { index ->
                    val item = array.getJSONObject(index)
                    PeerPresence(item.getString("member"), item.getDouble("lat"), item.getDouble("lon"),
                        item.optDouble("accuracy", 0.0).toFloat(), item.optLong("updatedAt"))
                }
                status = "شبکه به‌روزرسانی شد؛ ${peers.size} گوشی موقعیت خود را اعلام کرده‌اند"
            }.onFailure { status = "دریافت اطلاعات شبکه ناموفق: " + (it.message ?: "خطا") }
            delay(6000)
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("DARK NET • SMART ZONE", style = MaterialTheme.typography.headlineSmall)
        Text(status, style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(host, { host = it.trimEnd('/') }, label = { Text("آدرس میزبان") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(roomId, { roomId = it.trim() }, label = { Text("شناسه اتاق") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(member, { member = it.trim() }, label = { Text("شناسه شما در اتاق") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        ScrollableTabRow(selectedTabIndex = tab) {
            listOf("رادار دوستان", "گاوصندوق", "نقشه شبکه", "تنظیمات").forEachIndexed { index, title ->
                Tab(selected = tab == index, onClick = { tab = index }, text = { Text(title) })
            }
        }
        when (tab) {
            0 -> {
                Text("رادار موقعیت دوستان", style = MaterialTheme.typography.titleMedium)
                if (!hasLocationPermission) Button(onClick = {
                    permissionLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                }, modifier = Modifier.fillMaxWidth()) { Text("اجازه دسترسی GPS") }
                Text(if (myLocation == null) "موقعیت این گوشی هنوز دریافت نشده است" else "موقعیت این گوشی آماده ارسال است")
                RadarGraphic(myLocation, peers, member)
                LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(peers.filter { it.member != member }) { peer ->
                        val distance = myLocation?.let { origin ->
                            val result = FloatArray(2)
                            Location.distanceBetween(origin.latitude, origin.longitude, peer.latitude, peer.longitude, result)
                            result[0]
                        }
                        Text(peer.member + (distance?.let { " • " + formatDistance(it) } ?: " • موقعیت دریافت شد"))
                    }
                }
                Text("هر دو گوشی باید عضو یک اتاق باشند، به میزبان وصل شوند و اجازه موقعیت بدهند.",
                    style = MaterialTheme.typography.bodySmall)
            }
            1 -> {
                Text("گاوصندوق رمزگذاری‌شده", style = MaterialTheme.typography.titleMedium)
                Text("فایل‌ها در حافظه خصوصی برنامه با AES-256-GCM رمزگذاری می‌شوند.")
                Button(onClick = { picker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                    Text("افزودن فایل به گاوصندوق")
                }
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(vaultFiles) { file ->
                        Card(Modifier.fillMaxWidth()) {
                            Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(file.name, modifier = Modifier.weight(1f))
                                TextButton(onClick = {
                                    if (file.delete()) {
                                        vaultFiles = vaultDir.listFiles()?.filter { it.extension == "nts" } ?: emptyList()
                                        status = "فایل رمزگذاری‌شده حذف شد"
                                    } else status = "حذف فایل انجام نشد"
                                }) { Text("حذف") }
                            }
                        }
                    }
                }
                if (vaultFiles.isEmpty()) Text("گاوصندوق خالی است.")
                Text("کلید در Android Keystore نگهداری می‌شود؛ بازیابی و خروجی فایل هنوز اضافه نشده است.",
                    style = MaterialTheme.typography.bodySmall)
            }
            2 -> {
                Text("نقشه زنده شبکه", style = MaterialTheme.typography.titleMedium)
                Text("اعضایی که در ۴۵ ثانیه اخیر موقعیت فرستاده‌اند: ${peers.size}")
                NetworkGraphic(peers.size)
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(peers) { peer -> Text("● " + peer.member + " • دقت GPS حدود " + peer.accuracy.toInt() + " متر") }
                }
                Text("نمودار، توپولوژی اتاق با میزبان مرکزی را نشان می‌دهد؛ مسیر واقعی بسته‌ها نیست.",
                    style = MaterialTheme.typography.bodySmall)
            }
            else -> {
                val prefs = remember { context.getSharedPreferences("dark_net_profile", Context.MODE_PRIVATE) }
                var displayName by remember { mutableStateOf(prefs.getString("display_name", member).orEmpty()) }
                var compactMode by remember { mutableStateOf(prefs.getBoolean("compact_mode", false)) }
                Text("تنظیمات شخصی", style = MaterialTheme.typography.titleLarge)
                Text("پروفایل و رفتار برنامه DARK NET را مدیریت کنید.")
                OutlinedTextField(displayName, { displayName = it }, label = { Text("نام نمایشی") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("چیدمان فشرده")
                    Switch(checked = compactMode, onCheckedChange = { compactMode = it })
                }
                Button(onClick = {
                    prefs.edit().putString("display_name", displayName).putBoolean("compact_mode", compactMode).apply()
                    status = "تنظیمات شخصی ذخیره شد"
                }, modifier = Modifier.fillMaxWidth()) { Text("ذخیره تنظیمات") }
                Text("حریم خصوصی: فایل‌های گاوصندوق در حافظه خصوصی برنامه رمزگذاری می‌شوند.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun RadarGraphic(myLocation: Location?, peers: List<PeerPresence>, self: String) {
    Canvas(Modifier.fillMaxWidth().height(220.dp)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = minOf(size.width, size.height) * 0.43f
        for (fraction in listOf(0.33f, 0.66f, 1f)) {
            drawCircle(Color(0xFF238B75), radius * fraction, center, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5f))
        }
        drawLine(Color(0xFF238B75), Offset(center.x - radius, center.y), Offset(center.x + radius, center.y), 1f)
        drawLine(Color(0xFF238B75), Offset(center.x, center.y - radius), Offset(center.x, center.y + radius), 1f)
        drawCircle(Color(0xFF22C55E), 7f, center)
        if (myLocation != null) {
            val others = peers.filter { it.member != self }
            val distances = others.map { peer ->
                val result = FloatArray(2)
                Location.distanceBetween(myLocation.latitude, myLocation.longitude, peer.latitude, peer.longitude, result)
                result
            }
            val maxDistance = (distances.maxOfOrNull { it[0] } ?: 1000f).coerceAtLeast(100f)
            others.forEach { peer ->
                val result = FloatArray(2)
                Location.distanceBetween(myLocation.latitude, myLocation.longitude, peer.latitude, peer.longitude, result)
                val bearing = Math.toRadians(result[1].toDouble())
                val r = radius * (result[0] / maxDistance).toFloat().coerceIn(0.12f, 0.95f)
                val point = Offset(center.x + (kotlin.math.sin(bearing) * r).toFloat(),
                    center.y - (kotlin.math.cos(bearing) * r).toFloat())
                drawLine(Color(0xFF3B82F6), center, point, 2f)
                drawCircle(Color(0xFF3B82F6), 6f, point)
            }
        }
    }
}

@Composable
private fun NetworkGraphic(count: Int) {
    Canvas(Modifier.fillMaxWidth().height(190.dp)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        drawCircle(Color(0xFF22C55E), 13f, center)
        val safeCount = count.coerceAtMost(12)
        for (index in 0 until safeCount) {
            val angle = (2.0 * Math.PI * index / safeCount) - Math.PI / 2.0
            val point = Offset(center.x + (kotlin.math.cos(angle) * size.width * 0.38).toFloat(),
                center.y + (kotlin.math.sin(angle) * size.height * 0.38).toFloat())
            drawLine(Color(0xFF238B75), center, point, 3f)
            drawCircle(Color(0xFF3B82F6), 9f, point)
        }
    }
}

private fun formatDistance(meters: Float): String =
    if (meters < 1000f) "${meters.toInt()} متر" else String.format("%.1f کیلومتر", meters / 1000f)

private fun smartEnc(value: String): String = URLEncoder.encode(value, "UTF-8")
private fun smartGet(url: String): String = smartRequest(url, "GET", null)
private fun smartPost(url: String, body: String): String = smartRequest(url, "POST", body)

private fun smartRequest(url: String, method: String, body: String?): String {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.requestMethod = method
    connection.connectTimeout = 7000
    connection.readTimeout = 10000
    if (body != null) {
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "text/plain; charset=utf-8")
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
    }
    val code = connection.responseCode
    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
    val result = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
    connection.disconnect()
    if (code !in 200..299) error("HTTP $code: $result")
    return result
}

private object VaultKey {
    private const val ALIAS = "netsave_local_vault_v1"
    fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance("AES", "AndroidKeyStore")
        generator.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or
                    android.security.keystore.KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build()
        )
        return generator.generateKey()
    }
}
