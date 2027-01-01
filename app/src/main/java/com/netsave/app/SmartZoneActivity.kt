package com.netsave.app

import android.os.Bundle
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
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class SmartZoneActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { SmartZoneScreen() } }
    }
}

@Composable
private fun SmartZoneScreen() {
    val context = LocalContext.current
    val vaultDir = remember { File(context.filesDir, "smart-vault").apply { mkdirs() } }
    var tab by remember { mutableStateOf(0) }
    var status by remember { mutableStateOf("سه ابزار جدید NET SAVE") }
    var vaultFiles by remember { mutableStateOf(vaultDir.listFiles()?.filter { it.extension == "nts" } ?: emptyList()) }
    var roomId by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("http://192.168.1.1:8787") }
    var member by remember { mutableStateOf("") }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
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
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("NET SAVE SMART ZONE", style = MaterialTheme.typography.headlineSmall)
        Text(status, style = MaterialTheme.typography.bodySmall)
        ScrollableTabRow(selectedTabIndex = tab) {
            listOf("رادار دوستان", "گاوصندوق", "نقشه شبکه").forEachIndexed { index, title ->
                Tab(selected = tab == index, onClick = { tab = index }, text = { Text(title) })
            }
        }
        when (tab) {
            0 -> {
                Text("رادار پیدا کردن دوستان", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(host, { host = it }, label = { Text("آدرس میزبان") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(roomId, { roomId = it }, label = { Text("شناسه اتاق") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(member, { member = it }, label = { Text("شناسه شما") }, modifier = Modifier.fillMaxWidth())
                Button(onClick = {
                    status = "تبادل موقعیت GPS بین اعضای اتاق هنوز به ارتباط شبکه متصل نشده است."
                }, modifier = Modifier.fillMaxWidth()) { Text("آماده‌سازی رادار") }
                RadarGraphic()
                Text("نمای رادار آماده است؛ موقعیت زنده دوستان در مرحله بعد فعال می‌شود.")
            }
            1 -> {
                Text("گاوصندوق رمزگذاری‌شده", style = MaterialTheme.typography.titleMedium)
                Text("فایل‌ها داخل حافظه خصوصی برنامه با AES-256-GCM رمزگذاری می‌شوند.")
                Button(onClick = { picker.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                    Text("افزودن فایل به گاوصندوق")
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                Text("کلید در Android Keystore نگهداری می‌شود و فایل‌ها در پوشه خصوصی برنامه هستند.",
                    style = MaterialTheme.typography.bodySmall)
            }
            else -> {
                Text("نقشه زنده شبکه", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(host, { host = it }, label = { Text("آدرس میزبان") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(roomId, { roomId = it }, label = { Text("شناسه اتاق") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(member, { member = it }, label = { Text("شناسه شما") }, modifier = Modifier.fillMaxWidth())
                Button(onClick = {
                    status = "اتصال به فهرست اعضا و مسیر واقعی پیام‌ها در مرحله بعد انجام می‌شود."
                }, modifier = Modifier.fillMaxWidth()) { Text("بررسی شبکه") }
                NetworkGraphic()
                Text("نمای گراف شبکه آماده است؛ دریافت خودکار اعضا و مسیر واقعی بسته‌ها هنوز متصل نیست.")
            }
        }
    }
}

@Composable
private fun RadarGraphic() {
    Canvas(Modifier.fillMaxWidth().height(220.dp)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = minOf(size.width, size.height) * 0.42f
        for (fraction in listOf(0.33f, 0.66f, 1f)) {
            drawCircle(Color(0xFF238B75), radius * fraction, center, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5f))
        }
        drawLine(Color(0xFF238B75), Offset(center.x - radius, center.y), Offset(center.x + radius, center.y), 1f)
        drawLine(Color(0xFF238B75), Offset(center.x, center.y - radius), Offset(center.x, center.y + radius), 1f)
        drawCircle(Color(0xFF22C55E), 7f, center)
    }
}

@Composable
private fun NetworkGraphic() {
    Canvas(Modifier.fillMaxWidth().height(220.dp)) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val nodes = listOf(
            Offset(size.width * .2f, size.height * .25f),
            Offset(size.width * .8f, size.height * .25f),
            Offset(size.width * .2f, size.height * .75f),
            Offset(size.width * .8f, size.height * .75f)
        )
        nodes.forEach { drawLine(Color(0xFF238B75), center, it, 3f) }
        drawCircle(Color(0xFF22C55E), 12f, center)
        nodes.forEach { drawCircle(Color(0xFF3B82F6), 9f, it) }
    }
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
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }
}
